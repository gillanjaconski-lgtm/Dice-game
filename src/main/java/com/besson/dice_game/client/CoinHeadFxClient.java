package com.besson.dice_game.client;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import com.besson.dice_game.DiceGameMod;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * 玩家头顶 3D 金币下落/上升演出（方案 D2，全员可见）。
 *
 * <p>运动与音画同步规格：</p>
 * <ul>
 *   <li>底部高度 {@link #Y_LOW}（头顶 +0.15 格），顶部高度 {@link #Y_HIGH}（头顶 +1.80 格），
 *       匀速运动时长 {@link #DURATION_TICKS}（5 tick = 0.25s，加减严格匀速同速 6.6 格/秒）；</li>
 *   <li>增加金币：从 {@code Y_HIGH} 匀速下落至 {@code Y_LOW}，在 {@code ClientTickEvent.Post} 到达消失的瞬间
 *       若为本地玩家本人则立即播放 {@code SND_COIN_GAIN}；</li>
 *   <li>减少金币：从 {@code Y_LOW} 匀速上升至 {@code Y_HIGH} 消失，音效已由 {@link CoinSfxClient}
 *       在出队生成上升的瞬间播放（仅本地玩家本人）。</li>
 * </ul>
 *
 * <p>生命周期推进与音效触发完全位于 {@link CoinSfxClient} 的 {@code ClientTickEvent.Post} 中，
 * 渲染仅负责把当前活跃金币绘制到世界里；即使在星斗场界面、第一人称或实体被裁剪时，
 * 本地玩家的金币音效也绝不漏声。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class CoinHeadFxClient {

    /** 底部高度偏移（相对玩家头顶 entity.getBbHeight()） */
    public static final float Y_LOW = 0.15F;
    /** 顶部高度偏移（相对玩家头顶 entity.getBbHeight()） */
    public static final float Y_HIGH = 1.80F;
    /** 匀速运动总时长：5 tick = 0.25s，速率 (1.80 - 0.15) / 0.25 = 6.6 格/秒 */
    public static final int DURATION_TICKS = 5;

    /** 水平随机微偏移范围（±0.08 格），避免连落/连升多枚重叠 */
    private static final float JITTER_RANGE = 0.08F;
    /** 3D 星币物品缩放系数 */
    private static final float COIN_SCALE = 0.85F;
    /** 水平自转角速度（度/tick） */
    private static final float SPIN_DEG_PER_TICK = 24.0F;

    private static final class ActiveCoin {
        final int entityId;
        final boolean gain;
        final boolean self;
        final float jitterX;
        final float jitterZ;
        final float initialYaw;
        int ageTicks;

        ActiveCoin(int entityId, boolean gain, boolean self,
                   float jitterX, float jitterZ, float initialYaw) {
            this.entityId = entityId;
            this.gain = gain;
            this.self = self;
            this.jitterX = jitterX;
            this.jitterZ = jitterZ;
            this.initialYaw = initialYaw;
            this.ageTicks = 0;
        }
    }

    private static final List<ActiveCoin> ACTIVE = new ArrayList<>();
    private static ItemStack starCoinStack;

    private CoinHeadFxClient() {
    }

    /** 在指定玩家头顶生成 1 枚活跃 3D 金币。 */
    static void spawn(int entityId, boolean gain, boolean self) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        float jx = (rng.nextFloat() * 2.0F - 1.0F) * JITTER_RANGE;
        float jz = (rng.nextFloat() * 2.0F - 1.0F) * JITTER_RANGE;
        float yaw = rng.nextFloat() * 360.0F;
        ACTIVE.add(new ActiveCoin(entityId, gain, self, jx, jz, yaw));
    }

    /**
     * 每 client tick 推进活跃金币生命周期（由 {@link CoinSfxClient#onClientTick} 统一驱动）。
     * 加币金币到达 {@link #Y_LOW} 消失的那一刻，若属于本地玩家本人则立即播放获得音效。
     */
    static void tick(Minecraft mc) {
        if (ACTIVE.isEmpty()) {
            return;
        }
        Iterator<ActiveCoin> it = ACTIVE.iterator();
        while (it.hasNext()) {
            ActiveCoin coin = it.next();
            coin.ageTicks++;
            if (coin.ageTicks >= DURATION_TICKS) {
                if (coin.gain && coin.self) {
                    CoinSfxClient.playCoinSound(mc, true);
                }
                it.remove();
            }
        }
    }

    static boolean hasActive() {
        return !ACTIVE.isEmpty();
    }

    /** 切换世界/登出时清空全部活跃金币。 */
    public static void clear() {
        ACTIVE.clear();
    }

    private static ItemStack getStarCoinStack() {
        if (starCoinStack == null || starCoinStack.isEmpty()) {
            starCoinStack = new ItemStack(DiceGameMod.STAR_COIN.get());
        }
        return starCoinStack;
    }

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES || ACTIVE.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        ItemStack stack = getStarCoinStack();
        if (stack.isEmpty()) {
            return;
        }

        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        Vec3 cam = event.getCamera().getPosition();
        PoseStack poseStack = event.getPoseStack();
        MultiBufferSource.BufferSource bufferSource = mc.renderBuffers().bufferSource();
        ItemRenderer itemRenderer = mc.getItemRenderer();
        boolean renderedAny = false;

        poseStack.pushPose();
        try {
            poseStack.translate(-cam.x, -cam.y, -cam.z);
            for (ActiveCoin coin : ACTIVE) {
                Entity entity = level.getEntity(coin.entityId);
                if (entity == null || entity.isRemoved()) {
                    continue;
                }
                float progress = Mth.clamp((coin.ageTicks + partialTick) / (float) DURATION_TICKS, 0.0F, 1.0F);
                float curY = coin.gain
                        ? Mth.lerp(progress, Y_HIGH, Y_LOW)
                        : Mth.lerp(progress, Y_LOW, Y_HIGH);
                Vec3 basePos = entity.getPosition(partialTick);
                double wx = basePos.x + coin.jitterX;
                double wy = basePos.y + entity.getBbHeight() + curY;
                double wz = basePos.z + coin.jitterZ;

                poseStack.pushPose();
                try {
                    poseStack.translate(wx, wy, wz);
                    float spinDeg = coin.initialYaw + (coin.ageTicks + partialTick) * SPIN_DEG_PER_TICK;
                    poseStack.mulPose(Axis.YP.rotationDegrees(spinDeg));
                    poseStack.scale(COIN_SCALE, COIN_SCALE, COIN_SCALE);
                    itemRenderer.renderStatic(
                            stack,
                            ItemDisplayContext.GROUND,
                            LightTexture.FULL_BRIGHT,
                            OverlayTexture.NO_OVERLAY,
                            poseStack,
                            bufferSource,
                            level,
                            0);
                    renderedAny = true;
                } finally {
                    poseStack.popPose();
                }
            }
        } finally {
            poseStack.popPose();
        }

        if (renderedAny) {
            bufferSource.endBatch();
        }
    }
}
