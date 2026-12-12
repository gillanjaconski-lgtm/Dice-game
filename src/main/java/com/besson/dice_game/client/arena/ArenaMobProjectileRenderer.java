package com.besson.dice_game.client.arena;

import java.lang.reflect.Field;

import javax.annotation.Nullable;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.MobAttackStyle;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.projectile.EvokerFangs;
import net.minecraft.world.entity.projectile.LlamaSpit;
import net.minecraft.world.entity.projectile.ShulkerBullet;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraft.world.entity.projectile.windcharge.BreezeWindCharge;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
/**
 * 星斗场怪物攻击投射物与 3D 特效渲染器（零 GeckoLib / 零 Iris 依赖）。
 *
 * <p>同时服务于 <b>Iris 实时光影 3D 世界舞台</b>（不透明实体/物品进 {@code AFTER_ENTITIES} + 阴影通道，
 * 自发光/加法特效进 {@code AFTER_PARTICLES} 直出原生 Bloom）与 <b>非光影 GUI 回退舞台</b>，
 * 同一套本地 3D 坐标与轨迹数学确保双通道表现 1:1 一致。</p>
 *
 * <h2>覆盖演出</h2>
 * <ul>
 *   <li>骷髅/掠夺者：原版 3D {@link Arrow} 箭矢 + 疾风尾迹；</li>
 *   <li>女巫：原版 3D 旋转瞬间伤害喷溅药水 + 命中紫色药水爆裂飞溅；</li>
 *   <li>监守者：胸口青蓝蓄力核 + 9 道交错扩张的 3D 声波环（Sonic Boom）与冲击光柱；</li>
 *   <li>恼鬼：弧线俯冲红白残影拖尾 + 穿身斩击星芒；</li>
 *   <li>溺尸三叉戟 / 烈焰人与恶魂火球 / 旋风人风弹 / 唤魔者地底尖牙 / 守卫者变色光束 / 潜影贝导弹 / 雪球 / 羊驼吐沫。</li>
 * </ul>
 */
@OnlyIn(Dist.CLIENT)
public final class ArenaMobProjectileRenderer {

