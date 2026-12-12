package com.besson.dice_game.mobeffect;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerScoreboard;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.scores.PlayerTeam;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.affix.WuxingRules;

/**
 * 「标记」：可叠加层数的负面状态，每层让目标受到的全部伤害 +1。
 *
 * <p>层数存在效果的 amplifier 里（层数 = amplifier + 1），读档、同步、图标都交给原版。</p>
 *
 * <p><b>计时模型（一层一段时间窗）</b>：每次施加/掉层都重置成 {@link #WINDOW_TICKS}（30 秒）。
 * 时间窗走完时由 {@link BuffHandlers#onMarkExpired} 拦截一次：
 * 还有多层就「掉一层 + 重新给 30 秒」，只剩一层就让它正常过期。
 * 所以「层数刷新（增加或降低）时重置计时」是天然成立的——掉层本身就是新的一轮时间窗。</p>
 *
 * <p><b>红光</b>：原版发光描边取的是目标所在计分板队伍的颜色，所以把目标临时加进固定队伍
 * {@code dice_game_mark}（RED）再 {@code setGlowingTag(true)}，客户端不需要任何渲染代码；
 * 标记消失时摘队、关发光，并还原目标原本的队伍。</p>
 *
 * <p><b>为什么改效果要延后到 tick 之后</b>：拦截发生在 {@code LivingEntity#tickEffects} 的迭代里，
 * 当场 remove/add 会 ConcurrentModificationException；{@code MinecraftServer#execute} 的延时任务
 * 在同一 tick 末尾、迭代结束之后执行，安全。</p>
 */
public final class Marks {

    /**
     * 一层标记的时间窗：30 秒。
     *
     * <p>总存活时间 = 30 秒 × 层数（4 层即 2 分钟）。若以后企划要求「每层 120 秒」，
     * 把这个常量改成 {@code 120 * 20} 即可，其它逻辑不用动。</p>
     */
    public static final int WINDOW_TICKS = 30 * 20;

    /** amplifier 上限 255，即最多 256 层。 */
    private static final int MAX_LAYERS = 256;

    /** 红光队伍名。 */
    private static final String TEAM = "dice_game_mark";

    /** 追踪表：实体 -> 原队伍（红光清理用）。 */
    private static final Map<UUID, Track> TRACK = new ConcurrentHashMap<>();

    private Marks() {
    }

    /** 单个实体的红光追踪信息。 */
    private record Track(ResourceKey<Level> dim, String previousTeam) {
    }

    /** 当前层数；没有标记返回 0。 */
    public static int layers(LivingEntity entity) {
        MobEffectInstance inst = entity.getEffect(DiceGameMod.MARK);
        return inst == null ? 0 : inst.getAmplifier() + 1;
    }

    /**
     * 由指定玩家叠加 {@code amount} 层标记；若施加者触发五行「水克火」则拦截本次施加，直接返回当前层数。
     *
     * @return 叠加后的总层数（被拦截时返回当前层数）
     */
    public static int add(@Nullable ServerPlayer source, LivingEntity target, int amount) {
        if (target == null) {
            return 0;
        }
        if (source != null && WuxingRules.blocksMarkApply(source)) {
            return layers(target);
        }
        return add(target, amount);
    }

    /**
     * 叠加 {@code amount} 层，重置时间窗，并挂上红光。
     *
     * @return 叠加后的总层数
     */
    public static int add(LivingEntity entity, int amount) {
        if (amount <= 0) {
            return layers(entity);
        }
        int total = Math.min(MAX_LAYERS, layers(entity) + amount);
        entity.removeEffect(DiceGameMod.MARK);
        entity.addEffect(new MobEffectInstance(DiceGameMod.MARK, WINDOW_TICKS, total - 1, false, true));
        track(entity);
        return total;
    }

    /** 清空层数并摘掉红光。 */
    public static void clear(LivingEntity entity) {
        entity.removeEffect(DiceGameMod.MARK);
        untrack(entity);
    }

    /**
     * 时间窗走完时的拦截：多层 -> 掉一层并重新给一个时间窗；只剩一层 -> 交给原版过期。
     *
     * @return true 表示已拦截（调用方要取消 Expired 事件）
     */
    static boolean interceptExpiry(LivingEntity entity) {
        int layers = layers(entity);
        if (layers <= 1) {
            untrack(entity);
            return false;
        }
        defer(entity, () -> {
            if (!entity.isAlive()) {
                untrack(entity);
                return;
            }
            entity.removeEffect(DiceGameMod.MARK);
            entity.addEffect(new MobEffectInstance(DiceGameMod.MARK,
                    WINDOW_TICKS, layers - 2, false, true));
            track(entity);
        });
        return true;
    }

    // ------------------------------------------------------------------ 红光

    /** 是否正在被标记红光追踪表记录。 */
    static boolean isTracked(LivingEntity entity) {
        return entity != null && TRACK.containsKey(entity.getUUID());
    }

    static void track(LivingEntity entity) {
        if (!(entity.level() instanceof ServerLevel level)) {
            return;
        }
        ServerScoreboard board = level.getServer().getScoreboard();
        PlayerTeam own = board.getPlayersTeam(entity.getScoreboardName());
        String previous = own == null || TEAM.equals(own.getName()) ? null : own.getName();

        PlayerTeam team = board.getPlayerTeam(TEAM);
        if (team == null) {
            team = board.addPlayerTeam(TEAM);
            team.setColor(ChatFormatting.RED);
        }
        board.addPlayerToTeam(entity.getScoreboardName(), team);
        entity.setGlowingTag(true);

        TRACK.compute(entity.getUUID(), (id, old) -> new Track(
                level.dimension(),
                old == null || old.previousTeam() == null ? previous : old.previousTeam()));
    }

    /** 标记消失后清红光（由 Remove 事件与过期拦截调用）。 */
    static void untrack(LivingEntity entity) {
        Track trace = TRACK.remove(entity.getUUID());
        if (!(entity.level() instanceof ServerLevel level)) {
            return;
        }
        ServerScoreboard board = level.getServer().getScoreboard();
        PlayerTeam markTeam = board.getPlayerTeam(TEAM);
        if (markTeam != null && board.getPlayersTeam(entity.getScoreboardName()) == markTeam) {
            board.removePlayerFromTeam(entity.getScoreboardName(), markTeam);
        }
        if (trace != null && trace.previousTeam() != null) {
            PlayerTeam back = board.getPlayerTeam(trace.previousTeam());
            if (back != null) {
                board.addPlayerToTeam(entity.getScoreboardName(), back);
            }
        }
        entity.setGlowingTag(false);
    }

    /** 把改动推到 tick 末尾执行，避开 tickEffects 的迭代。 */
    private static void defer(LivingEntity entity, Runnable task) {
        if (entity.level() instanceof ServerLevel level) {
            MinecraftServer server = level.getServer();
            server.execute(task);
        } else {
            task.run();
        }
    }

    /** 服务端停止时清空追踪表（避免跨存档残留）。 */
    static void reset() {
        TRACK.clear();
    }
}
