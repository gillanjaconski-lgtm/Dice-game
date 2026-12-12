package com.besson.dice_game.client.compat.iris;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.annotation.Nullable;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.client.ArenaScreen;
import com.besson.dice_game.client.arena.ArenaCaCinematics;
import com.besson.dice_game.client.arena.ArenaCaHitVfx;
import com.besson.dice_game.client.arena.ArenaMotionTrailRenderer;
import com.besson.dice_game.client.arena.ArenaRenderActor;
import com.besson.dice_game.client.arena.ArenaWorldFloorRenderer;
import com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.irisshaders.iris.api.v0.IrisApi;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.common.NeoForge;

/**
 * 星斗场全程 Iris 实时光影世界舞台控制器（仅在安装 Iris 且启用光影包时激活）。
 *
 * <h2>全程双模无缝衔接</h2>
 * <ul>
 *   <li><b>星斗场常规 / 爆回阶段</b>（INTRO → 选牌 → 骰点 → 抉择 → 普通攻击 / 爆回 / 一气 → 击飞 / 结算 → FADE）：
 *       锁定与 {@code ArenaMetrics} 1:1 像素对齐的黄金横版机位（{@code eye=[-2,24,-216], fov=28°, rot=[-2.651°,180°,0°]}），
 *       让双方实体、动态阴影、爆回 6 条 3D 旋风流光与 7 击 3D 光点（直出 Iris 原生 Bloom + 地台反光）
 *       全程吃满真实光影，并与头顶横幅/骰子/手牌/血条严丝合缝对齐；</li>
 *   <li><b>CA「月牙醉崩」阶段</b>：在同一世界原点无缝切入 19 段电影机位、S01 飘带 Bloom、12 条拳脚流光与 9 节点光点；</li>
 *   <li><b>纯客户端隔离</b>：绝不改动服务端世界或实体位置，场外未进星斗场的其他玩家 100% 不可见。</li>
 * </ul>
 */
@OnlyIn(Dist.CLIENT)
public final class ArenaIrisStageController {

    private static final float DEG2RAD = (float) (Math.PI / 180.0);

    // 与 ArenaMetrics (feet=0.63H, h=0.30H) 1:1 吻合的星斗场常规横版相机（同 CA S02 / S16，无缝衔接）
    private static final float STD_EYE_X = -2.0f / 16.0f;
    private static final float STD_EYE_Y = 24.0f / 16.0f;
    private static final float STD_EYE_Z = -216.0f / 16.0f;
    private static final float STD_ROT_X = -2.651f;
    private static final float STD_ROT_Y = 180.0f;
    private static final float STD_ROT_Z = 0.0f;
    private static final float STD_FOV = 28.0f;
    private static final float STD_V_SCREEN = 2.0f * 13.5f * (float) Math.tan(Math.toRadians(STD_FOV * 0.5));
    private static final float PLAYER_MODEL_SCALE = 0.9375f;

    private static final AtomicBoolean BUS_REGISTERED = new AtomicBoolean(false);
    private static final AtomicBoolean WARN_LOGGED = new AtomicBoolean(false);

    // 整场星斗场锁定的世界舞台锚点（同一场战斗恒定，选牌→爆回→CA→反击轮零跳变）
    private static int lockedSessionKey = 0;
    private static boolean lockedFallbackToGui = false;
    @Nullable
    private static Vec3 lockedStageOrigin = null;
    private static boolean lockedElevated = false;

    // 当前帧活跃渲染快照（由 Camera.setup HEAD 同步更新）
    private static boolean active = false;
    @Nullable
    private static ArenaScreen.ArenaWorldSnapshot curSnap;
    @Nullable
    private static ArenaCaCinematics.CameraSample curCaCam;
    private static float curFov = STD_FOV;
    private static Vec3 curCamWorldPos = Vec3.ZERO;
    private static final Quaternionf curCamRotation = new Quaternionf();
    private static int curPackedLight = LightTexture.FULL_BRIGHT;
    private static float curAtkWorldX = 1.6f;
    private static float curAtkAnchorWorldX = 1.6f;
    private static float curDefWorldX = -1.8f;
    private static float curWScreen = STD_V_SCREEN * (16.0f / 9.0f);
    private static boolean worldOpaqueRendered = false;
    private static boolean worldRenderedThisFrame = false;

    /**
     * 防递归守卫：由本控制器（含 CA 舞台渲染器）亲手绘制的舞台实体集合，按<b>实体实例</b>记录（身份比较）。
     *
     * <p>原先只有一个全局 boolean：CA 舞台守方需要「嵌套」渲染（守方原版渲染过程中又会触发
     * 攻方/投射物实体的 {@code RenderLivingEvent.Pre}，或反过来），任一内层渲染的 {@code finally}
     * 把 boolean 复位成 false 后，外层的后续 pass（阴影 pass / 材质切换）立刻被
     * {@link #onRenderLivingPre} 当成「原位重影」取消，导致非模板生物（蜘蛛/苦力怕/烈焰人/末影人/模组怪）
     * 在开光影时整只消失。改成按实例登记的集合后，每个实体各自独立放行、互不干扰。</p>
     */
    private static final Set<LivingEntity> STAGE_ENTITY_GUARD =
            Collections.newSetFromMap(new IdentityHashMap<>());

    private ArenaIrisStageController() {
    }