    private static final ResourceLocation T_STAR = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "textures/gui/arena2/star.png");
    private static final ResourceLocation T_DRAGON_FIREBALL = ResourceLocation.withDefaultNamespace(
            "textures/entity/enderdragon/dragon_fireball.png");
    private static final Quaternionf GUI_CAM_ROT = new Quaternionf();
    private static final float GUI_PROJ_Z = 290f;

    @Nullable
    private static ClientLevel cachedLevel;
    @Nullable
    private static Arrow dummyArrow;
    @Nullable
    private static ThrownTrident dummyTrident;
    @Nullable
    private static EvokerFangs dummyEvokerFangs;
    @Nullable
    private static ShulkerBullet dummyShulkerBullet;
    @Nullable
    private static LlamaSpit dummyLlamaSpit;
    @Nullable
    private static WitherSkull dummyWitherSkull;
    @Nullable
    private static BreezeWindCharge dummyWindCharge;
    @Nullable
    private static ItemStack splashHarmingStack;
    @Nullable
    private static ItemStack fireChargeStack;
    @Nullable
    private static ItemStack windChargeStack;
    @Nullable
    private static ItemStack snowballStack;

    // EvokerFangs 客户端咬合进度反射句柄
    private static boolean fangsReflectInit = false;
    @Nullable
    private static Field fangsStartedField;
    @Nullable
    private static Field fangsLifeField;

    private ArenaMobProjectileRenderer() {
    }

    public static void clearCache() {
        cachedLevel = null;
        dummyArrow = null;
        dummyTrident = null;
        dummyEvokerFangs = null;
        dummyShulkerBullet = null;
        dummyLlamaSpit = null;
        dummyWitherSkull = null;
        dummyWindCharge = null;
    }

    private static void ensureDummies(ClientLevel level) {
        if (cachedLevel != level) {
            cachedLevel = level;
            dummyArrow = new Arrow(EntityType.ARROW, level);
            dummyTrident = new ThrownTrident(EntityType.TRIDENT, level);
            dummyEvokerFangs = new EvokerFangs(EntityType.EVOKER_FANGS, level);
            dummyShulkerBullet = new ShulkerBullet(EntityType.SHULKER_BULLET, level);
            dummyLlamaSpit = new LlamaSpit(EntityType.LLAMA_SPIT, level);
            dummyWitherSkull = new WitherSkull(EntityType.WITHER_SKULL, level);
            dummyWindCharge = new BreezeWindCharge(EntityType.BREEZE_WIND_CHARGE, level);
        }
        if (splashHarmingStack == null) {
            splashHarmingStack = PotionContents.createItemStack(Items.SPLASH_POTION, Potions.HARMING);
        }
        if (fireChargeStack == null) {
            fireChargeStack = new ItemStack(Items.FIRE_CHARGE);
        }
        if (windChargeStack == null) {
            windChargeStack = new ItemStack(Items.WIND_CHARGE);
        }
        if (snowballStack == null) {
            snowballStack = new ItemStack(Items.SNOWBALL);
        }
    }

    private static void ensureFangsReflect() {
        if (fangsReflectInit) {
            return;
        }
        fangsReflectInit = true;
        try {
            Field fStarted = EvokerFangs.class.getDeclaredField("clientSideAttackStarted");
            fStarted.setAccessible(true);
            fangsStartedField = fStarted;

            Field fLife = EvokerFangs.class.getDeclaredField("lifeTicks");
            fLife.setAccessible(true);
            fangsLifeField = fLife;
        } catch (Throwable ignored) {
            fangsStartedField = null;
            fangsLifeField = null;
        }
    }
    /** 采样怪物远程/特殊攻击（监守者声波、女巫药水炸裂、火球、守卫者射线等）的实时 3D 动态点光源。 */
    @Nullable
    public static ArenaCaHitVfx.ActivePointLight sampleActiveLight(
            MobAttackStyle style, float elapsedSec,
            float atkX, float atkH, float defX, float defH) {
        if (style == null || elapsedSec < 0f) {
            return null;
        }
        float startX = atkX - 0.35f;
        float startY = Math.max(0.75f, atkH * 0.62f);
        float endX = defX + 0.08f;
        float endY = Math.max(0.65f, defH * 0.56f);

        return switch (style) {
            case WARDEN -> {
                float chargeStart = 0.12f;
                float boom = style.releaseSeconds();
                if (elapsedSec >= chargeStart && elapsedSec < boom) {
                    float k = Mth.clamp((elapsedSec - chargeStart) / (boom - chargeStart), 0f, 1f);
                    float pulse = 0.82f + 0.18f * (float) Math.sin(elapsedSec * 22f);
                    yield new ArenaCaHitVfx.ActivePointLight(
                            startX, Math.max(1.25f, atkH * 0.60f), 0f,
                            3.2f, 1.05f * k * pulse, 0.12f, 0.88f, 0.96f);
                }
                if (elapsedSec >= boom && elapsedSec < boom + 0.55f) {
                    float k = (elapsedSec - boom) / 0.55f;
                    float waveU = Mth.clamp((elapsedSec - boom) / 0.14f, 0f, 1f);
                    float lx = Mth.lerp(waveU, startX, endX);
                    float ly = Mth.lerp(waveU, Math.max(1.25f, atkH * 0.60f), endY);
                    float inten = 2.15f * (1f - k) * (1f - k * 0.35f);
                    yield new ArenaCaHitVfx.ActivePointLight(lx, ly, 0f, 5.2f, inten, 0.18f, 0.95f, 1.0f);
                }
                yield null;
            }
            case WITCH -> {
                float hit = style.hitSeconds();
                if (elapsedSec >= hit && elapsedSec < hit + 0.38f) {
                    float k = (elapsedSec - hit) / 0.38f;
                    float inten = 1.65f * (1f - k) * (1f - k);
                    yield new ArenaCaHitVfx.ActivePointLight(endX, endY, 0f, 3.8f, inten, 0.82f, 0.22f, 0.95f);
                }
                yield null;
            }
            case FIREBALL, GHAST_FIREBALL -> {
                float rel = style.releaseSeconds();
                float hit = style.hitSeconds();
                if (elapsedSec >= rel && elapsedSec <= hit) {
                    float u = Mth.clamp((elapsedSec - rel) / Math.max(0.05f, hit - rel), 0f, 1f);
                    float lx = Mth.lerp(u, startX, endX);
                    float ly = Mth.lerp(u, startY, endY);
                    float boost = style == MobAttackStyle.GHAST_FIREBALL ? 1.85f : 1.35f;
                    yield new ArenaCaHitVfx.ActivePointLight(lx, ly, 0f, 4.2f, boost, 1.0f, 0.52f, 0.14f);
                }
                if (elapsedSec > hit && elapsedSec < hit + 0.30f) {
                    float k = (elapsedSec - hit) / 0.30f;
                    yield new ArenaCaHitVfx.ActivePointLight(endX, endY, 0f, 4.5f, 1.9f * (1f - k), 1.0f, 0.58f, 0.18f);
                }
                yield null;
            }
            case ENDER_DRAGON_BREATH -> {
                float rel = style.releaseSeconds();
                float hit = style.hitSeconds();
                if (elapsedSec >= rel && elapsedSec <= hit) {
                    float u = Mth.clamp((elapsedSec - rel) / Math.max(0.05f, hit - rel), 0f, 1f);
                    float lx = Mth.lerp(u, startX, endX);
                    float ly = Mth.lerp(u, startY, endY);
                    yield new ArenaCaHitVfx.ActivePointLight(lx, ly, 0f, 4.6f, 1.55f, 0.85f, 0.20f, 0.98f);
                }
                if (elapsedSec > hit && elapsedSec < hit + 0.42f) {
                    float k = (elapsedSec - hit) / 0.42f;
                    yield new ArenaCaHitVfx.ActivePointLight(endX, endY, 0f, 5.0f, 1.85f * (1f - k), 0.88f, 0.24f, 1.0f);
                }
                yield null;
            }
            case WITHER_SKULL -> {
                float rel = style.releaseSeconds();
                float hit = style.hitSeconds();
                if (elapsedSec >= rel && elapsedSec <= hit) {
                    float u = Mth.clamp((elapsedSec - rel) / Math.max(0.05f, hit - rel), 0f, 1f);
                    float lx = Mth.lerp(u, startX, endX);
                    float ly = Mth.lerp(u, startY, endY);
                    yield new ArenaCaHitVfx.ActivePointLight(lx, ly, 0f, 3.4f, 1.05f, 0.55f, 0.45f, 0.85f);
                }
                if (elapsedSec > hit && elapsedSec < hit + 0.30f) {
                    float k = (elapsedSec - hit) / 0.30f;
                    yield new ArenaCaHitVfx.ActivePointLight(endX, endY, 0f, 4.0f, 1.45f * (1f - k), 0.58f, 0.42f, 0.90f);
                }
                yield null;
            }
            case GUARDIAN -> {
                float rel = style.releaseSeconds();
                float hit = style.hitSeconds();
                if (elapsedSec >= rel && elapsedSec < hit + 0.18f) {
                    float k = Mth.clamp((elapsedSec - rel) / Math.max(0.05f, hit - rel), 0f, 1f);
                    float[] col = guardianBeamColor(k);
                    yield new ArenaCaHitVfx.ActivePointLight(
                            (startX + endX) * 0.5f, (startY + endY) * 0.5f, 0f,
                            4.0f, 0.7f + 1.1f * k, col[0], col[1], col[2]);
                }
                yield null;
            }
            case VEX -> {
                float hit = style.hitSeconds();
                if (elapsedSec >= hit && elapsedSec < hit + 0.24f) {
                    float k = (elapsedSec - hit) / 0.24f;
                    yield new ArenaCaHitVfx.ActivePointLight(endX, endY, 0f, 3.0f, 1.25f * (1f - k), 1.0f, 0.35f, 0.35f);
                }
                yield null;
            }
            default -> null;
        };
    }

    /**
     * 渲染怪物实体/物品类不透明投射物（箭矢、弩箭、三叉戟、喷溅药水瓶、火球、风弹、雪球）。
     * 在 Iris 世界舞台的 {@code AFTER_ENTITIES}（及可选阴影通道）中调用。
     */
    public static void renderOpaque(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                    MobAttackStyle style, float elapsedSec,
                                    float atkX, float atkH, float defX, float defH,
                                    int packedLight) {
        if (style == null || elapsedSec < 0f) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc != null ? mc.level : null;
        if (mc == null || level == null) {
            return;
        }
        ensureDummies(level);

        float rel = style.releaseSeconds();
        float hit = style.hitSeconds();
        float startX = atkX - 0.36f;
        float startY = Math.max(0.75f, atkH * 0.62f);
        float endX = defX + 0.12f;
        float endY = Math.max(0.65f, defH * 0.56f);

        // 唤魔者尖牙：原版 3D EvokerFangs 实体从地面依次钻出并咬合（持续到总收招，不被 hit+0.03f 提前截断）
        if (style == MobAttackStyle.EVOKER) {
            if (elapsedSec >= rel && elapsedSec <= style.totalSeconds()) {
                renderDummyEvokerFangsRow(stagePose, buf, mc.getEntityRenderDispatcher(),
                        rel, elapsedSec, atkX, defX, packedLight);
            }
            return;
        }

        if (elapsedSec < rel || elapsedSec > hit + 0.03f) {
            return;
        }
        float u = Mth.clamp((elapsedSec - rel) / Math.max(0.04f, hit - rel), 0f, 1f);

        switch (style) {
            case BOW, CROSSBOW, RANGED_GENERIC -> {
                float arcH = style == MobAttackStyle.CROSSBOW ? 0.08f : 0.30f;
                float px = Mth.lerp(u, startX, endX);
                float py = parabolicY(startY, endY, arcH, u);
                float dy = (endY - startY) + 4f * arcH * (1f - 2f * u);
                float pitchDeg = (float) Math.toDegrees(Math.atan2(dy, Math.max(0.15f, Math.abs(endX - startX))));
                renderDummyArrow(stagePose, buf, mc.getEntityRenderDispatcher(), px, py, pitchDeg, packedLight);
            }
            case TRIDENT -> {
                float arcH = 0.24f;
                float px = Mth.lerp(u, startX, endX);
                float py = parabolicY(startY, endY, arcH, u);
                float dy = (endY - startY) + 4f * arcH * (1f - 2f * u);
                float pitchDeg = (float) Math.toDegrees(Math.atan2(dy, Math.max(0.15f, Math.abs(endX - startX))));
                renderDummyTrident(stagePose, buf, mc.getEntityRenderDispatcher(), px, py, pitchDeg, packedLight);
            }
            case WITCH -> {
                float arcH = 1.28f;
                float px = Mth.lerp(u, startX, endX);
                float py = parabolicY(startY + 0.15f, endY, arcH, u);
                renderSpinningItem(stagePose, buf, mc.getItemRenderer(), level,
                        splashHarmingStack, px, py, 1.65f, elapsedSec * 560f, packedLight);
            }
            case FIREBALL, GHAST_FIREBALL -> {
                float px = Mth.lerp(u, startX, endX);
                float py = Mth.lerp(u, startY, endY);
                float sc = style == MobAttackStyle.GHAST_FIREBALL ? 2.60f : 1.45f;
                renderSpinningItem(stagePose, buf, mc.getItemRenderer(), level,
                        fireChargeStack, px, py, sc, elapsedSec * 720f, LightTexture.FULL_BRIGHT);
            }
            case WITHER_SKULL -> {
                float px = Mth.lerp(u, startX, endX);
                float py = Mth.lerp(u, startY + 0.12f, endY);
                renderDummyWitherSkull(stagePose, buf, mc.getEntityRenderDispatcher(),
                        px, py, LightTexture.FULL_BRIGHT);
            }
            case WIND_CHARGE -> {
                float px = Mth.lerp(u, startX, endX);
                float py = Mth.lerp(u, startY, endY);
                if (!renderDummyWindCharge(stagePose, buf, mc.getEntityRenderDispatcher(),
                        px, py, elapsedSec, LightTexture.FULL_BRIGHT)) {
                    renderSpinningItem(stagePose, buf, mc.getItemRenderer(), level,
                            windChargeStack, px, py, 1.55f, elapsedSec * 900f, LightTexture.FULL_BRIGHT);
                }
            }
            case SHULKER -> {
                float px = Mth.lerp(u, startX, endX);
                float py = Mth.lerp(u, Math.max(0.55f, atkH * 0.55f), endY) + 0.55f * (float) Math.sin(u * Math.PI);
                renderDummyShulkerBullet(stagePose, buf, mc.getEntityRenderDispatcher(),
                        px, py, elapsedSec, LightTexture.FULL_BRIGHT);
            }
            case LLAMA_SPIT -> {
                float arcH = 0.35f;
                float px = Mth.lerp(u, startX, endX);
                float py = parabolicY(startY + 0.12f, endY, arcH, u);
                float dy = (endY - (startY + 0.12f)) + 4f * arcH * (1f - 2f * u);
                float pitchDeg = (float) Math.toDegrees(Math.atan2(dy, Math.max(0.15f, Math.abs(endX - startX))));
                renderDummyLlamaSpit(stagePose, buf, mc.getEntityRenderDispatcher(),
                        px, py, pitchDeg, packedLight);
            }
            case SNOWBALL -> {
                float arcH = 0.45f;
                float px = Mth.lerp(u, startX, endX);
                float py = parabolicY(startY, endY, arcH, u);
                renderSpinningItem(stagePose, buf, mc.getItemRenderer(), level,
                        snowballStack, px, py, 1.30f, elapsedSec * 420f, packedLight);
            }
            default -> {
            }
        }
    }

    /**
     * 渲染怪物自发光 / 加法混合 3D 特效（监守者声波环与蓄力核、女巫药水紫光飞溅、箭矢疾风尾迹、
     * 恼鬼弧形斩影、火球尾焰、守卫者射线、唤魔者尖牙、潜影贝光弹、风弹冲击环）。
     * 在 Iris 世界舞台 {@code AFTER_PARTICLES} 中调用可直接激发原生 Bloom。
     */
    public static void renderTranslucent(PoseStack stagePose, MultiBufferSource buf,
                                         MobAttackStyle style, float elapsedSec,
                                         float atkX, float atkH, float defX, float defH,
                                         Quaternionf camRotation) {
        if (style == null || elapsedSec < 0f || stagePose == null || buf == null) {
            return;
        }
        float startX = atkX - 0.36f;
        float startY = Math.max(0.75f, atkH * 0.62f);
        float endX = defX + 0.08f;
        float endY = Math.max(0.65f, defH * 0.56f);

        switch (style) {
            case WARDEN -> renderWardenSonicBoomVfx(stagePose, buf, style, elapsedSec,
                    startX, Math.max(1.25f, atkH * 0.60f), endX, endY, camRotation);
            case WITCH -> renderWitchPotionVfx(stagePose, buf, style, elapsedSec,
                    startX, startY + 0.15f, endX, endY, camRotation);
            case BOW, CROSSBOW, RANGED_GENERIC -> renderArrowTrailAndHit(stagePose, buf, style, elapsedSec,
                    startX, startY, endX, endY, camRotation);
            case TRIDENT -> renderTridentTrailAndHit(stagePose, buf, style, elapsedSec,
                    startX, startY, endX, endY, camRotation);
            case VEX -> renderVexSwoopVfx(stagePose, buf, style, elapsedSec,
                    atkX, defX, defH, camRotation);
            case FIREBALL, GHAST_FIREBALL -> renderFireballVfx(stagePose, buf, style, elapsedSec,
                    startX, startY, endX, endY, camRotation);
            case WITHER_SKULL -> renderWitherSkullVfx(stagePose, buf, style, elapsedSec,
                    startX, startY + 0.12f, endX, endY, camRotation);
            case ENDER_DRAGON_BREATH -> renderDragonBreathVfx(stagePose, buf, style, elapsedSec,
                    startX, startY, endX, endY, camRotation);
            case WIND_CHARGE -> renderWindChargeVfx(stagePose, buf, style, elapsedSec,
                    startX, startY, endX, endY, camRotation);
            case EVOKER -> renderEvokerFangsVfx(stagePose, buf, style, elapsedSec,
                    atkX, defX, camRotation);
            case GUARDIAN -> renderGuardianLaserVfx(stagePose, buf, style, elapsedSec,
                    startX, Math.max(0.60f, atkH * 0.52f), endX, endY, camRotation);
            case SHULKER -> renderShulkerBulletVfx(stagePose, buf, style, elapsedSec,
                    startX, Math.max(0.55f, atkH * 0.55f), endX, endY, camRotation);
            case LLAMA_SPIT -> renderSpitOrSnowVfx(stagePose, buf, style, elapsedSec,
                    startX, startY + 0.12f, endX, endY, camRotation, true);
            case SNOWBALL -> renderSpitOrSnowVfx(stagePose, buf, style, elapsedSec,
                    startX, startY, endX, endY, camRotation, false);
            default -> {
            }
        }
    }

    /**
     * 非光影 GUI 回退路径的统一绘制入口：构造与 Iris 世界舞台 1:1 等价的局部 3D 右手坐标系，
     * 关闭世界雾效并依次绘制不透明投射物与自发光 3D 特效。
     */
    public static void renderInGui(GuiGraphics g, MobAttackStyle style, float elapsedSec,
                                   float atkScreenX, float defScreenX, float feetScreenY,
                                   float pxPerBlock, float atkBbH, float defBbH) {
        if (g == null || style == null || elapsedSec < 0f || pxPerBlock <= 1f) {
            return;
        }
        g.flush();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        MultiBufferSource.BufferSource buf = mc.renderBuffers().bufferSource();
        PoseStack pose = g.pose();
        float prevFogStart = RenderSystem.getShaderFogStart();
        float prevFogEnd = RenderSystem.getShaderFogEnd();

        // 把屏幕像素换算回局部 3D 格坐标（与 Iris 约定一致：攻方在 +X，守方在 -X，方向为 -X）
        float spanBlocks = Math.max(0.5f, (defScreenX - atkScreenX) / pxPerBlock);
        float localAtkX = 0.0f;
        float localDefX = -spanBlocks;
        float atkH = Math.min(2.6f, Math.max(0.6f, atkBbH));
        float defH = Math.min(2.6f, Math.max(0.6f, defBbH));

        pose.pushPose();
        try {
            RenderSystem.setShaderFogStart(Float.MAX_VALUE);
            RenderSystem.setShaderFogEnd(Float.MAX_VALUE);
            Lighting.setupForEntityInInventory();
            RenderSystem.enableDepthTest();
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);

            // Rz(180°) + 正缩放：局部 (-X, +Y, +Z) 精确映射到 GUI (+X 右, -Y 上, +Z 朝观众)
            pose.translate(atkScreenX, feetScreenY, GUI_PROJ_Z);
            pose.mulPose(new Quaternionf().rotateZ((float) Math.PI));
            pose.scale(pxPerBlock, pxPerBlock, pxPerBlock);

            renderOpaque(pose, buf, style, elapsedSec, localAtkX, atkH, localDefX, defH, LightTexture.FULL_BRIGHT);
            buf.endBatch();
            renderTranslucent(pose, buf, style, elapsedSec, localAtkX, atkH, localDefX, defH, GUI_CAM_ROT);
            buf.endBatch();
        } finally {
            RenderSystem.setShaderFogStart(prevFogStart);
            RenderSystem.setShaderFogEnd(prevFogEnd);
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
            RenderSystem.disableDepthTest();
            Lighting.setupFor3DItems();
            pose.popPose();
        }
    }

    // ------------------------------------------------------------------ 实体/物品投射物

    private static void renderDummyArrow(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                         EntityRenderDispatcher dispatcher,
                                         float wx, float wy, float pitchDeg, int packedLight) {
        if (dummyArrow == null) {
            return;
        }
        dummyArrow.setYRot(-90f);
        dummyArrow.yRotO = -90f;
        dummyArrow.setXRot(pitchDeg);
        dummyArrow.xRotO = pitchDeg;
        dummyArrow.shakeTime = 0;

        stagePose.pushPose();
        try {
            stagePose.translate(wx, wy, 0.0f);
            stagePose.scale(1.25f, 1.25f, 1.25f);
            dispatcher.setRenderShadow(false);
            dispatcher.render(dummyArrow, 0.0, 0.0, 0.0, 0.0f, 1.0f, stagePose, buf, packedLight);
        } catch (Exception ignored) {
        } finally {
            dispatcher.setRenderShadow(true);
            stagePose.popPose();
        }
    }

    private static void renderDummyTrident(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                           EntityRenderDispatcher dispatcher,
                                           float wx, float wy, float pitchDeg, int packedLight) {
        if (dummyTrident == null) {
            return;
        }
        dummyTrident.setYRot(-90f);
        dummyTrident.yRotO = -90f;
        dummyTrident.setXRot(pitchDeg);
        dummyTrident.xRotO = pitchDeg;

        stagePose.pushPose();
        try {
            stagePose.translate(wx, wy, 0.0f);
            dispatcher.setRenderShadow(false);
            dispatcher.render(dummyTrident, 0.0, 0.0, 0.0, 0.0f, 1.0f, stagePose, buf, packedLight);
        } catch (Exception ignored) {
        } finally {
            dispatcher.setRenderShadow(true);
            stagePose.popPose();
        }
    }

    /** 沿攻方脚下至守方脚下依次钻出 4 枚原版 3D 唤魔者尖牙（EvokerFangsRenderer），第 4 枚精确在守方脚下咬合。 */
    private static void renderDummyEvokerFangsRow(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                                  EntityRenderDispatcher dispatcher,
                                                  float releaseSec, float elapsedSec,
                                                  float atkX, float defX, int packedLight) {
        if (dummyEvokerFangs == null) {
            return;
        }
        ensureFangsReflect();
        if (fangsStartedField == null || fangsLifeField == null) {
            return;
        }
        int fangs = 4;
        float fangDur = 0.50f;
        float stagger = 0.07f;
        for (int i = 0; i < fangs; i++) {
            float startT = releaseSec + i * stagger;
            float age = elapsedSec - startT;
            if (age <= 0.005f || age >= fangDur) {
                continue;
            }
            float progress = Mth.clamp(age / fangDur, 0.01f, 0.99f);
            float remainF = (1.0f - progress) * 20.0f;
            int remainInt = Math.max(1, (int) Math.ceil(remainF));
            float partial = Mth.clamp(remainInt - remainF, 0f, 0.999f);
            try {
                fangsStartedField.setBoolean(dummyEvokerFangs, true);
                fangsLifeField.setInt(dummyEvokerFangs, remainInt + 2);
            } catch (Throwable ignored) {
                return;
            }
            float frac = (i + 1) / (float) fangs;
            float fx = Mth.lerp(frac, atkX - 0.35f, defX);
            dummyEvokerFangs.setYRot(90f);
            dummyEvokerFangs.yRotO = 90f;
            stagePose.pushPose();
            try {
                stagePose.translate(fx, 0.0f, 0.0f);
                stagePose.scale(1.15f, 1.15f, 1.15f);
                dispatcher.setRenderShadow(false);
                dispatcher.render(dummyEvokerFangs, 0.0, 0.0, 0.0, 0.0f, partial, stagePose, buf, packedLight);
            } catch (Exception ignored) {
            } finally {
                dispatcher.setRenderShadow(true);
                stagePose.popPose();
            }
        }
    }

    /** 原版 3D 潜影贝追踪弹（ShulkerBulletRenderer：双层自转白盒）。 */
    private static void renderDummyShulkerBullet(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                                 EntityRenderDispatcher dispatcher,
                                                 float wx, float wy, float elapsedSec, int packedLight) {
        if (dummyShulkerBullet == null) {
            return;
        }
        float animTicks = elapsedSec * 20.0f;
        int whole = (int) animTicks;
        float partial = animTicks - whole;
        dummyShulkerBullet.tickCount = whole;
        dummyShulkerBullet.setYRot(-90f);
        dummyShulkerBullet.yRotO = -90f;
        dummyShulkerBullet.setXRot(0f);
        dummyShulkerBullet.xRotO = 0f;

        stagePose.pushPose();
        try {
            stagePose.translate(wx, wy, 0.0f);
            stagePose.scale(1.35f, 1.35f, 1.35f);
            dispatcher.setRenderShadow(false);
            dispatcher.render(dummyShulkerBullet, 0.0, 0.0, 0.0, 0.0f, partial, stagePose, buf, packedLight);
        } catch (Exception ignored) {
        } finally {
            dispatcher.setRenderShadow(true);
            stagePose.popPose();
        }
    }

    /** 原版 3D 羊驼吐沫（LlamaSpitRenderer）。 */
    private static void renderDummyLlamaSpit(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                             EntityRenderDispatcher dispatcher,
                                             float wx, float wy, float pitchDeg, int packedLight) {
        if (dummyLlamaSpit == null) {
            return;
        }
        dummyLlamaSpit.setYRot(-90f);
        dummyLlamaSpit.yRotO = -90f;
        dummyLlamaSpit.setXRot(pitchDeg);
        dummyLlamaSpit.xRotO = pitchDeg;

        stagePose.pushPose();
        try {
            stagePose.translate(wx, wy, 0.0f);
            stagePose.scale(1.40f, 1.40f, 1.40f);
            dispatcher.setRenderShadow(false);
            dispatcher.render(dummyLlamaSpit, 0.0, 0.0, 0.0, 0.0f, 1.0f, stagePose, buf, packedLight);
        } catch (Exception ignored) {
        } finally {
            dispatcher.setRenderShadow(true);
            stagePose.popPose();
        }
    }

    /** 原版 3D 凋灵之首（WitherSkullRenderer）。 */
    private static void renderDummyWitherSkull(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                               EntityRenderDispatcher dispatcher,
                                               float wx, float wy, int packedLight) {
        if (dummyWitherSkull == null) {
            return;
        }
        // -78° 朝向守方并略微偏向镜头，使观众看清凋灵骷髅头的眼眶与下颚
        dummyWitherSkull.setYRot(-78f);
        dummyWitherSkull.yRotO = -78f;
        dummyWitherSkull.setXRot(0f);
        dummyWitherSkull.xRotO = 0f;
        dummyWitherSkull.setDangerous(false);

        stagePose.pushPose();
        try {
            stagePose.translate(wx, wy, 0.0f);
            stagePose.scale(1.45f, 1.45f, 1.45f);
            dispatcher.setRenderShadow(false);
            dispatcher.render(dummyWitherSkull, 0.0, 0.0, 0.0, 0.0f, 1.0f, stagePose, buf, packedLight);
        } catch (Exception ignored) {
        } finally {
            dispatcher.setRenderShadow(true);
            stagePose.popPose();
        }
    }

    /** 原版 3D 旋风弹（WindChargeRenderer：双层逆向旋转气旋 + 流动风纹贴图）。 */
    private static boolean renderDummyWindCharge(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                                 EntityRenderDispatcher dispatcher,
                                                 float wx, float wy, float elapsedSec, int packedLight) {
        if (dummyWindCharge == null) {
            return false;
        }
        float animTicks = Math.max(2.0f, elapsedSec * 20.0f);
        int whole = (int) animTicks;
        float partial = animTicks - whole;
        // tickCount >= 2 绕开 WindChargeRenderer 的近相机距离剔除
        dummyWindCharge.tickCount = whole;
        stagePose.pushPose();
        try {
            stagePose.translate(wx, wy, 0.0f);
            stagePose.scale(1.45f, 1.45f, 1.45f);
            dispatcher.setRenderShadow(false);
            dispatcher.render(dummyWindCharge, 0.0, 0.0, 0.0, 0.0f, partial, stagePose, buf, packedLight);
            return true;
        } catch (Exception ignored) {
            return false;
        } finally {
            dispatcher.setRenderShadow(true);
            stagePose.popPose();
        }
    }

    private static void renderSpinningItem(PoseStack stagePose, MultiBufferSource.BufferSource buf,
                                           ItemRenderer itemRenderer, ClientLevel level,
                                           @Nullable ItemStack stack, float wx, float wy,
                                           float scale, float spinDeg, int packedLight) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        stagePose.pushPose();
        try {
            stagePose.translate(wx, wy, 0.0f);
            stagePose.mulPose(Axis.ZP.rotationDegrees(spinDeg));
            stagePose.scale(scale, scale, scale);
            itemRenderer.renderStatic(stack, ItemDisplayContext.GROUND,
                    packedLight, OverlayTexture.NO_OVERLAY, stagePose, buf, level, 0);
        } catch (Exception ignored) {
        } finally {
            stagePose.popPose();
        }
    }

    // ------------------------------------------------------------------ 3D 发光与冲击特效

    private static void renderWardenSonicBoomVfx(PoseStack stagePose, MultiBufferSource buf,
                                                 MobAttackStyle style, float elapsedSec,
                                                 float startX, float startY, float endX, float endY,
                                                 Quaternionf camRotation) {
        float boom = style.releaseSeconds();
        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRotation);
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRotation);
        Vector3f camFwd = new Vector3f(0f, 0f, -1f).rotate(camRotation);
        PoseStack.Pose pose = stagePose.last();

        // 1) 胸口蓄力青蓝核（0.12s .. 1.65s）
        if (elapsedSec >= 0.12f && elapsedSec < boom) {
            float k = Mth.clamp((elapsedSec - 0.12f) / (boom - 0.12f), 0f, 1f);
            float pulse = 0.85f + 0.15f * (float) Math.sin(elapsedSec * 28f);
            VertexConsumer starVc = buf.getBuffer(RenderType.entityTranslucentEmissive(T_STAR));
            float coreR = (0.14f + 0.24f * k) * pulse;
            emitBillboard(starVc, pose, startX, startY, 0f, camRight, camUp, camFwd,
                    coreR, elapsedSec * 90f, 45, 235, 250, Math.round(215 * k));
            emitBillboard(starVc, pose, startX, startY, 0f, camRight, camUp, camFwd,
                    coreR * 0.55f, -elapsedSec * 140f, 210, 255, 255, Math.round(240 * k));
            // 收缩蓄力环（顺序申请 lightning，避免与上面 starVc 交叉占用 sharedBuffer）
            VertexConsumer addVc = buf.getBuffer(RenderType.lightning());
            float ringR = 0.55f * (1f - 0.65f * k) + 0.08f * pulse;
            emitAxisRing(addVc, pose, startX, startY, 0f, ringR, ringR * 0.78f,
                    30, 215, 240, Math.round(150 * k));
            return;
        }

        // 2) 声波吼爆发：9 道垂直于发射方向的青蓝声波环 + 中心冲击束 + 命中爆发（1.65s .. 2.30s）
        if (elapsedSec < boom || elapsedSec > boom + 0.65f) {
            return;
        }
        float dt = elapsedSec - boom;
        VertexConsumer addVc = buf.getBuffer(RenderType.lightning());

        int ringCount = 9;
        for (int i = 0; i < ringCount; i++) {
            float frac = i / (float) (ringCount - 1);
            float spawnDelay = frac * 0.14f;
            float age = dt - spawnDelay;
            if (age < 0f || age > 0.42f) {
                continue;
            }
            float rk = age / 0.42f;
            float fade = (1f - rk) * (1f - rk * 0.4f);
            float rx = Mth.lerp(frac, startX, endX);
            float ry = Mth.lerp(frac, startY, endY);
            float outerR = 0.22f + 0.68f * (float) Math.sqrt(rk);
            float innerR = outerR * 0.66f;
            // 外圈深青辉光 + 内圈炽白高能环（横截面垂直于 X 轴，视角下呈立体椭圆声波圈）
            emitAxisRing(addVc, pose, rx, ry, 0f, outerR, innerR,
                    18, 220, 245, Math.round(225 * fade));
            emitAxisRing(addVc, pose, rx, ry, 0f, outerR * 0.84f, outerR * 0.62f,
                    215, 255, 255, Math.round(210 * fade));
        }

        // 中心高速声波贯穿束（0.00 .. 0.34s）
        if (dt < 0.34f) {
            float bk = dt / 0.34f;
            float headU = Mth.clamp(dt / 0.13f, 0f, 1f);
            float beamEndX = Mth.lerp(headU, startX, endX);
            float beamEndY = Mth.lerp(headU, startY, endY);
            float fade = 1f - bk * bk;
            emitBeamRibbon(addVc, pose, startX, startY, beamEndX, beamEndY, 0.20f * fade,
                    30, 230, 250, Math.round(180 * fade));
            emitBeamRibbon(addVc, pose, startX, startY, beamEndX, beamEndY, 0.08f * fade,
                    235, 255, 255, Math.round(235 * fade));
        }

        // 守方命中爆环（dt >= 0.12s）：先写完 addVc 冲击环，再申请 starVc 写光斑
        if (dt >= 0.12f && dt < 0.56f) {
            float hk = (dt - 0.12f) / 0.44f;
            float fade = (1f - hk) * (1f - hk);
            emitBillboardRing(addVc, pose, endX, endY, 0f, camRight, camUp,
                    0.28f + 0.95f * hk, 0.14f + 0.72f * hk, 160, 255, 255, Math.round(210 * fade));
            VertexConsumer starVc = buf.getBuffer(RenderType.entityTranslucentEmissive(T_STAR));
            emitBillboard(starVc, pose, endX, endY, 0f, camRight, camUp, camFwd,
                    0.45f + 0.65f * hk, dt * 160f, 80, 245, 255, Math.round(235 * fade));
        }
    }

    private static void renderWitchPotionVfx(PoseStack stagePose, MultiBufferSource buf,
                                             MobAttackStyle style, float elapsedSec,
                                             float startX, float startY, float endX, float endY,
                                             Quaternionf camRotation) {
        float rel = style.releaseSeconds();
        float hit = style.hitSeconds();
        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRotation);
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRotation);
        Vector3f camFwd = new Vector3f(0f, 0f, -1f).rotate(camRotation);
        PoseStack.Pose pose = stagePose.last();

        // 飞行阶段：淡紫色魔药弧线尾光
        if (elapsedSec >= rel && elapsedSec <= hit) {
            float u = Mth.clamp((elapsedSec - rel) / Math.max(0.05f, hit - rel), 0f, 1f);
            float arcH = 1.28f;
            VertexConsumer addVc = buf.getBuffer(RenderType.lightning());
            for (int i = 0; i < 6; i++) {
                float su = Math.max(0f, u - i * 0.045f);
                float px = Mth.lerp(su, startX, endX);
                float py = parabolicY(startY, endY, arcH, su);
                float alpha = (1f - i / 6f) * 0.75f;
                emitBillboardQuad(addVc, pose, px, py, 0f, camRight, camUp,
                        0.085f * (1f - i * 0.10f), 215, 55, 245, Math.round(180 * alpha));
            }
        }

        // 命中爆裂飞溅：紫红色药水水花四散 + 扩张波环 + 中心紫雾闪光
        if (elapsedSec >= hit && elapsedSec < hit + 0.42f) {
            float k = (elapsedSec - hit) / 0.42f;
            float fade = (1f - k) * (1f - k * 0.5f);
            VertexConsumer starVc = buf.getBuffer(RenderType.entityTranslucentEmissive(T_STAR));
            emitBillboard(starVc, pose, endX, endY, 0f, camRight, camUp, camFwd,
                    0.32f + 0.52f * k, k * 140f, 225, 65, 250, Math.round(220 * fade));
            VertexConsumer addVc = buf.getBuffer(RenderType.lightning());
            emitBillboardRing(addVc, pose, endX, endY, 0f, camRight, camUp,
                    0.18f + 0.82f * k, 0.08f + 0.60f * k, 235, 90, 255, Math.round(200 * fade));

            // 18 颗 3D 抛物线飞溅药水液滴
            for (int i = 0; i < 18; i++) {
                float ang = (float) (i * (Math.PI * 2.0 / 18.0) + (i % 3) * 0.17);
                float spd = 1.15f + (i % 4) * 0.38f;
                float vx = (float) Math.cos(ang) * spd;
                float vy = (float) Math.sin(ang) * spd + 0.65f;
                float vz = ((i % 5) - 2) * 0.28f;
                float dt = elapsedSec - hit;
                float dx = endX + vx * dt;
                float dy = Math.max(0.04f, endY + vy * dt - 2.6f * dt * dt);
                float dz = vz * dt;
                float sz = (0.065f + (i % 3) * 0.018f) * (1f - 0.55f * k);
                int r = (i % 2 == 0) ? 235 : 185;
                int gCol = (i % 2 == 0) ? 50 : 25;
                int b = (i % 2 == 0) ? 245 : 225;
                emitBillboardQuad(addVc, pose, dx, dy, dz, camRight, camUp, sz,
                        r, gCol, b, Math.round(225 * fade));
            }
        }
    }

    private static void renderArrowTrailAndHit(PoseStack stagePose, MultiBufferSource buf,
                                               MobAttackStyle style, float elapsedSec,
                                               float startX, float startY, float endX, float endY,
                                               Quaternionf camRotation) {
        float rel = style.releaseSeconds();
        float hit = style.hitSeconds();
        float arcH = style == MobAttackStyle.CROSSBOW ? 0.08f : 0.30f;
        PoseStack.Pose pose = stagePose.last();
        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRotation);
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRotation);
        Vector3f camFwd = new Vector3f(0f, 0f, -1f).rotate(camRotation);

        if (elapsedSec >= rel && elapsedSec <= hit + 0.06f) {
            float u = Mth.clamp((elapsedSec - rel) / Math.max(0.04f, hit - rel), 0f, 1f);
            float tailU = Math.max(0f, u - (style == MobAttackStyle.CROSSBOW ? 0.42f : 0.28f));
            float hx = Mth.lerp(u, startX, endX);
            float hy = parabolicY(startY, endY, arcH, u);
            float tx = Mth.lerp(tailU, startX, endX);
            float ty = parabolicY(startY, endY, arcH, tailU);
            VertexConsumer addVc = buf.getBuffer(RenderType.lightning());
            boolean bolt = style == MobAttackStyle.CROSSBOW;
            emitBeamRibbon(addVc, pose, tx, ty, hx, hy, bolt ? 0.055f : 0.040f,
                    255, bolt ? 242 : 250, bolt ? 195 : 235, bolt ? 195 : 155);
        }
        if (elapsedSec >= hit && elapsedSec < hit + 0.22f) {
            float k = (elapsedSec - hit) / 0.22f;
            float fade = 1f - k;
            VertexConsumer starVc = buf.getBuffer(RenderType.entityTranslucentEmissive(T_STAR));
            emitBillboard(starVc, pose, endX, endY, 0f, camRight, camUp, camFwd,
                    0.22f + 0.26f * k, k * 90f, 255, 248, 220, Math.round(215 * fade));
        }
    }

    private static void renderTridentTrailAndHit(PoseStack stagePose, MultiBufferSource buf,
                                                 MobAttackStyle style, float elapsedSec,
                                                 float startX, float startY, float endX, float endY,
                                                 Quaternionf camRotation) {
        float rel = style.releaseSeconds();
        float hit = style.hitSeconds();
        float arcH = 0.24f;
        PoseStack.Pose pose = stagePose.last();
        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRotation);
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRotation);
        Vector3f camFwd = new Vector3f(0f, 0f, -1f).rotate(camRotation);

        if (elapsedSec >= rel && elapsedSec <= hit + 0.06f) {
            float u = Mth.clamp((elapsedSec - rel) / Math.max(0.04f, hit - rel), 0f, 1f);
            float tailU = Math.max(0f, u - 0.38f);
            float hx = Mth.lerp(u, startX, endX);
            float hy = parabolicY(startY, endY, arcH, u);
            float tx = Mth.lerp(tailU, startX, endX);
            float ty = parabolicY(startY, endY, arcH, tailU);
            VertexConsumer addVc = buf.getBuffer(RenderType.lightning());
            emitBeamRibbon(addVc, pose, tx, ty, hx, hy, 0.08f, 90, 235, 255, 195);
        }
        if (elapsedSec >= hit && elapsedSec < hit + 0.26f) {
            float k = (elapsedSec - hit) / 0.26f;
            float fade = 1f - k;
            VertexConsumer starVc = buf.getBuffer(RenderType.entityTranslucentEmissive(T_STAR));
            emitBillboard(starVc, pose, endX, endY, 0f, camRight, camUp, camFwd,
                    0.28f + 0.36f * k, k * 120f, 110, 245, 255, Math.round(220 * fade));
        }
    }

    private static void renderVexSwoopVfx(PoseStack stagePose, MultiBufferSource buf,
                                          MobAttackStyle style, float elapsedSec,
                                          float atkX, float defX, float defH,
                                          Quaternionf camRotation) {
        if (elapsedSec < 0.16f || elapsedSec > style.totalSeconds()) {
            return;
        }
        PoseStack.Pose pose = stagePose.last();
        VertexConsumer addVc = buf.getBuffer(RenderType.lightning());
        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRotation);
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRotation);
        Vector3f camFwd = new Vector3f(0f, 0f, -1f).rotate(camRotation);

        // 沿恼鬼真实弧形轨迹绘出一条猩红+白芯冲锋残影流光
        int segs = 12;
        float win = 0.26f;
        float prevX = 0f;
        float prevY = 0f;
        for (int i = 0; i <= segs; i++) {
            float f = i / (float) segs;
            float st = Math.max(0.10f, elapsedSec - win * (1f - f));
            ArenaMobAttackAnimator.SwoopSample sw = ArenaMobAttackAnimator.sampleVexSwoop(st);
            float sx = Mth.lerp(sw.xProgress(), atkX, defX);
            float sy = sw.liftBlocks() + 0.45f;
            if (i > 0) {
                float w = 0.12f * f;
                int alpha = Math.round(180 * f * (1f - Math.max(0f, (elapsedSec - 0.82f) / 0.24f)));
                if (alpha > 4) {
                    emitBeamRibbon(addVc, pose, prevX, prevY, sx, sy, w, 255, 75, 85, alpha);
                    emitBeamRibbon(addVc, pose, prevX, prevY, sx, sy, w * 0.42f, 255, 235, 235, alpha);
                }
            }
            prevX = sx;
            prevY = sy;
        }

        // 接触守方瞬间（hitSec = 0.56s）绽放斩击红白光斑
        float hit = style.hitSeconds();
        if (elapsedSec >= hit && elapsedSec < hit + 0.28f) {
            float k = (elapsedSec - hit) / 0.28f;
            float fade = 1f - k;
            float ey = Math.max(0.75f, defH * 0.52f);
            emitBillboardRing(addVc, pose, defX, ey, 0f, camRight, camUp,
                    0.20f + 0.65f * k, 0.10f + 0.48f * k, 255, 195, 195, Math.round(190 * fade));
            VertexConsumer starVc = buf.getBuffer(RenderType.entityTranslucentEmissive(T_STAR));
            emitBillboard(starVc, pose, defX, ey, 0f, camRight, camUp, camFwd,
                    0.34f + 0.40f * k, k * 140f, 255, 110, 110, Math.round(230 * fade));
        }
    }

    private static void renderFireballVfx(PoseStack stagePose, MultiBufferSource buf,
                                          MobAttackStyle style, float elapsedSec,
                                          float startX, float startY, float endX, float endY,
                                          Quaternionf camRotation) {
        float rel = style.releaseSeconds();
        float hit = style.hitSeconds();
        boolean large = style == MobAttackStyle.GHAST_FIREBALL;
        PoseStack.Pose pose = stagePose.last();
        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRotation);
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRotation);
        Vector3f camFwd = new Vector3f(0f, 0f, -1f).rotate(camRotation);

        if (elapsedSec >= rel && elapsedSec <= hit) {
            float u = Mth.clamp((elapsedSec - rel) / Math.max(0.05f, hit - rel), 0f, 1f);
            float px = Mth.lerp(u, startX, endX);
            float py = Mth.lerp(u, startY, endY);
            VertexConsumer starVc = buf.getBuffer(RenderType.entityTranslucentEmissive(T_STAR));
            float r = large ? 0.52f : 0.30f;
            emitBillboard(starVc, pose, px, py, 0f, camRight, camUp, camFwd,
                    r, elapsedSec * 220f, 255, 155, 40, 210);
            VertexConsumer addVc = buf.getBuffer(RenderType.lightning());
            float tailU = Math.max(0f, u - 0.34f);
            emitBeamRibbon(addVc, pose, Mth.lerp(tailU, startX, endX), Mth.lerp(tailU, startY, endY),
                    px, py, large ? 0.22f : 0.12f, 255, 125, 25, 175);
        }
        if (elapsedSec >= hit && elapsedSec < hit + 0.34f) {
            float k = (elapsedSec - hit) / 0.34f;
            float fade = (1f - k) * (1f - k * 0.4f);
            float mult = large ? 1.45f : 1.0f;
            VertexConsumer starVc = buf.getBuffer(RenderType.entityTranslucentEmissive(T_STAR));
            emitBillboard(starVc, pose, endX, endY, 0f, camRight, camUp, camFwd,
                    (0.38f + 0.55f * k) * mult, k * 160f, 255, 170, 45, Math.round(235 * fade));
            VertexConsumer addVc = buf.getBuffer(RenderType.lightning());
            emitBillboardRing(addVc, pose, endX, endY, 0f, camRight, camUp,
                    (0.22f + 0.78f * k) * mult, (0.10f + 0.58f * k) * mult, 255, 210, 90, Math.round(210 * fade));
        }
    }

    private static void renderWitherSkullVfx(PoseStack stagePose, MultiBufferSource buf,
                                             MobAttackStyle style, float elapsedSec,
                                             float startX, float startY, float endX, float endY,
                                             Quaternionf camRotation) {
        float rel = style.releaseSeconds();
        float hit = style.hitSeconds();
        PoseStack.Pose pose = stagePose.last();
        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRotation);
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRotation);
        Vector3f camFwd = new Vector3f(0f, 0f, -1f).rotate(camRotation);

        if (elapsedSec >= rel && elapsedSec <= hit) {
            float u = Mth.clamp((elapsedSec - rel) / Math.max(0.05f, hit - rel), 0f, 1f);
            float px = Mth.lerp(u, startX, endX);
            float py = Mth.lerp(u, startY, endY);
            VertexConsumer addVc = buf.getBuffer(RenderType.lightning());
            float tailU = Math.max(0f, u - 0.36f);
            emitBeamRibbon(addVc, pose, Mth.lerp(tailU, startX, endX), Mth.lerp(tailU, startY, endY),
                    px, py, 0.14f, 130, 95, 195, 165);
            for (int i = 1; i <= 5; i++) {
                float su = Math.max(0f, u - i * 0.055f);
                float sx = Mth.lerp(su, startX, endX);
                float sy = Mth.lerp(su, startY, endY) + (float) Math.sin(elapsedSec * 18f + i) * 0.05f;
                emitBillboardQuad(addVc, pose, sx, sy, 0f, camRight, camUp,
                        0.095f * (1f - i * 0.14f), 95, 75, 135, Math.round(170 * (1f - i / 6f)));
            }
        }
        if (elapsedSec >= hit && elapsedSec < hit + 0.34f) {
            float k = (elapsedSec - hit) / 0.34f;
            float fade = (1f - k) * (1f - k * 0.4f);
            VertexConsumer starVc = buf.getBuffer(RenderType.entityTranslucentEmissive(T_STAR));
            emitBillboard(starVc, pose, endX, endY, 0f, camRight, camUp, camFwd,
                    0.34f + 0.50f * k, k * 140f, 155, 115, 220, Math.round(215 * fade));
            VertexConsumer addVc = buf.getBuffer(RenderType.lightning());
            emitBillboardRing(addVc, pose, endX, endY, 0f, camRight, camUp,
                    0.20f + 0.78f * k, 0.09f + 0.56f * k, 135, 95, 210, Math.round(205 * fade));
        }
    }

    private static void renderDragonBreathVfx(PoseStack stagePose, MultiBufferSource buf,
                                              MobAttackStyle style, float elapsedSec,
                                              float startX, float startY, float endX, float endY,
                                              Quaternionf camRotation) {
        float rel = style.releaseSeconds();
        float hit = style.hitSeconds();
        PoseStack.Pose pose = stagePose.last();
        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRotation);
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRotation);
        Vector3f camFwd = new Vector3f(0f, 0f, -1f).rotate(camRotation);

        // 飞行段：使用原版 DragonFireballRenderer 同源贴图（dragon_fireball.png）面向相机绘制 + 紫色龙息尾流
        if (elapsedSec >= rel && elapsedSec <= hit) {
            float u = Mth.clamp((elapsedSec - rel) / Math.max(0.05f, hit - rel), 0f, 1f);
            float px = Mth.lerp(u, startX, endX);
            float py = Mth.lerp(u, startY, endY);
            VertexConsumer ballVc = buf.getBuffer(RenderType.entityCutoutNoCull(T_DRAGON_FIREBALL));
            emitBillboard(ballVc, pose, px, py, 0f, camRight, camUp, camFwd,
                    0.52f, 0f, 255, 255, 255, 255);
            VertexConsumer addVc = buf.getBuffer(RenderType.lightning());
            float tailU = Math.max(0f, u - 0.36f);
            emitBeamRibbon(addVc, pose, Mth.lerp(tailU, startX, endX), Mth.lerp(tailU, startY, endY),
                    px, py, 0.22f, 215, 65, 250, 175);
            for (int i = 1; i <= 6; i++) {
                float su = Math.max(0f, u - i * 0.05f);
                float sx = Mth.lerp(su, startX, endX);
                float sy = Mth.lerp(su, startY, endY) + (float) Math.sin(elapsedSec * 16f + i * 1.1f) * 0.08f;
                emitBillboardQuad(addVc, pose, sx, sy, 0f, camRight, camUp,
                        0.12f * (1f - i * 0.12f), 225, 70, 255, Math.round(180 * (1f - i / 7f)));
            }
        }
        // 命中爆裂：紫红龙息雾环扩散
        if (elapsedSec >= hit && elapsedSec < hit + 0.44f) {
            float k = (elapsedSec - hit) / 0.44f;
            float fade = (1f - k) * (1f - k * 0.4f);
            VertexConsumer starVc = buf.getBuffer(RenderType.entityTranslucentEmissive(T_STAR));
            emitBillboard(starVc, pose, endX, endY, 0f, camRight, camUp, camFwd,
                    0.48f + 0.72f * k, k * 150f, 225, 75, 255, Math.round(230 * fade));
            VertexConsumer addVc = buf.getBuffer(RenderType.lightning());
            emitBillboardRing(addVc, pose, endX, endY, 0f, camRight, camUp,
                    0.26f + 1.05f * k, 0.12f + 0.78f * k, 235, 95, 255, Math.round(215 * fade));
        }
    }

    private static void renderWindChargeVfx(PoseStack stagePose, MultiBufferSource buf,
                                            MobAttackStyle style, float elapsedSec,
                                            float startX, float startY, float endX, float endY,
                                            Quaternionf camRotation) {
        float rel = style.releaseSeconds();
        float hit = style.hitSeconds();
        PoseStack.Pose pose = stagePose.last();
        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRotation);
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRotation);

        if (elapsedSec >= rel && elapsedSec <= hit) {
            float u = Mth.clamp((elapsedSec - rel) / Math.max(0.05f, hit - rel), 0f, 1f);
            float px = Mth.lerp(u, startX, endX);
            float py = Mth.lerp(u, startY, endY);
            VertexConsumer addVc = buf.getBuffer(RenderType.lightning());
            emitAxisRing(addVc, pose, px, py, 0f, 0.30f, 0.21f, 210, 245, 255, 185);
            float tailU = Math.max(0f, u - 0.32f);
            emitBeamRibbon(addVc, pose, Mth.lerp(tailU, startX, endX), Mth.lerp(tailU, startY, endY),
                    px, py, 0.11f, 200, 240, 255, 155);
        }
        if (elapsedSec >= hit && elapsedSec < hit + 0.32f) {
            float k = (elapsedSec - hit) / 0.32f;
            float fade = 1f - k;
            VertexConsumer addVc = buf.getBuffer(RenderType.lightning());
            emitBillboardRing(addVc, pose, endX, endY, 0f, camRight, camUp,
                    0.22f + 0.90f * k, 0.12f + 0.68f * k, 220, 248, 255, Math.round(220 * fade));
        }
    }

    private static void renderEvokerFangsVfx(PoseStack stagePose, MultiBufferSource buf,
                                             MobAttackStyle style, float elapsedSec,
                                             float atkX, float defX, Quaternionf camRotation) {
        float rel = style.releaseSeconds();
        if (elapsedSec < rel || elapsedSec > style.totalSeconds()) {
            return;
        }
        PoseStack.Pose pose = stagePose.last();
        VertexConsumer addVc = buf.getBuffer(RenderType.lightning());
        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRotation);
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRotation);

        // 配合 renderOpaque 中的 4 枚原版 3D EvokerFangs，在地面脚下补一层柔和的召唤符阵微光
        int fangs = 4;
        float fangDur = 0.50f;
        float stagger = 0.07f;
        for (int i = 0; i < fangs; i++) {
            float frac = (i + 1) / (float) fangs;
            float fx = Mth.lerp(frac, atkX - 0.35f, defX);
            float startT = rel + i * stagger;
            float age = elapsedSec - startT;
            if (age < 0f || age > fangDur) {
                continue;
            }
            float k = age / fangDur;
            float rise = (float) Math.sin(k * Math.PI);
            int alpha = Math.round(170 * Math.min(1f, (1f - k) * 2.2f));
            emitBillboardQuad(addVc, pose, fx, 0.10f, 0f, camRight, camUp, 0.24f * rise, 235, 205, 130, alpha);
        }
    }

    private static void renderGuardianLaserVfx(PoseStack stagePose, MultiBufferSource buf,
                                               MobAttackStyle style, float elapsedSec,
                                               float startX, float startY, float endX, float endY,
                                               Quaternionf camRotation) {
        float rel = style.releaseSeconds();
        float hit = style.hitSeconds();
        if (elapsedSec < rel || elapsedSec > hit + 0.18f) {
            return;
        }
        float k = Mth.clamp((elapsedSec - rel) / Math.max(0.05f, hit - rel), 0f, 1f);
        float fade = elapsedSec > hit ? Math.max(0f, 1f - (elapsedSec - hit) / 0.18f) : 1f;
        float[] col = guardianBeamColor(k);
        int r = Math.round(col[0] * 255f);
        int g = Math.round(col[1] * 255f);
        int b = Math.round(col[2] * 255f);
        float w = (0.04f + 0.08f * k) * (0.85f + 0.15f * (float) Math.sin(elapsedSec * 45f));

        PoseStack.Pose pose = stagePose.last();
        VertexConsumer addVc = buf.getBuffer(RenderType.lightning());
        emitBeamRibbon(addVc, pose, startX, startY, endX, endY, w, r, g, b, Math.round(215 * fade));
        emitBeamRibbon(addVc, pose, startX, startY, endX, endY, w * 0.42f, 255, 255, 255, Math.round(230 * fade));

        if (elapsedSec >= hit - 0.08f) {
            Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRotation);
            Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRotation);
            Vector3f camFwd = new Vector3f(0f, 0f, -1f).rotate(camRotation);
            VertexConsumer starVc = buf.getBuffer(RenderType.entityTranslucentEmissive(T_STAR));
            emitBillboard(starVc, pose, endX, endY, 0f, camRight, camUp, camFwd,
                    0.35f * fade, elapsedSec * 200f, r, g, b, Math.round(220 * fade));
        }
    }

    private static void renderShulkerBulletVfx(PoseStack stagePose, MultiBufferSource buf,
                                               MobAttackStyle style, float elapsedSec,
                                               float startX, float startY, float endX, float endY,
                                               Quaternionf camRotation) {
        float rel = style.releaseSeconds();
        float hit = style.hitSeconds();
        PoseStack.Pose pose = stagePose.last();
        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRotation);
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRotation);
        Vector3f camFwd = new Vector3f(0f, 0f, -1f).rotate(camRotation);

        if (elapsedSec >= rel && elapsedSec <= hit) {
            float u = Mth.clamp((elapsedSec - rel) / Math.max(0.05f, hit - rel), 0f, 1f);
            float px = Mth.lerp(u, startX, endX);
            float py = Mth.lerp(u, startY, endY) + 0.55f * (float) Math.sin(u * Math.PI);
            VertexConsumer addVc = buf.getBuffer(RenderType.lightning());
            emitBillboardQuad(addVc, pose, px, py, 0f, camRight, camUp, 0.12f, 245, 235, 255, 135);
            for (int i = 1; i <= 5; i++) {
                float su = Math.max(0f, u - i * 0.055f);
                float sx = Mth.lerp(su, startX, endX);
                float sy = Mth.lerp(su, startY, endY) + 0.55f * (float) Math.sin(su * Math.PI);
                emitBillboardQuad(addVc, pose, sx, sy, 0f, camRight, camUp,
                        0.09f * (1f - i * 0.14f), 235, 210, 255, Math.round(170 * (1f - i / 6f)));
            }
        } else if (elapsedSec > hit && elapsedSec < hit + 0.28f) {
            float k = (elapsedSec - hit) / 0.28f;
            VertexConsumer addVc = buf.getBuffer(RenderType.lightning());
            emitBillboardRing(addVc, pose, endX, endY, 0f, camRight, camUp,
                    0.18f + 0.55f * k, 0.09f + 0.40f * k, 240, 215, 255, Math.round(205 * (1f - k)));
        }
    }

    private static void renderSpitOrSnowVfx(PoseStack stagePose, MultiBufferSource buf,
                                            MobAttackStyle style, float elapsedSec,
                                            float startX, float startY, float endX, float endY,
                                            Quaternionf camRotation, boolean isSpit) {
        float rel = style.releaseSeconds();
        float hit = style.hitSeconds();
        float arcH = isSpit ? 0.35f : 0.45f;
        PoseStack.Pose pose = stagePose.last();
        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRotation);
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRotation);

        if (isSpit && elapsedSec >= rel && elapsedSec <= hit) {
            float u = Mth.clamp((elapsedSec - rel) / Math.max(0.05f, hit - rel), 0f, 1f);
            VertexConsumer addVc = buf.getBuffer(RenderType.lightning());
            for (int i = 0; i < 4; i++) {
                float su = Math.max(0f, u - i * 0.04f);
                float px = Mth.lerp(su, startX, endX);
                float py = parabolicY(startY, endY, arcH, su);
                emitBillboardQuad(addVc, pose, px, py, 0f, camRight, camUp,
                        0.095f * (1f - i * 0.15f), 245, 248, 252, Math.round(215 * (1f - i * 0.18f)));
            }
        }
        if (elapsedSec >= hit && elapsedSec < hit + 0.24f) {
            float k = (elapsedSec - hit) / 0.24f;
            VertexConsumer addVc = buf.getBuffer(RenderType.lightning());
            emitBillboardRing(addVc, pose, endX, endY, 0f, camRight, camUp,
                    0.14f + 0.48f * k, 0.06f + 0.34f * k, 235, 245, 255, Math.round(185 * (1f - k)));
        }
    }

    // ------------------------------------------------------------------ 几何基元辅助

    private static float parabolicY(float y0, float y1, float arcH, float u) {
        return Mth.lerp(u, y0, y1) + 4.0f * arcH * u * (1.0f - u);
    }

    private static float[] guardianBeamColor(float k) {
        if (k < 0.5f) {
            float f = k * 2f;
            return new float[]{Mth.lerp(f, 0.15f, 1.0f), Mth.lerp(f, 0.85f, 0.90f), Mth.lerp(f, 0.95f, 0.25f)};
        }
        float f = (k - 0.5f) * 2f;
        return new float[]{1.0f, Mth.lerp(f, 0.90f, 0.28f), Mth.lerp(f, 0.25f, 0.85f)};
    }

    /** 垂直于 X 轴（面向发射方向 -X）的立体 3D 环（用于监守者声波环与旋风环）。 */
    private static void emitAxisRing(VertexConsumer vc, PoseStack.Pose pose,
                                     float cx, float cy, float cz,
                                     float rOut, float rIn,
                                     int r, int g, int b, int a) {
        if (a <= 2 || rOut <= rIn) {
            return;
        }
        int segs = 20;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (i * Math.PI * 2.0 / segs);
            float a1 = (float) ((i + 1) * Math.PI * 2.0 / segs);
            float c0 = (float) Math.cos(a0);
            float s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1);
            float s1 = (float) Math.sin(a1);
            // YZ 平面圆环（稍带一点 X 厚度透视感）
            vc.addVertex(pose, cx, cy + c0 * rIn, cz + s0 * rIn).setColor(r, g, b, a);
            vc.addVertex(pose, cx, cy + c0 * rOut, cz + s0 * rOut).setColor(r, g, b, a / 4);
            vc.addVertex(pose, cx, cy + c1 * rOut, cz + s1 * rOut).setColor(r, g, b, a / 4);
            vc.addVertex(pose, cx, cy + c1 * rIn, cz + s1 * rIn).setColor(r, g, b, a);
            // 背面双面渲染保证任意机位不消失
            vc.addVertex(pose, cx, cy + c1 * rIn, cz + s1 * rIn).setColor(r, g, b, a);
            vc.addVertex(pose, cx, cy + c1 * rOut, cz + s1 * rOut).setColor(r, g, b, a / 4);
            vc.addVertex(pose, cx, cy + c0 * rOut, cz + s0 * rOut).setColor(r, g, b, a / 4);
            vc.addVertex(pose, cx, cy + c0 * rIn, cz + s0 * rIn).setColor(r, g, b, a);
        }
    }

    private static void emitBillboardRing(VertexConsumer vc, PoseStack.Pose pose,
                                          float cx, float cy, float cz,
                                          Vector3f right, Vector3f up,
                                          float rOut, float rIn,
                                          int r, int g, int b, int a) {
        if (a <= 2 || rOut <= rIn) {
            return;
        }
        int segs = 20;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (i * Math.PI * 2.0 / segs);
            float a1 = (float) ((i + 1) * Math.PI * 2.0 / segs);
            float c0 = (float) Math.cos(a0);
            float s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1);
            float s1 = (float) Math.sin(a1);
            float ix0 = cx + (right.x * c0 + up.x * s0) * rIn;
            float iy0 = cy + (right.y * c0 + up.y * s0) * rIn;
            float iz0 = cz + (right.z * c0 + up.z * s0) * rIn;
            float ox0 = cx + (right.x * c0 + up.x * s0) * rOut;
            float oy0 = cy + (right.y * c0 + up.y * s0) * rOut;
            float oz0 = cz + (right.z * c0 + up.z * s0) * rOut;
            float ox1 = cx + (right.x * c1 + up.x * s1) * rOut;
            float oy1 = cy + (right.y * c1 + up.y * s1) * rOut;
            float oz1 = cz + (right.z * c1 + up.z * s1) * rOut;
            float ix1 = cx + (right.x * c1 + up.x * s1) * rIn;
            float iy1 = cy + (right.y * c1 + up.y * s1) * rIn;
            float iz1 = cz + (right.z * c1 + up.z * s1) * rIn;

            vc.addVertex(pose, ix0, iy0, iz0).setColor(r, g, b, a);
            vc.addVertex(pose, ox0, oy0, oz0).setColor(r, g, b, a / 4);
            vc.addVertex(pose, ox1, oy1, oz1).setColor(r, g, b, a / 4);
            vc.addVertex(pose, ix1, iy1, iz1).setColor(r, g, b, a);
            vc.addVertex(pose, ix1, iy1, iz1).setColor(r, g, b, a);
            vc.addVertex(pose, ox1, oy1, oz1).setColor(r, g, b, a / 4);
            vc.addVertex(pose, ox0, oy0, oz0).setColor(r, g, b, a / 4);
            vc.addVertex(pose, ix0, iy0, iz0).setColor(r, g, b, a);
        }
    }

    private static void emitBeamRibbon(VertexConsumer vc, PoseStack.Pose pose,
                                       float x0, float y0, float x1, float y1,
                                       float halfWidth, int r, int g, int b, int a) {
        if (a <= 2 || halfWidth <= 0.002f) {
            return;
        }
        float dx = x1 - x0;
        float dy = y1 - y0;
        float len = (float) Math.hypot(dx, dy);
        if (len < 1e-4f) {
            return;
        }
        float nx = -dy / len * halfWidth;
        float ny = dx / len * halfWidth;
        // XY 平面双面带 + XZ 平面交叉带，保证任意机位厚度饱满
        vc.addVertex(pose, x0 - nx, y0 - ny, 0f).setColor(r, g, b, a / 3);
        vc.addVertex(pose, x0 + nx, y0 + ny, 0f).setColor(r, g, b, a / 3);
        vc.addVertex(pose, x1 + nx, y1 + ny, 0f).setColor(r, g, b, a);
        vc.addVertex(pose, x1 - nx, y1 - ny, 0f).setColor(r, g, b, a);

        vc.addVertex(pose, x1 - nx, y1 - ny, 0f).setColor(r, g, b, a);
        vc.addVertex(pose, x1 + nx, y1 + ny, 0f).setColor(r, g, b, a);
        vc.addVertex(pose, x0 + nx, y0 + ny, 0f).setColor(r, g, b, a / 3);
        vc.addVertex(pose, x0 - nx, y0 - ny, 0f).setColor(r, g, b, a / 3);

        vc.addVertex(pose, x0, y0, -halfWidth).setColor(r, g, b, a / 3);
        vc.addVertex(pose, x0, y0, halfWidth).setColor(r, g, b, a / 3);
        vc.addVertex(pose, x1, y1, halfWidth).setColor(r, g, b, a);
        vc.addVertex(pose, x1, y1, -halfWidth).setColor(r, g, b, a);
    }

    private static void emitBillboardQuad(VertexConsumer vc, PoseStack.Pose pose,
                                          float cx, float cy, float cz,
                                          Vector3f right, Vector3f up, float rHalf,
                                          int r, int g, int b, int a) {
        if (a <= 2 || rHalf <= 0.002f) {
            return;
        }
        float rx = right.x * rHalf;
        float ry = right.y * rHalf;
        float rz = right.z * rHalf;
        float ux = up.x * rHalf;
        float uy = up.y * rHalf;
        float uz = up.z * rHalf;

        vc.addVertex(pose, cx - rx - ux, cy - ry - uy, cz - rz - uz).setColor(r, g, b, a);
        vc.addVertex(pose, cx + rx - ux, cy + ry - uy, cz + rz - uz).setColor(r, g, b, a);
        vc.addVertex(pose, cx + rx + ux, cy + ry + uy, cz + rz + uz).setColor(r, g, b, a);
        vc.addVertex(pose, cx - rx + ux, cy - ry + uy, cz - rz + uz).setColor(r, g, b, a);

        vc.addVertex(pose, cx - rx + ux, cy - ry + uy, cz - rz + uz).setColor(r, g, b, a);
        vc.addVertex(pose, cx + rx + ux, cy + ry + uy, cz + rz + uz).setColor(r, g, b, a);
        vc.addVertex(pose, cx + rx - ux, cy + ry - uy, cz + rz - uz).setColor(r, g, b, a);
        vc.addVertex(pose, cx - rx - ux, cy - ry - uy, cz - rz - uz).setColor(r, g, b, a);
    }

    private static void emitBillboard(VertexConsumer vc, PoseStack.Pose pose,
                                      float cx, float cy, float cz,
                                      Vector3f camRight, Vector3f camUp, Vector3f camFwd,
                                      float radius, float rotDeg,
                                      int r, int g, int b, int a) {
        if (a <= 2 || radius <= 0.002f) {
            return;
        }
        float rad = (float) Math.toRadians(rotDeg);
        float cos = (float) Math.cos(rad);
        float sin = (float) Math.sin(rad);
        float rx = (camRight.x * cos + camUp.x * sin) * radius;
        float ry = (camRight.y * cos + camUp.y * sin) * radius;
        float rz = (camRight.z * cos + camUp.z * sin) * radius;
        float ux = (-camRight.x * sin + camUp.x * cos) * radius;
        float uy = (-camRight.y * sin + camUp.y * cos) * radius;
        float uz = (-camRight.z * sin + camUp.z * cos) * radius;
        float nx = -camFwd.x;
        float ny = -camFwd.y;
        float nz = -camFwd.z;

        vc.addVertex(pose, cx - rx - ux, cy - ry - uy, cz - rz - uz)
                .setColor(r, g, b, a).setUv(0f, 1f).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT).setNormal(pose, nx, ny, nz);
        vc.addVertex(pose, cx + rx - ux, cy + ry - uy, cz + rz - uz)
                .setColor(r, g, b, a).setUv(1f, 1f).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT).setNormal(pose, nx, ny, nz);
        vc.addVertex(pose, cx + rx + ux, cy + ry + uy, cz + rz + uz)
                .setColor(r, g, b, a).setUv(1f, 0f).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT).setNormal(pose, nx, ny, nz);
        vc.addVertex(pose, cx - rx + ux, cy - ry + uy, cz - rz + uz)
                .setColor(r, g, b, a).setUv(0f, 0f).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT).setNormal(pose, nx, ny, nz);
    }
}
