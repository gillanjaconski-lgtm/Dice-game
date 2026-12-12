package com.besson.dice_game.client.chip;

import java.lang.reflect.Field;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * 万用工具（{@code block_tool}）：破坏方块无冷却。
 *
 * <p><b>为什么改到客户端做</b>：1.21 的「破坏冷却」是
 * {@code MultiPlayerGameMode#destroyDelay}（int，私有，5 tick），**只存在于客户端**；
 * 服务端的 {@code ServerPlayerGameMode} 里没有这个字段（只有
 * {@code destroyProgressStart} / {@code gameTicks} 那套进度计算），所以服务端反射永远失败。
 * Tweakeroo 的 {@code DISABLE_BLOCK_BREAK_COOLDOWN} 也正是把客户端的
 * {@code blockBreakingCooldown} 在 {@code updateBlockBreakingProgress} 头部清零 ——
 * 客户端字段只能在客户端改。</p>
 *
 * <p>生效判据用 {@link ChipClientState#equipped}（服务端同步下来的装配表），不额外发包。
 * 每 tick 一次 {@code int} 读 + 必要时一次写，开销可忽略；未装筹码时只有一次
 * {@code List.contains}。</p>
 *
 * <p>用 {@code ClientTickEvent.Pre}：它在 {@code Minecraft#tick} 处理输入之前跑，
 * 于是本 tick 玩家按住左键时 {@code continueDestroyBlock} 看到的就是 0。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class ChipBlockToolClient {

    private static final String CHIP = "block_tool";

    private static Field delayField;
    private static boolean probed;
    private static boolean failed;

    private ChipBlockToolClient() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Pre event) {
        if (failed || !ChipClientState.equipped.contains(CHIP)) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        MultiPlayerGameMode mode = mc.gameMode;
        if (mode == null) {
            return;
        }
        Field field = field(mode);
        if (field == null) {
            return;
        }
        try {
            if (field.getInt(mode) > 0) {
                field.setInt(mode, 0);
            }
        } catch (Throwable t) {
            failed = true;
            DiceGameMod.LOGGER.warn("[筹码] 万用工具无法清零客户端破坏冷却，该效果停用：{}", t.toString());
        }
    }

    /** 在 {@code MultiPlayerGameMode} 的继承链上找 {@code destroyDelay}（官方映射名；旧名兜底） */
    private static Field field(MultiPlayerGameMode mode) {
        if (probed) {
            return delayField;
        }
        probed = true;
        for (String name : new String[]{"destroyDelay", "blockBreakingCooldown"}) {
            Class<?> c = mode.getClass();
            while (c != null && c != Object.class) {
                try {
                    Field f = c.getDeclaredField(name);
                    if (f.getType() == int.class) {
                        f.setAccessible(true);
                        delayField = f;
                        return f;
                    }
                } catch (NoSuchFieldException ignored) {
                    // 继续往父类找
                }
                c = c.getSuperclass();
            }
        }
        failed = true;
        DiceGameMod.LOGGER.warn("[筹码] 万用工具找不到客户端破坏冷却字段，该效果停用");
        return null;
    }
}