    /** 确保仅在 Iris 已加载的环境中向 NeoForge 事件总线幂等注册一次监听器。 */
    public static void ensureRegistered() {
        if (BUS_REGISTERED.compareAndSet(false, true)) {
            NeoForge.EVENT_BUS.register(ArenaIrisStageController.class);
        }
    }

    public static boolean isShaderPackInUse() {
        try {
            return IrisApi.getInstance().isShaderPackInUse();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isWorldStageActive() {
        return active && curSnap != null && lockedStageOrigin != null;
    }

    public static Vec3 cameraWorldPos() {
        return curCamWorldPos;
    }

    public static Quaternionf cameraRotation() {
        return curCamRotation;
    }

    public static void resetSession() {
        active = false;
        lockedSessionKey = 0;
        lockedFallbackToGui = false;
        lockedStageOrigin = null;
        lockedElevated = false;
        curSnap = null;
        curCaCam = null;
        worldOpaqueRendered = false;
        worldRenderedThisFrame = false;
        STAGE_ENTITY_GUARD.clear();
    }

    @Nullable
    public static ArenaIrisBridge.WorldFrameResult consumeWorldRenderedFrame() {
        if (!worldRenderedThisFrame || curSnap == null) {
            return null;
        }
        worldRenderedThisFrame = false;
        com.besson.dice_game.combat.KongfuTrigger.AttackAnimSpec customSpec =
                (!curSnap.caCinema() && !curSnap.customIdlePose())
                        ? com.besson.dice_game.combat.KongfuTrigger.byId(curSnap.customAnimId())
                        : null;
        boolean has3dTrail = customSpec != null && customSpec.has3dTrailVfx();
        return new ArenaIrisBridge.WorldFrameResult(
                curSnap.caCinema(),
                curCaCam,
                curSnap.customElapsedSec(),
                has3dTrail);
    }

    /**
     * 由 {@code CaIrisCameraMixin} 在 {@code Camera#setup} 开头调用：
     * 同步当前星斗场全阶段状态、按需锁定防穿墙舞台原点，并预先算好常规/CA 两种相机姿态与双方世界坐标。
     */
    public static void syncBeforeCameraSetup() {
        ensureRegistered();
        active = false;
        worldOpaqueRendered = false;
        worldRenderedThisFrame = false;

        if (!isShaderPackInUse()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc != null ? mc.level : null;
        if (level == null) {
            return;
        }

        ArenaScreen.ArenaWorldSnapshot snap = ArenaScreen.snapshotActiveArena();
        if (snap == null) {
            if (lockedSessionKey != 0) {
                resetSession();
            }
            return;
        }

        ArenaCaCinematics cin = ArenaCaCinematics.get();

        // 新一场星斗场开启时锁定一次世界舞台原点（整场战斗保持稳定）
        if (lockedSessionKey != snap.sessionKey()) {
            lockedSessionKey = snap.sessionKey();
            lockedFallbackToGui = false;
            lockedStageOrigin = null;
            lockedElevated = false;

            StagePlacement placement = resolveStageOrigin(level, snap.anchor(), cin);
            if (placement == null) {
                lockedFallbackToGui = true;
                return;
            }
            lockedStageOrigin = placement.origin();
            lockedElevated = placement.elevated();
        }
        if (lockedFallbackToGui || lockedStageOrigin == null) {
            return;
        }

        float eyeX;
        float eyeY;
        float eyeZ;
        float rotX;
        float rotY;
        float rotZ;
        float fov;
        ArenaCaCinematics.CameraSample caCam = null;

        if (snap.caCinema() && cin != null && snap.attacker() instanceof AbstractClientPlayer) {
            float clampedT = Math.max(0f, Math.min(cin.totalSeconds(), snap.customElapsedSec()));
            caCam = cin.sampleCamera(clampedT);
            eyeX = caCam.eyeX() / 16.0f;
            eyeY = caCam.eyeY() / 16.0f;
            eyeZ = caCam.eyeZ() / 16.0f;
            rotX = caCam.rotX();
            rotY = caCam.rotY();
            rotZ = caCam.rotZ();
            fov = caCam.fov();
        } else {
            eyeX = STD_EYE_X;
            eyeY = STD_EYE_Y;
            eyeZ = STD_EYE_Z;
            rotX = STD_ROT_X;
            rotY = STD_ROT_Y;
            rotZ = STD_ROT_Z;
            fov = STD_FOV;
        }

        curCamRotation.identity()
                .rotateZ(rotZ * DEG2RAD)
                .rotateY(rotY * DEG2RAD)
                .rotateX(rotX * DEG2RAD);

        double camX = lockedStageOrigin.x + eyeX;
        double camY = lockedStageOrigin.y + eyeY;
        double camZ = lockedStageOrigin.z + eyeZ;
        if (snap.shakePx() > 0.01f) {
            double ms = System.nanoTime() / 1_000_000.0;
            float sx = -(float) Math.sin(ms * 0.90) * snap.shakePx() * 0.0022f;
            float sy = -(float) Math.cos(ms * 1.13) * snap.shakePx() * 0.0016f;
            Vector3f shakeWorld = new Vector3f(sx, sy, 0f).rotate(curCamRotation);
            camX += shakeWorld.x;
            camY += shakeWorld.y;
            camZ += shakeWorld.z;
        }

        float aspect = (float) Math.max(1, mc.getWindow().getWidth())
                / (float) Math.max(1, mc.getWindow().getHeight());
        curWScreen = STD_V_SCREEN * aspect;
        curAtkWorldX = STD_EYE_X - (snap.atkXNorm() - 0.5f) * curWScreen;
        curAtkAnchorWorldX = STD_EYE_X - (snap.atkAnchorXNorm() - 0.5f) * curWScreen;
        curDefWorldX = STD_EYE_X - (snap.defXNorm() - 0.5f) * curWScreen;
        curSnap = snap;
        curCaCam = caCam;
        curFov = Mth.clamp(fov, 18f, 95f);
        curCamWorldPos = new Vec3(camX, camY, camZ);

        // 采样舞台真实世界光照（同步白天/黄昏/夜晚，保底轻微环境可见度防止纯黑夜死黑）
        BlockPos lightPos = BlockPos.containing(lockedStageOrigin.x, lockedStageOrigin.y + 1.0, lockedStageOrigin.z);
        int rawLight = LevelRenderer.getLightColor(level, lightPos);
        int sky = Math.max(lockedElevated ? 15 : 0, LightTexture.sky(rawLight));
        int block = Math.max(4, LightTexture.block(rawLight));
        curPackedLight = LightTexture.pack(block, sky);

        active = true;
    }

    /**
     * Iris {@code ShadowRenderer#renderEntities} 阴影通道回调：
     * 无论是常规对峙、普通挥臂、爆回 13 骨倒立旋风踢还是 CA 19 镜头，均向光影阴影贴图提交真实阴影。
     */
    public static void renderShadowPass(PoseStack shadowPose, MultiBufferSource.BufferSource buf,
                                        double camX, double camY, double camZ) {
        if (!isWorldStageActive()) {
            return;
        }
        try {
            shadowPose.pushPose();
            shadowPose.translate(
                    lockedStageOrigin.x - camX,
                    lockedStageOrigin.y - camY,
                    lockedStageOrigin.z - camZ);
            if (curSnap.caCinema() && curCaCam != null
                    && curSnap.attacker() instanceof AbstractClientPlayer atkPlayer) {
                try (ArenaRenderActor.EquipmentScope actorScope = actorEquipment(curSnap, curSnap.attacker());
                     ArenaRenderActor.EquipmentScope victimScope = actorEquipment(curSnap, curSnap.defender())) {
                    ArenaGeckoBridge.renderCaWorldOpaque(
                            shadowPose, buf, atkPlayer, curSnap.defender(), curCaCam, curSnap.customElapsedSec(),
                            false, lockedElevated, LightTexture.FULL_BRIGHT, true);
                }
            } else {
                renderStandardWorldOpaque(shadowPose, buf, LightTexture.FULL_BRIGHT, true);
            }
            shadowPose.popPose();
        } catch (Throwable t) {
            warnOnce("Iris 阴影阶段渲染星斗场舞台异常", t);
        }
    }

    @SubscribeEvent
    public static void onComputeFov(ViewportEvent.ComputeFov event) {
        if (!isWorldStageActive() || !event.usedConfiguredFov()) {
            return;
        }
        event.setFOV(curFov);
    }

    @SubscribeEvent
    public static void onRenderHand(RenderHandEvent event) {
        if (isWorldStageActive()) {
            event.setCanceled(true);
        }
    }

    /**
     * 在 {@link LivingEntity} 实例级重入守卫内执行 {@code action}（{@code try/finally} 必定复位）。
     *
     * <p>守卫按实体实例登记，因此：① 同一实体的嵌套渲染（主 pass → 阴影 pass、多遍描边）始终放行；
     * ② 内层渲染里触发的<b>其它</b>实体（未登记）依旧被正常隐藏，绝不产生原位重影；
     * ③ 任一层抛出异常都不会把守卫留在「已放行」状态。</p>
     */
    public static void runWithStageEntityGuard(@Nullable LivingEntity entity, Runnable action) {
        if (action == null) {
            return;
        }
        if (entity == null) {
            action.run();
            return;
        }
        STAGE_ENTITY_GUARD.add(entity);
        try {
            action.run();
        } finally {
            STAGE_ENTITY_GUARD.remove(entity);
        }
    }

    /** 当前实体是否正处于「本控制器亲手绘制的舞台实体」渲染过程中（用于 {@link RenderLivingEvent.Pre} 放行）。 */
    public static boolean isRenderingStageEntity(@Nullable LivingEntity entity) {
        return entity != null && STAGE_ENTITY_GUARD.contains(entity);
    }

    @SubscribeEvent
    public static void onRenderLivingPre(RenderLivingEvent.Pre<?, ?> event) {
        if (!isWorldStageActive()) {
            return;
        }
        LivingEntity ent = event.getEntity();
        if (ent == null || curSnap == null) {
            return;
        }
        if (ent == curSnap.attacker() || ent == curSnap.defender()) {
            if (isRenderingStageEntity(ent)) {
                // 本帧正由星斗场世界舞台亲手绘制该实体（含主 pass / 阴影 pass / 嵌套 pass），必须放行
                return;
            }
            // 隐藏原位静止的双人世界实体本体，防止与星斗场 3D 舞台角色出现双影重影
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onRenderGuiPre(RenderGuiEvent.Pre event) {
        if (isWorldStageActive()) {
            // 隐藏原版血条/快捷栏/准星与其他模组 HUD，由 ArenaScreen 专责叠加星斗场交互 UI 与电影后期
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (!isWorldStageActive()) {
            return;
        }
        RenderLevelStageEvent.Stage stage = event.getStage();
        if (stage != RenderLevelStageEvent.Stage.AFTER_ENTITIES
                && stage != RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        MultiBufferSource.BufferSource buf = mc.renderBuffers().bufferSource();
        PoseStack ps = event.getPoseStack();
        Vec3 camPos = event.getCamera().getPosition();
        try {
            if (stage == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
                ps.pushPose();
                ps.translate(
                        lockedStageOrigin.x - camPos.x,
                        lockedStageOrigin.y - camPos.y,
                        lockedStageOrigin.z - camPos.z);
                boolean ok;
                if (curSnap.caCinema() && curCaCam != null
                        && curSnap.attacker() instanceof AbstractClientPlayer atkPlayer) {
                    try (ArenaRenderActor.EquipmentScope actorScope = actorEquipment(curSnap, curSnap.attacker());
                         ArenaRenderActor.EquipmentScope victimScope = actorEquipment(curSnap, curSnap.defender())) {
                        ok = ArenaGeckoBridge.renderCaWorldOpaque(
                                ps, buf, atkPlayer, curSnap.defender(), curCaCam, curSnap.customElapsedSec(),
                                curSnap.defHurtFlash(), lockedElevated, curPackedLight, false);
                    }
                } else {
                    ok = renderStandardWorldOpaque(ps, buf, curPackedLight, false);
                }
                ps.popPose();
                worldOpaqueRendered = ok;
            } else if (stage == RenderLevelStageEvent.Stage.AFTER_PARTICLES && worldOpaqueRendered) {
                ps.pushPose();
                ps.translate(
                        lockedStageOrigin.x - camPos.x,
                        lockedStageOrigin.y - camPos.y,
                        lockedStageOrigin.z - camPos.z);
                if (curSnap.caCinema() && curCaCam != null
                        && curSnap.attacker() instanceof AbstractClientPlayer atkPlayer) {
                    try (ArenaRenderActor.EquipmentScope actorScope = actorEquipment(curSnap, curSnap.attacker());
                         ArenaRenderActor.EquipmentScope victimScope = actorEquipment(curSnap, curSnap.defender())) {
                        ArenaGeckoBridge.renderCaWorldTranslucent(
                                ps, buf, atkPlayer, curCaCam, curSnap.customElapsedSec(),
                                lockedElevated, curPackedLight, curCamRotation);
                    }
                } else {
                    renderStandardWorldTranslucent(ps, buf);
                }
                ps.popPose();
                worldRenderedThisFrame = true;
            }
        } catch (Throwable t) {
            warnOnce("Iris 世界阶段渲染星斗场舞台异常，本帧回退 GUI 舞台", t);
            worldOpaqueRendered = false;
            worldRenderedThisFrame = false;
        }
    }

    /**
     * Main-actor temporary equipment scope fed by the same {@code snap.animationActor()} the GUI uses.
     * Applies only on UUID match and restores every slot on close; S.atkEntity / S.defEntity are never swapped.
     */
    private static ArenaRenderActor.EquipmentScope actorEquipment(@Nullable ArenaScreen.ArenaWorldSnapshot snap,
                                                                 @Nullable LivingEntity entity) {
        return ArenaRenderActor.applySnapshotEquipment(entity, snap == null ? null : snap.animationActor());
    }

    /** 常规星斗场与爆回的不透明世界渲染（含实心地台、爆回 13 骨模型、攻守双方实体与击飞）。 */
    private static boolean renderStandardWorldOpaque(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                                     int baseLight, boolean shadowPass) {
        ArenaScreen.ArenaWorldSnapshot snap = curSnap;
        if (snap == null) {
            return false;
        }
        float atkScale = 1.0f + 0.30f * snap.focusK();
        com.besson.dice_game.combat.KongfuTrigger.AttackAnimSpec customSpec =
                com.besson.dice_game.combat.KongfuTrigger.byId(snap.customAnimId());
        String trailKey = (customSpec != null && !snap.customIdlePose()) ? customSpec.trailKey() : "";
        com.besson.dice_game.combat.MobAttackStyle mobStyle =
                com.besson.dice_game.combat.MobAttackStyle.byId(snap.mobAnimId());
        float atkH = snap.attacker() != null ? Math.min(2.6f, Math.max(0.6f, snap.attacker().getBbHeight())) : 1.8f;
        float defH = snap.defender() != null ? Math.min(2.6f, Math.max(0.6f, snap.defender().getBbHeight())) : 1.8f;

        ArenaCaHitVfx.ActivePointLight hitLight = null;
        if (!shadowPass) {
            if (!trailKey.isEmpty()) {
                hitLight = ArenaMotionTrailRenderer.sampleActiveLightForAnim(
                        trailKey, snap.customElapsedSec(), curAtkWorldX, atkScale * PLAYER_MODEL_SCALE);
            } else if (mobStyle != null) {
                hitLight = com.besson.dice_game.client.arena.ArenaMobProjectileRenderer.sampleActiveLight(
                        mobStyle, snap.mobElapsedSec(), curAtkAnchorWorldX, atkH, curDefWorldX, defH);
            }
        }
        int actorLight = shadowPass ? baseLight : ArenaCaHitVfx.boostPackedLightFor(baseLight, hitLight);

        if (lockedElevated) {
            ArenaWorldFloorRenderer.renderFloor(stagePose, buf, snap.anchor(), hitLight, baseLight, true, false);
        }

        // Preserve original slots. Counter animation is rendered at K's slot, with the opposite direction.
        for (int index = 0; index < 2; index++) {
            boolean left = index == 0;
            LivingEntity entity = left ? snap.attacker() : snap.defender();
            boolean actor = left != snap.counterActor();
            boolean victim = !actor;
            if (entity == null || (victim && snap.defHidden())) continue;
            float x = left ? curAtkWorldX : curDefWorldX;
            float y = left ? snap.atkYOffsetBlocks() : 0;
            float roll = 0;
            if (victim && snap.defFlying()) {
                float direction = snap.counterActor() ? -1 : 1;
                x -= snap.defFlyDxNorm() * curWScreen * direction;
                y -= snap.defFlyDyNorm() * STD_V_SCREEN;
                roll = -snap.defFlyRoll() * direction;
            }
            float scale = left ? atkScale : 1;
            byte chipMode = left ? snap.atkChipAnimMode() : snap.defChipAnimMode();
            net.minecraft.world.item.ItemStack main = entity.getMainHandItem(), off = entity.getOffhandItem();
            try (ArenaRenderActor.EquipmentScope actorScope = actorEquipment(snap, entity)) {
                if (snap.originalAttack() != null && entity.getUUID().equals(snap.originalAttack().actorId())) {
                    entity.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, snap.originalAttack().mainHand());
                    entity.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, snap.originalAttack().offHand());
                    if (actor && snap.throwActive()) {
                        entity.setItemInHand(snap.originalAttack().selectedHand(), net.minecraft.world.item.ItemStack.EMPTY);
                    }
                }
                boolean custom = false;
                boolean playingBakkaiOrCa = snap.customAnimId() != null && !snap.customIdlePose()
                        && (com.besson.dice_game.combat.KongfuTrigger.BAKKAI.id().equals(snap.customAnimId())
                                || ArenaGeckoBridge.isCaAnim(snap.customAnimId()));
                boolean allowGecko = (chipMode == com.besson.dice_game.battle.BattleState.CHIP_ANIM_NONE) || playingBakkaiOrCa;
                if (actor && allowGecko && snap.customAnimId() != null && entity instanceof AbstractClientPlayer player) {
                    stagePose.pushPose();
                    try {
                        stagePose.translate(x, y, 0);
                        if (snap.counterActor()) stagePose.scale(-1, 1, 1);
                        if (customSpec == null || !customSpec.stageFrontView()) stagePose.mulPose(Axis.YP.rotationDegrees(56));
                        stagePose.scale(scale, scale, scale);
                        custom = ArenaGeckoBridge.renderCustomFighterInWorld(stagePose, buf, player, snap.customAnimId(),
                                snap.customElapsedSec(), left ? ArenaGeckoBridge.SLOT_ATTACKER : ArenaGeckoBridge.SLOT_DEFENDER, actorLight);
                    } finally { stagePose.popPose(); }
                }
                if (!custom) renderVanillaStageEntity(stagePose, buf, entity, x, y, 0,
                        left ? -124f : 124f, roll, scale, victim && !shadowPass && snap.defHurtFlash(),
                        actor ? snap.vanillaAtkSwing() : -1, actor ? mobStyle : null,
                        snap.mobElapsedSec(), snap.mobAnimStartMs(), actorLight, chipMode);
            } finally {
                entity.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, main);
                entity.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, off);
            }
        }
        renderPursuitWorld(stagePose, buf, snap, actorLight, shadowPass);

        // 3. 怪物 3D 实体/物品投射物（箭矢、弩箭、三叉戟、喷溅药水、火球、风弹、雪球，同步吃光影与动态阴影）
        if (mobStyle != null) {
            com.besson.dice_game.client.arena.ArenaMobProjectileRenderer.renderOpaque(
                    stagePose, buf, mobStyle, snap.mobElapsedSec(),
                    curAtkAnchorWorldX, atkH, curDefWorldX, defH,
                    shadowPass ? LightTexture.FULL_BRIGHT : actorLight);
        }
        // 4. 星斗场「投掷 / 蓄力投掷」武器 3D 回旋飞向目标（同步吃实时光影与动态阴影）
        if (snap.throwActive() && snap.originalAttack() != null) {
            com.besson.dice_game.client.arena.ArenaThrownWeaponRenderer.renderInWorld(
                    stagePose, buf, snap.originalAttack(), snap.throwElapsedSec(), snap.dodged(),
                    curAtkAnchorWorldX, curDefWorldX, atkH, defH,
                    snap.atkChipAnimMode(), snap.defChipAnimMode(),
                    shadowPass ? LightTexture.FULL_BRIGHT : actorLight);
        }

        if (!shadowPass) {
            buf.endBatch();
        }
        return true;
    }

    /** 常规星斗场、怪物远程特效与爆回的半透明/自发光渲染（高空地台渐隐裙边 + 爆回流光/光点 + 怪物声波/药水/激光原生 Bloom）。 */
    private static void renderStandardWorldTranslucent(PoseStack stagePose, MultiBufferSource.BufferSource buf) {
        ArenaScreen.ArenaWorldSnapshot snap = curSnap;
        if (snap == null) {
            return;
        }
        try (ArenaRenderActor.EquipmentScope atkScope = actorEquipment(snap, snap.attacker());
             ArenaRenderActor.EquipmentScope defScope = actorEquipment(snap, snap.defender())) {
            renderStandardWorldTranslucentScoped(stagePose, buf, snap);
        }
    }

    /** Same frame content as {@link #renderStandardWorldTranslucent}; the caller already opened the main-actor equipment scope. */
    private static void renderStandardWorldTranslucentScoped(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                                            ArenaScreen.ArenaWorldSnapshot snap) {
        float atkScale = 1.0f + 0.30f * snap.focusK();
        com.besson.dice_game.combat.KongfuTrigger.AttackAnimSpec customSpec =
                com.besson.dice_game.combat.KongfuTrigger.byId(snap.customAnimId());
        String trailKey = (customSpec != null && !snap.customIdlePose()) ? customSpec.trailKey() : "";
        float atkH = snap.attacker() != null ? Math.min(2.6f, Math.max(0.6f, snap.attacker().getBbHeight())) : 1.8f;
        com.besson.dice_game.combat.MobAttackStyle mobStyle =
                com.besson.dice_game.combat.MobAttackStyle.byId(snap.mobAnimId());
        float defH = snap.defender() != null ? Math.min(2.6f, Math.max(0.6f, snap.defender().getBbHeight())) : 1.8f;

        ArenaCaHitVfx.ActivePointLight hitLight = null;
        if (!trailKey.isEmpty()) {
            hitLight = ArenaMotionTrailRenderer.sampleActiveLightForAnim(
                    trailKey, snap.customElapsedSec(), curAtkWorldX, atkScale * PLAYER_MODEL_SCALE);
        } else if (mobStyle != null) {
            hitLight = com.besson.dice_game.client.arena.ArenaMobProjectileRenderer.sampleActiveLight(
                    mobStyle, snap.mobElapsedSec(), curAtkAnchorWorldX, atkH, curDefWorldX, defH);
        }

        if (lockedElevated) {
            ArenaWorldFloorRenderer.renderFloor(stagePose, buf, snap.anchor(), hitLight, curPackedLight, false, true);
        }

        if (!trailKey.isEmpty()) {
            stagePose.pushPose();
            stagePose.translate(snap.counterActor() ? curDefWorldX : curAtkWorldX, 0.0, 0.0);
            if (snap.counterActor()) stagePose.scale(-1, 1, 1);
            float vfxScale = atkScale * PLAYER_MODEL_SCALE;
            stagePose.scale(vfxScale, vfxScale, vfxScale);
            ArenaMotionTrailRenderer.renderTrails(stagePose, buf, trailKey, snap.customElapsedSec());
            ArenaMotionTrailRenderer.renderHitSparksForAnim(stagePose, buf, trailKey,
                    snap.customElapsedSec(), curCamRotation);
            stagePose.popPose();
        }
        if (mobStyle != null) {
            com.besson.dice_game.client.arena.ArenaMobProjectileRenderer.renderTranslucent(
                    stagePose, buf, mobStyle, snap.mobElapsedSec(),
                    curAtkAnchorWorldX, atkH, curDefWorldX, defH, curCamRotation);
        }

        renderPursuitTranslucent(stagePose, buf, snap);
        buf.endBatch();
    }

    private static void renderPursuitWorld(PoseStack pose, MultiBufferSource.BufferSource buf,
            ArenaScreen.ArenaWorldSnapshot snap, int light, boolean shadowPass) {
        var frame = snap.chaseFrame();
        if (frame == null) return;
        var player = frame.actor().player();
        float wx = STD_EYE_X - (frame.xNorm() - .5f) * curWScreen;
        var saved = com.besson.dice_game.client.arena.ArenaMobAttackAnimator.applyPose(
                player, frame.attack(), frame.elapsedSec(), 0L);
        try {
            boolean rendered;
            pose.pushPose();
            try {
                pose.translate(wx, 0, 0);
                if (frame.mirror()) pose.scale(-1, 1, 1);
                rendered = ArenaGeckoBridge.renderPursuitWorld(pose, buf, player, frame.attack().animId(),
                        frame.elapsedSec(), frame.actor().slot(), light);
            } finally { pose.popPose(); }
            if (!rendered) renderVanillaStageEntity(pose, buf, player, wx, 0, 0,
                    frame.mirror() ? 124f : -124f, 0, 1, false,
                    frame.attacking() ? Math.min(1, frame.elapsedSec() / .3f) : 0,
                    null, -1, 0L, light, com.besson.dice_game.battle.BattleState.CHIP_ANIM_NONE);
        } finally { com.besson.dice_game.client.arena.ArenaMobAttackAnimator.restorePose(saved); }
    }

    private static void renderPursuitTranslucent(PoseStack pose, MultiBufferSource.BufferSource buf,
            ArenaScreen.ArenaWorldSnapshot snap) {
        var frame = snap.chaseFrame();
        if (frame == null || !frame.attacking()) return;
        var spec = com.besson.dice_game.combat.KongfuTrigger.byId(frame.attack().animId());
        if (spec == null || !spec.has3dTrailVfx()) return;
        pose.pushPose();
        try {
            pose.translate(STD_EYE_X - (frame.xNorm() - .5f) * curWScreen, 0, 0);
            if (frame.mirror()) pose.scale(-1, 1, 1);
            pose.scale(PLAYER_MODEL_SCALE, PLAYER_MODEL_SCALE, PLAYER_MODEL_SCALE);
            ArenaMotionTrailRenderer.renderTrails(pose, buf, spec.trailKey(), frame.elapsedSec());
            ArenaMotionTrailRenderer.renderHitSparksForAnim(pose, buf, spec.trailKey(), frame.elapsedSec(), curCamRotation);
        } finally { pose.popPose(); }
    }

    /** 在世界舞台指定位置以原版 {@link EntityRenderDispatcher} 渲染攻方或守方实体（自动备份并还原实体字段）。 */
    private static void renderVanillaStageEntity(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                                 LivingEntity ent, float wx, float wy, float wz,
                                                 float yawDeg, float rollDeg, float extraScale,
                                                 boolean hurtFlash, float atkSwing,
                                                 @Nullable com.besson.dice_game.combat.MobAttackStyle mobStyle,
                                                 float mobElapsedSec, long mobAnimStartMs,
                                                 int packedLight, byte chipMode) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        EntityRenderDispatcher dispatcher = mc.getEntityRenderDispatcher();

        int origHurt = ent.hurtTime;
        int origHurtDur = ent.hurtDuration;
        float or0 = ent.getYRot();
        float or1 = ent.yRotO;
        float or2 = ent.yBodyRot;
        float or3 = ent.yBodyRotO;
        float or4 = ent.getYHeadRot();
        float or5 = ent.yHeadRotO;
        float origAtk = ent.attackAnim;
        float origOAtk = ent.oAttackAnim;
        boolean origSwinging = ent.swinging;
        int origSwingTime = ent.swingTime;

        float bbH = Math.max(0.6f, ent.getBbHeight());
        float sizeCap = bbH > 2.6f ? (2.6f / bbH) : 1.0f;
        float finalScale = extraScale * sizeCap;

        com.besson.dice_game.client.arena.ArenaMobAttackAnimator.PoseSnapshot mobPose = null;
        float renderPartial = 1.0f;
        float extraLeanDeg = 0f;

        stagePose.pushPose();
        try {
            ent.hurtTime = hurtFlash ? 10 : 0;
            ent.hurtDuration = hurtFlash ? 10 : origHurtDur;
            ent.setYRot(0f);
            ent.yRotO = 0f;
            ent.yBodyRot = 0f;
            ent.yBodyRotO = 0f;
            ent.setYHeadRot(0f);
            ent.yHeadRotO = 0f;
            if (mobStyle != null && mobElapsedSec >= 0f) {
                mobPose = curSnap != null && curSnap.originalAttack() != null
                        ? com.besson.dice_game.client.arena.ArenaMobAttackAnimator.applyPose(
                                ent, curSnap.originalAttack(), mobElapsedSec, mobAnimStartMs) : null;
                if (mobPose != null) {
                    renderPartial = mobPose.renderPartialTick();
                    extraLeanDeg = mobPose.extraLeanDeg();
                }
            } else if (atkSwing >= 0f) {
                ent.attackAnim = atkSwing;
                ent.oAttackAnim = atkSwing;
                ent.swinging = atkSwing < 1f;
            } else {
                ent.attackAnim = 0f;
                ent.oAttackAnim = 0f;
                ent.swinging = false;
                ent.swingTime = 0;
            }

            stagePose.translate(wx, wy, wz);
            if (Math.abs(rollDeg) > 0.01f) {
                stagePose.translate(0.0f, 0.9f, 0.0f);
                stagePose.mulPose(Axis.ZP.rotationDegrees(rollDeg));
                stagePose.translate(0.0f, -0.9f, 0.0f);
            }
            stagePose.mulPose(Axis.YP.rotationDegrees(yawDeg));
            if (Math.abs(extraLeanDeg) > 0.05f) {
                stagePose.translate(0.0f, 0.75f * finalScale, 0.0f);
                stagePose.mulPose(Axis.XP.rotationDegrees(extraLeanDeg));
                stagePose.translate(0.0f, -0.75f * finalScale, 0.0f);
            }
            if (Math.abs(finalScale - 1.0f) > 0.001f) {
                stagePose.scale(finalScale, finalScale, finalScale);
            }

            // 筹码特殊姿态装饰方块（Iris 世界舞台与动态阴影同步渲染，支持单三高 / 单活版门 / 两者组合）：
            if (com.besson.dice_game.client.arena.ArenaChipPoseScope.hasThreeDirt(chipMode)) {
                com.besson.dice_game.client.arena.ArenaChipPoseScope.renderThreeDirtBlocks(stagePose, buf, packedLight);
                // 玩家位于第 3 块泥土顶面（+3.0 格），不做整体缩放
                stagePose.translate(0.0f, com.besson.dice_game.client.arena.ArenaChipPoseScope.THREE_DIRT_LIFT_BLOCKS, 0.0f);
            }
            if (com.besson.dice_game.client.arena.ArenaChipPoseScope.hasTrapdoor(chipMode)) {
                com.besson.dice_game.client.arena.ArenaChipPoseScope.renderTrapdoorRoof(stagePose, buf, packedLight);
            }

            // 按实体实例登记守卫：主 pass（以及下方任何嵌套/阴影 pass）都受实例级放行保护
            float passPartial = renderPartial;
            boolean chipSwinging = atkSwing > 0f;
            try (com.besson.dice_game.client.arena.ArenaChipPoseScope.PoseGuard chipGuard =
                         com.besson.dice_game.client.arena.ArenaChipPoseScope.enter(ent, chipMode, chipSwinging)) {
                runWithStageEntityGuard(ent, () -> {
                    dispatcher.setRenderShadow(false);
                    dispatcher.render(ent, 0.0, 0.0, 0.0, 0.0f, passPartial, stagePose, buf, packedLight);
                });
            }
        } finally {
            dispatcher.setRenderShadow(true);
            stagePose.popPose();
            com.besson.dice_game.client.arena.ArenaMobAttackAnimator.restorePose(mobPose);
            ent.hurtTime = origHurt;
            ent.hurtDuration = origHurtDur;
            ent.setYRot(or0);
            ent.yRotO = or1;
            ent.yBodyRot = or2;
            ent.yBodyRotO = or3;
            ent.setYHeadRot(or4);
            ent.yHeadRotO = or5;
            ent.attackAnim = origAtk;
            ent.oAttackAnim = origOAtk;
            ent.swinging = origSwinging;
            ent.swingTime = origSwingTime;
        }
    }

    private record StagePlacement(Vec3 origin, boolean elevated) {
    }

    /**
     * 动态计算星斗场世界舞台原点：
     * 先检查玩家原地是否对常规横版机位与 CA 关键机位无遮挡；若有遮挡则按维度抬至安全天空高度。
     */
    @Nullable
    private static StagePlacement resolveStageOrigin(ClientLevel level, LivingEntity anchor,
                                                     @Nullable ArenaCaCinematics cin) {
        double px = anchor.getX();
        double py = Math.floor(anchor.getY());
        double pz = anchor.getZ();
        Vec3 groundOrigin = new Vec3(px, py, pz);

        if (isOpenGroundClear(level, anchor, groundOrigin, cin)) {
            return new StagePlacement(groundOrigin, false);
        }

        // 下界无露天天空光影且基岩顶封闭：有遮挡时优雅回退原 GUI 舞台
        if (level.dimension() == Level.NETHER) {
            return null;
        }

        int maxSurfaceY = (int) py;
        int cx = Mth.floor(px);
        int cz = Mth.floor(pz);
        for (int dx = -14; dx <= 14; dx += 4) {
            for (int dz = -14; dz <= 14; dz += 4) {
                int sy = level.getHeight(Heightmap.Types.MOTION_BLOCKING, cx + dx, cz + dz);
                if (sy > maxSurfaceY) {
                    maxSurfaceY = sy;
                }
            }
        }

        double targetY;
        if (level.dimension() == Level.END) {
            targetY = Mth.clamp(Math.max(maxSurfaceY + 24.0, 128.0), 120.0, 236.0);
        } else {
            targetY = Math.max(maxSurfaceY + 24.0, py + 16.0);
            // 避开原版云层带（Y ≈ 192）防止大片白块横切镜头
            if (targetY >= 184.0 && targetY <= 208.0) {
                targetY = 212.0;
            }
            int maxBuild = level.getMaxBuildHeight() - 24;
            targetY = Math.min(targetY, Math.min(296.0, maxBuild));
        }

        return new StagePlacement(new Vec3(px, targetY, pz), true);
    }

    /** 检查原地地面与常规横版机位 + CA 关键机位视线是否全部无实心方块遮挡。 */
    private static boolean isOpenGroundClear(ClientLevel level, LivingEntity anchor,
                                             Vec3 origin, @Nullable ArenaCaCinematics cin) {
        // 1. 检查双人活动区（x ∈ [-4, +4], z ∈ [-1, +1]）脚下有实心地面且头顶 3 格内畅通
        int ox = Mth.floor(origin.x);
        int oy = Mth.floor(origin.y);
        int oz = Mth.floor(origin.z);
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                BlockPos below = new BlockPos(ox + dx, oy - 1, oz + dz);
                if (level.getBlockState(below).isAir() || !level.getBlockState(below).getFluidState().isEmpty()) {
                    return false;
                }
                for (int dy = 0; dy <= 2; dy++) {
                    BlockPos body = new BlockPos(ox + dx, oy + dy, oz + dz);
                    if (!level.getBlockState(body).getCollisionShape(level, body).isEmpty()) {
                        return false;
                    }
                }
            }
        }

        // 2. 检查星斗场常规横版相机视线无遮挡
        Vec3 center = new Vec3(origin.x, origin.y + 1.0, origin.z);
        Vec3 stdEye = new Vec3(origin.x + STD_EYE_X, origin.y + STD_EYE_Y, origin.z + STD_EYE_Z);
        if (!isSightClear(level, anchor, stdEye, center)) {
            return false;
        }

        // 3. 若已加载 CA 分镜，一并检查 CA 全部 19 段机位（保证半途触发 CA 时绝不穿墙）
        if (cin != null) {
            for (ArenaCaCinematics.Shot sh : cin.shots()) {
                Vec3 eye = new Vec3(
                        origin.x + sh.startEye()[0] / 16.0,
                        origin.y + sh.startEye()[1] / 16.0,
                        origin.z + sh.startEye()[2] / 16.0);
                if (!isSightClear(level, anchor, eye, center)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean isSightClear(ClientLevel level, LivingEntity anchor, Vec3 eye, Vec3 target) {
        BlockPos eyePos = BlockPos.containing(eye.x, eye.y, eye.z);
        if (!level.getBlockState(eyePos).getCollisionShape(level, eyePos).isEmpty()) {
            return false;
        }
        HitResult hit = level.clip(new ClipContext(
                eye, target, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, anchor));
        return hit.getType() == HitResult.Type.MISS;
    }

    private static void warnOnce(String msg, Throwable t) {
        if (WARN_LOGGED.compareAndSet(false, true)) {
            DiceGameMod.LOGGER.warn("[星斗场] {}", msg, t);
        }
    }
}
