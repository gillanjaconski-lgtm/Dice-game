package com.besson.dice_game.util;

import com.besson.dice_game.net.NoticePayload;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 统一的「给玩家弹一条界面提示」入口（服务端 → 客户端 {@link NoticePayload}）。
 *
 * <p>以前 8 个类各自写一份 {@code private static void notice(ServerPlayer, String, int)}，
 * 语义完全一致（都走 {@code PacketDistributor.sendToPlayer(player, new NoticePayload(text, color))}）。
 * 收敛到这里，避免多份实现漂移。{@code NoticePayload} 在客户端固定按 actionBar
 * （{@code displayClientMessage(..., true)}）显示。</p>
 *
 * <p><b>协议 v41 起参数是 lang 键</b>：{@link #to(ServerPlayer, String, int)} 的
 * {@code String} 必须是 {@code notice.dice_game.*} 这类键，由客户端按语言解析；
 * 带占位符的文案走 {@link #to(ServerPlayer, String, int, Object...)}。
 * 还没 i18n 化的原文请用 {@link #literal(ServerPlayer, String, int)}（等价于旧行为）。</p>
 */
public final class Notify {

    private Notify() {
    }

    /** 默认白色（0xFFFFFFFF） */
    public static void to(ServerPlayer p, String key) {
        to(p, key, 0xFFFFFFFF);
    }

    /** lang 键 + 颜色 */
    public static void to(ServerPlayer p, String key, int color) {
        if (p == null) {
            return;
        }
        PacketDistributor.sendToPlayer(p, NoticePayload.key(key, color));
    }

    /** lang 键 + 颜色 + 占位符参数（对应文案里的 {@code %s}） */
    public static void to(ServerPlayer p, String key, int color, Object... args) {
        if (p == null) {
            return;
        }
        PacketDistributor.sendToPlayer(p, NoticePayload.key(key, color, args));
    }

    /**
     * 中文原文直出（不做 lang 解析）。
     *
     * <p>仅给「本轮没排进 i18n 清单」的调用点过渡用；新代码一律走 {@link #to} 的键重载。</p>
     */
    public static void literal(ServerPlayer p, String text, int color) {
        if (p == null) {
            return;
        }
        PacketDistributor.sendToPlayer(p, NoticePayload.literal(text, color));
    }
}