package com.besson.dice_game.combat.duel;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.entity.EntityTypeTest;
import com.besson.dice_game.net.WorldVfxPayload;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 「决斗」标签（§星斗场重构 第 1 步）。
 *
 * <p>冲突裁定（用户 m15771-②、m15808-Q5）：决斗双方共用一个**实体标签**
 * {@code dice_game_dueling}，语义是「这个实体正在决斗」。选择原版 scoreboard tag 而不是
 * 自建内存表，原因有三：</p>
 *
 * <ul>
 *   <li>可被数据驱动识别：{@code @e[tag=dice_game_dueling]}、战利品表条件都能用；</li>
 *   <li>随实体一起保存/加载，服务器重启后不会出现「表里有、实体已丢」的错位；</li>
 *   <li>查询是 O(1)，不需要每 tick 扫会话表。</li>
 * </ul>
 *
 * <p>它是**闸门的唯一真源**：伤害放行、回血拦截、HUD 变灰、二次决斗拒绝都以它为准。
 * 内存里的 {@code ArenaBattles} 表只负责「这场战斗打到哪一步了」。</p>
 */
public final class DuelTag {

    /** 标签名（不要带命名空间前缀，原版 tag 是纯字符串） */
    public static final String TAG = "dice_game_dueling";

    private DuelTag() {
    }

    public static void mark(Entity entity) {
        if (entity != null && !entity.getTags().contains(TAG)) {
            entity.addTag(TAG);
            broadcastDuelRing(entity, true);
        }
    }

    public static void unmark(Entity entity) {
        if (entity != null && entity.getTags().contains(TAG)) {
            entity.removeTag(TAG);
            broadcastDuelRing(entity, false);
        }
    }

    private static void broadcastDuelRing(Entity entity, boolean on) {
        if (entity != null && entity.level() instanceof ServerLevel level) {
            PacketDistributor.sendToPlayersInDimension(level, new WorldVfxPayload(
                    on ? WorldVfxPayload.KIND_DUEL_RING_ON : WorldVfxPayload.KIND_DUEL_RING_OFF,
                    entity.getId(), entity.getX(), entity.getY(), entity.getZ()));
        }
    }

    /** 是否正在决斗（含发起方与目标） */
    public static boolean isDueling(Entity entity) {
        return entity != null && entity.getTags().contains(TAG);
    }

    public static boolean isDueling(LivingEntity entity) {
        return isDueling((Entity) entity);
    }

    /**
     * 兜底清扫：把所有在线实体上的标签摘干净。
     *
     * <p>只在该清的地方调用——服务器停止、日志里发现残留时。正常情况下
     * {@code ArenaBattle.end()} 会摘掉；这里防的是崩溃/强退后的脏数据。</p>
     */
    public static int clearAll(MinecraftServer server) {
        if (server == null) {
            return 0;
        }
        int removed = 0;
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getEntities(EntityTypeTest.forClass(Entity.class), e -> e.getTags().contains(TAG))) {
                entity.removeTag(TAG);
                removed++;
            }
        }
        return removed;
    }
}
