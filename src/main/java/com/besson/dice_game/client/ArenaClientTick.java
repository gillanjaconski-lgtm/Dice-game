package com.besson.dice_game.client;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * 客户端每帧兜底：把「被暂停界面挤掉」的星斗场界面放回去。
 *
 * <p>为什么要单独一个 tick 钩子：原版暂停界面的「返回游戏」按钮直接 {@code setScreen(null)}，
 * 这个调用发生在 {@code Minecraft.setScreen} 内部，此刻新界面还没落定——
 * 同一次调用里再 {@code setScreen(星斗场)} 会被外层的 {@code this.screen = null} 覆盖，
 * 表现就是「从设置里返回后星斗场界面没了」。放到下一帧做就不会被覆盖。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class ArenaClientTick {

    private ArenaClientTick() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        // ★ 2026-12：BGM 守卫必须在**没有星斗场界面**时也照常跑 ——
        //   旧实现只在 ArenaScreen#tick 里调，界面一旦被关掉 / 玩家死亡重生，
        //   泄漏的星斗场 BGM 就永远没人管（表现为「BGM 永不停止，死亡重生也不停」）。
        ArenaSound.tickBgmGuard();
        Minecraft mc = Minecraft.getInstance();
        // M6：按 ESC 打开暂停界面期间继续驱动星斗场状态机与服务端保持同步，避免返回后动画跳过
        ArenaScreen active = ArenaScreen.active();
        if (mc.level == null) {
            // 已经退出世界：兜底全链路清理星斗场实例、待恢复标记与渲染/音频资源
            if (active != null || ArenaScreen.reopenPending()) {
                ArenaScreen.onClientLogout();
            }
            return;
        }
        if (active != null && mc.screen instanceof ArenaPauseScreen) {
            active.tick();
        }
        if (!ArenaScreen.reopenPending()) {
            return;
        }
        if (mc.screen != null) {
            // 已经有界面了（例如 ESC 退回时走的是 onClose，直接设回了星斗场）
            ArenaScreen.clearReopen();
            return;
        }
        ArenaScreen target = ArenaScreen.active();
        ArenaScreen.clearReopen();
        if (target != null) {
            mc.setScreen(target);
        }
    }
}
