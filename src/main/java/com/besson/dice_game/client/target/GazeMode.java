package com.besson.dice_game.client.target;

import java.util.ArrayList;
import java.util.List;

import org.lwjgl.glfw.GLFW;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.client.UiSound;
import com.besson.dice_game.client.ClientPayloadHandlers;
import com.besson.dice_game.net.TargetChoosePayload;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * 本维射线选择器。候选快照完整发布后才接受输入；动态目标携带 UUID 回服复验。
 * 无限范围的本地几何为请求玩家 boundingBox.inflate(simulationDistance * 16) 的
 * 三轴 AABB 相交，有限范围保留距离球。客户端不推断服务端私有 predicate。
 * Tab 可打开完整 UUID 列表/地图，选择远端在线玩家、已加载悬赏目标或自身。
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class GazeMode {

    /** 与服务端会话同寿命（75 秒），超时就当放弃 */
    private static final int LIMIT_TICKS = 75 * 20;
    /** 提示字幕只闪 0.5 秒，之后不再占屏幕 */
    private static final int HINT_TICKS = 10;
    /** 实体数 ≥300 开始降频（每 2 帧扫一次） */
    private static final int DENSE_L1 = 300;
    /** 实体数 ≥400 进一步降频（每 4 帧扫一次） */
    private static final int DENSE_L2 = 400;

    private static boolean active;
    private static int sessionId;
    private static long snapshotId;
    private static TargetSnapshotAssembler.Snapshot snapshot;
    private static int kind = 2;
    private static double range;
    private static int startSlot = -1;
    private static int ticks;
    private static int hintTicks;
    /** 这次选目标的来源（{@code card:xxx} / {@code role:22} / 空串），决定用哪个键确认 */
    private static String source = "";
    /** 候选缓存（仅在密集场景启用） */
    private static List<LivingEntity> cachedTargets;
    private static int cacheTicks;

    private GazeMode() {
    }

    public static boolean active() {
        return active;
    }

    /** 服务端完整快照：进入视线模式；不使用 entityId 决定身份。 */
    public static void begin(TargetSnapshotAssembler.Snapshot published) {
        if (!ClientPayloadHandlers.canConfirmTarget(published.sessionId(), published.snapshotId())) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        snapshot = published;
        sessionId = published.sessionId();
        snapshotId = published.snapshotId();
        kind = published.metadata().kind();
        range = published.metadata().range();
        source = published.metadata().source();
        startSlot = mc.player == null ? -1 : mc.player.getInventory().selected;
        ticks = 0;
        hintTicks = HINT_TICKS;
        cachedTargets = null;
        cacheTicks = 0;
        active = true;
        SelectorGlint.on();
        UiSound.play(DiceGameMod.SND_UI_EVENT_IN);
    }

    /** New snapshot/session or disconnect invalidates input without sending an old cancellation. */
    public static void clear() {
        active = false;
        snapshot = null;
        hintTicks = 0;
        cachedTargets = null;
        cacheTicks = 0;
        SelectorGlint.off();
    }

    /** 角色技能发起的选目标（用技能键确认） */
    public static boolean roleSource() {
        return source.startsWith("role:");
    }

    /**
     * 第二次右键：对指向的实体结算。
     *
     * <p>没指到有效目标时：附魔光效熄灭 + 播放取消音效，<b>不出字幕</b>（§64 用户裁定）。</p>
     */
    public static void confirm() {
        if (!active || !ClientPayloadHandlers.canConfirmTarget(sessionId, snapshotId)) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        Entity cam = mc.getCameraEntity() != null ? mc.getCameraEntity() : mc.player;
        // Always re-evaluate at the input instant, not against the dense-scene render cache.
        LivingEntity target = cam == null ? null : aimTarget(cam, inRange(cam, effectiveRange()));
        if (target == null) {
            cancel(null);
            return;
        }
        ClientPayloadHandlers.finishTargetSelection(sessionId, snapshotId);
        com.besson.dice_game.net.ClientNet.send(new TargetChoosePayload(
                sessionId, snapshotId, target.getUUID(), target.getId(), TargetChoosePayload.VIEW_GAZE));
        clear();
    }

    /** Explicit cancellation leaves the card/cooldown untouched on the server. */
    public static void cancel(String why) {
        if (!active) {
            return;
        }
        ClientPayloadHandlers.finishTargetSelection(sessionId, snapshotId);
        com.besson.dice_game.net.ClientNet.send(new TargetChoosePayload(
                sessionId, snapshotId, null, -1, TargetChoosePayload.VIEW_GAZE));
        clear();
        UiSound.cancel();
        if (why != null) {
            hint(why);
        }
    }

    // ------------------------------------------------------------------ 判定

    /** Explicit scope only: a zero display radius never implies an unlimited finite rule. */
    private static double effectiveRange() {
        if (snapshot == null) {
            return 0;
        }
        return snapshot.metadata().scope() == TargetSnapshotAssembler.UNLIMITED
                ? snapshot.metadata().simulationDistance() * 16.0 : Math.max(0.0, range);
    }

    private static boolean isValid(LivingEntity e, Entity cam) {
        Player requester = Minecraft.getInstance().player;
        if (requester == null || e == cam || !e.isAlive() || e.isRemoved() || e.isSpectator()) {
            return false;
        }
        if (kind != 3 && e.getUUID().equals(requester.getUUID())) {
            return false;
        }
        if (snapshot == null || (!snapshot.metadata().allowDynamicTargets()
                && !snapshot.targetUuids().contains(e.getUUID()))) {
            return false;
        }
        return switch (kind) {
            case 0, 3 -> e instanceof Player;
            case 1 -> !(e instanceof Player);
            case 2 -> true;
            default -> false;
        };
    }

    /** The requester anchors scope; the camera is used only for the ray itself. */
    private static List<LivingEntity> inRange(Entity cam, double r) {
        Minecraft mc = Minecraft.getInstance();
        List<LivingEntity> list = new ArrayList<>();
        if (mc.level == null || mc.player == null || snapshot == null) {
            return list;
        }
        boolean unlimited = snapshot.metadata().scope() == TargetSnapshotAssembler.UNLIMITED;
        if (!unlimited && (snapshot.metadata().scope() != TargetSnapshotAssembler.FINITE || r <= 0)) {
            return list;
        }
        AABB box = mc.player.getBoundingBox().inflate(r);
        for (LivingEntity e : mc.level.getEntitiesOfClass(LivingEntity.class, box, e -> isValid(e, cam))) {
            if (unlimited ? box.intersects(e.getBoundingBox()) : e.distanceToSqr(mc.player) <= r * r) {
                list.add(e);
            }
        }
        return list;
    }

    /**
     * 取候选列表：稀疏场景每帧现算，密集场景降频缓存。
     *
     * <p>用户 2026-11-15：实体数 ≥300 时降频，≥400 时进一步降频。稀疏场景不降频，
     * 保证选目标的手感（框跟随准星无延迟）。</p>
     */
    private static List<LivingEntity> targetsFor(Entity cam, double r) {
        if (cachedTargets != null && cacheTicks > 0) {
            cacheTicks--;
            return cachedTargets;
        }
        List<LivingEntity> fresh = inRange(cam, r);
        int n = fresh.size();
        int interval = 1;
        if (n >= DENSE_L2) {
            interval = 4;
        } else if (n >= DENSE_L1) {
            interval = 2;
        }
        if (interval > 1) {
            cachedTargets = fresh;
            cacheTicks = interval - 1;
        } else {
            cachedTargets = null;
            cacheTicks = 0;
        }
        return fresh;
    }

    /**
     * §172：改成**射线与碰撞箱求交**，不再用「到目标中心的夹角 &lt; 5°」。
     *
     * <p>用户反馈「铁傀儡、坚守者这类高个子选不中，只有史莱姆能选」：旧实现比的是
     * 视线与「碰撞箱中心」的夹角，而中心在脚底与头顶的中点——玩家平视时，
     * 高个子怪的中心在视线下方好几度、矮个子怪又在上方，5° 的锥很容易擦掉。
     * 现在只要准星射线能碰到碰撞箱（外扩 0.15 容错）就算选中，按命中点距离取最近。</p>
     *
     * <p>候选列表由调用方传入，不再自己扫一遍：旧实现每次判定都重扫一次范围，
     * 渲染帧里 {@code inRange} + {@code aimTarget} 内部再 {@code inRange}，
     * 每帧扫两遍。</p>
     */
    private static LivingEntity aimTarget(Entity cam, List<LivingEntity> candidates) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || cam == null || candidates.isEmpty()) {
            return null;
        }
        double r = effectiveRange();
        Vec3 eye = cam.getEyePosition(1.0f);
        if (snapshot != null && snapshot.metadata().scope() == TargetSnapshotAssembler.UNLIMITED) {
            // A sphere-length ray would lose the AABB corners/vertical boundary. Reach every
            // candidate box, including boxes which intersect scope but extend beyond its edge.
            for (LivingEntity candidate : candidates) {
                AABB box = candidate.getBoundingBox().inflate(0.15D);
                double dx = Math.max(Math.abs(box.minX - eye.x), Math.abs(box.maxX - eye.x));
                double dy = Math.max(Math.abs(box.minY - eye.y), Math.abs(box.maxY - eye.y));
                double dz = Math.max(Math.abs(box.minZ - eye.z), Math.abs(box.maxZ - eye.z));
                r = Math.max(r, Math.sqrt(dx * dx + dy * dy + dz * dz));
            }
        }
        Vec3 look = cam.getViewVector(1.0f).normalize();
        Vec3 end = eye.add(look.scale(r));
        LivingEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (LivingEntity e : candidates) {
            java.util.Optional<Vec3> hit = e.getBoundingBox().inflate(0.15D).clip(eye, end);
            if (hit.isEmpty()) {
                continue;
            }
            double dist = hit.get().distanceToSqr(eye);
            if (dist >= bestDist) {
                continue;
            }
            // 隔墙不算：从眼睛到命中点打一条只碰方块的射线
            BlockHitResult clip = mc.level.clip(new ClipContext(eye, hit.get(),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, cam));
            if (clip.getType() != HitResult.Type.MISS) {
                continue;
            }
            bestDist = dist;
            best = e;
        }
        return best;
    }

    private static void hint(String text) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.displayClientMessage(Component.literal(text), true);
        }
    }

    // ------------------------------------------------------------------ 事件

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        if (!active) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !ClientPayloadHandlers.canConfirmTarget(sessionId, snapshotId)) {
            clear();
            return;
        }
        if (mc.screen != null) {
            // 打开任意界面（包括暂停菜单）都视为放弃，避免「界面后面还挂着一次待确认」
            cancel(null);
            return;
        }
        if (mc.player.getInventory().selected != startSlot) {
            cancel("\u00a77已取消 \u00b7 切换了快捷栏");
            return;
        }
        if (hintTicks > 0) {
            hintTicks--;
        }
        if (++ticks > LIMIT_TICKS) {
            cancel("\u00a77已取消 \u00b7 超时");
        }
    }

    /** 右键（使用物品）被截下来当作「确认」，不再触发第二次用牌 */
    @SubscribeEvent
    public static void onUseKey(InputEvent.InteractionKeyMappingTriggered event) {
        if (!active || !event.isUseItem() || event.isAttack()) {
            return;
        }
        // 角色技能的选目标：右键只吞掉（避免拿刀直接发起决斗），确认交给技能键
        if (roleSource()) {
            event.setCanceled(true);
            return;
        }
        event.setCanceled(true);
        confirm();
    }

    @SubscribeEvent
    public static void onKey(InputEvent.Key event) {
        if (!active) {
            return;
        }
        if (event.getKey() == GLFW.GLFW_KEY_TAB && event.getAction() == GLFW.GLFW_PRESS) {
            TargetSnapshotAssembler.Snapshot published = snapshot;
            clear();
            if (published != null) {
                TargetScreen.openList(published);
            }
            return;
        }
        if (event.getKey() == GLFW.GLFW_KEY_ESCAPE && event.getAction() == GLFW.GLFW_PRESS) {
            // InputEvent.Key 不可取消：这里只负责清会话，暂停菜单仍会照常打开（再按一次 Esc 关掉）
            cancel("\u00a77已取消");
            return;
        }
        // 角色技能：技能键 = 确认（与发起技能同一个键）
        if (roleSource() && event.getAction() == GLFW.GLFW_PRESS
                && event.getKey() == com.besson.dice_game.client.combat.CombatKeys.ROLE_SKILL.getKey()
                        .getValue()) {
            confirm();
        }
    }

    /**
     * 碰撞箱描边：照原版 {@code EntityRenderDispatcher#renderHitbox} 的写法画
     * （同一套 AABB + 位姿平移），只换颜色——<b>只画指向的那一个</b>，黄色。
     *
     * <p>范围不是服务端候选快照，而是按 {@code kind + range} 现算；实体数 ≥300 的
     * 密集场景会降频缓存（见 {@link #targetsFor}），稀疏场景仍是每帧现算，
     * 所以玩家走两步后新进视野的目标也会立刻能选中。</p>
     *
     * <p>不再给范围内的其他目标画绿框：实体堆在一起时几十个框互相重叠，
     * 反而看不出准星到底指着谁。</p>
     */
    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (!active || event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return;
        }
        Entity cam = mc.getCameraEntity() != null ? mc.getCameraEntity() : mc.player;
        if (cam == null) {
            return;
        }
        double r = effectiveRange();
        List<LivingEntity> targets = targetsFor(cam, r);
        LivingEntity aimed = aimTarget(cam, targets);
        if (aimed == null) {
            // 没指向目标 → 不画任何框
            return;
        }
        Vec3 camPos = event.getCamera().getPosition();
        float pt = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        PoseStack ps = event.getPoseStack();
        VertexConsumer vb = mc.renderBuffers().bufferSource().getBuffer(RenderType.lines());
        // 完全照 renderHitbox：先把位姿挪到实体插值后的位置，
        // 再用「相对实体原点」的包围盒（getBoundingBox().move(-x,-y,-z)），颜色是唯一的区别。
        double x = Mth.lerp(pt, aimed.xOld, aimed.getX());
        double y = Mth.lerp(pt, aimed.yOld, aimed.getY());
        double z = Mth.lerp(pt, aimed.zOld, aimed.getZ());
        AABB box = aimed.getBoundingBox().move(-aimed.getX(), -aimed.getY(), -aimed.getZ());
        ps.pushPose();
        ps.translate(x - camPos.x, y - camPos.y, z - camPos.z);
        LevelRenderer.renderLineBox(ps, vb, box, 1.0f, 0.86f, 0.20f, 1.0f);   // 指向：黄
        ps.popPose();
        mc.renderBuffers().bufferSource().endBatch(RenderType.lines());
    }

    /** 只闪 0.5 秒的一句提示，不常驻 */
    @SubscribeEvent
    public static void onRenderHud(RenderGuiEvent.Post event) {
        if (!active || hintTicks <= 0) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        GuiGraphics g = event.getGuiGraphics();
        int cx = mc.getWindow().getGuiScaledWidth() / 2;
        // 画在快捷栏正上方（原版行动栏的位置），时长由 hintTicks 精确控制在 0.5 秒
        int cy = mc.getWindow().getGuiScaledHeight() - 58;
        String confirmKey = roleSource()
                ? com.besson.dice_game.client.combat.CombatKeys.ROLE_SKILL.getTranslatedKeyMessage().getString()
                : "右键";
        g.drawCenteredString(mc.font, "\u00a7e再次" + confirmKey + "使用 · Tab 列表", cx, cy, 0xFFFFFFFF);
    }
}
