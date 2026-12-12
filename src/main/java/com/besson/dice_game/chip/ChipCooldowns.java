package com.besson.dice_game.chip;

import net.minecraft.server.level.ServerPlayer;

/**
 * 筹码自身的冷却（每条筹码一个键，存在玩家 persistent NBT 里）。
 *
 * <p>到期时间统一用 {@code gameTime}，与 {@code RoleSkills} / {@code CombatCooldowns} 的算法一致，
 * 这样掉线重连、跨维度都不会出现「冷却倒退」。</p>
 */
public final class ChipCooldowns {

    private static final String PREFIX = "dice_game_chip_cd_";

    private ChipCooldowns() {
    }

    private static String key(String chipId) {
        return PREFIX + chipId;
    }

    public static int remain(ServerPlayer player, String chipId) {
        long expire = player.getPersistentData().getLong(key(chipId));
        if (expire <= 0L) {
            return 0;
        }
        return (int) Math.max(0L, expire - player.serverLevel().getGameTime());
    }

    public static boolean ready(ServerPlayer player, String chipId) {
        return remain(player, chipId) <= 0;
    }

    /** 开始冷却（ticks；叠加筹码词条冷却缩减，下限保底 ≥ 1s） */
    public static void start(ServerPlayer player, String chipId, int ticks) {
        if (player == null || ticks <= 0) {
            return;
        }
        int reduceSec = com.besson.dice_game.affix.AffixSnapshot.chipCooldownReduceSec(player);
        int effectiveTicks = ticks;
        if (reduceSec > 0) {
            int floor = Math.min(ticks, 20);
            effectiveTicks = Math.max(floor, ticks - reduceSec * 20);
        }
        long expire = player.serverLevel().getGameTime() + effectiveTicks;
        player.getPersistentData().putLong(key(chipId), expire);
        push(player, chipId);
    }

    public static void clear(ServerPlayer player, String chipId) {
        player.getPersistentData().putLong(key(chipId), 0L);
        push(player, chipId);
    }

    /** 把当前剩余时长推给客户端（装配界面里显示「冷却 12 秒」） */
    public static void push(ServerPlayer player, String chipId) {
        try {
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                    new com.besson.dice_game.net.ChipCooldownPayload(chipId, remain(player, chipId)));
        } catch (Exception ignored) {
        }
    }

    /** 全量推送所有未到期冷却（打开 UI / 登录 / 重生 / 换维度用）。 */
    public static void pushAll(net.minecraft.server.level.ServerPlayer player) {
        if (player == null) {
            return;
        }
        for (var def : com.besson.dice_game.chip.ChipDefs.ALL) {
            if (remain(player, def.id()) > 0) {
                push(player, def.id());
            }
        }
    }
}
