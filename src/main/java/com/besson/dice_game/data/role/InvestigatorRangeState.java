package com.besson.dice_game.data.role;

import net.minecraft.server.level.ServerPlayer;

/**
 * role_19 调查员「主动射程 +16」的<b>临时状态</b>（2026-11-19）。
 *
 * <h2>文案（用户确认的实际效果，{@code 角色升级文案.txt} 后续按此更新）</h2>
 *
 * <pre>
 * 主动：获得一张"标记书页"，背包内所有效果牌射程+16，持续60s；期间再次开启刷新持续时间。
 * </pre>
 *
 * <h2>为什么用「玩家 NBT 到期 tick」而不是 MobEffect</h2>
 *
 * <p>射程 +16 不是原版属性（没有对应的 MobEffect），而 {@code EffectCards#effectiveRange}
 * 通过 {@link com.besson.dice_game.chip.ChipHooks#cardRangeBonus(ServerPlayer)} 读加成。
 * 与其每 tick 维持一个效果，不如只写一个「到期 gameTime」：
 * 判活 = {@code until > now}，天然跨 tick 保持、掉线重连也不倒退（gameTime 是存档时间）。
 * 与 {@code SweeperSkillAdapter.KEY_ARMOR_UNTIL} / {@code CombatConditions#forceBelowHalf}
 * 同一套「写到期时刻 + 惰性判定」的口径。</p>
 *
 * <h2>「不叠加、再开刷新」怎么保证</h2>
 *
 * <p>{@link #grant} 永远是 {@code until = now + ticks}（<b>覆盖写</b>，不是取 max 后累加）。
 * 所以连开两次不会变成 +32 射程、也不会把时长叠成 120s —— 只是把到期时刻往后推，
 * 语义正是文案「持续 60s，期间再次开启刷新持续时间」。</p>
 *
 * <h2>「只在装备调查员卡时生效」</h2>
 *
 * <p>{@link #grant} 只会被 {@code InvestigatorSkillAdapter#onActive} 调用（能开主动 = 一定装着卡）；
 * {@link #isActive} 再加一道 {@code holdsInvestigator} 守卫，防止「卸卡后残留的到期 tick」
 * 继续给射程（卸卡 → 立刻不再 +16，即使还没到期）。</p>
 */
public final class InvestigatorRangeState {

    private InvestigatorRangeState() {
    }

    /** 玩家 persistentData 里的到期 gameTime 键。0 = 当前无射程状态。 */
    private static final String KEY_RANGE_UNTIL = "dice_game_investigator_range_until";

    /**
     * 授予 / 刷新射程状态：把到期时刻覆盖为 {@code now + ticks}。
     *
     * <p>覆盖写 = 不叠加；重复调用 = 刷新（见类注释「不叠加、再开刷新」）。</p>
     *
     * @param player 玩家（服务端）
     * @param ticks  持续 tick 数（60s → 1200）
     */
    public static void grant(ServerPlayer player, int ticks) {
        if (player == null) {
            return;
        }
        long now = player.level().getGameTime();
        player.getPersistentData().putLong(KEY_RANGE_UNTIL, now + Math.max(1, ticks));
    }

    /**
     * 当前射程状态是否生效。
     *
     * <p>两个条件：① 到期 tick &gt; now；② 玩家仍装备调查员卡（{@code holdsInvestigator}）。
     * 第二个条件防「卸卡后残留」——卸卡即刻不再 +16，即使状态还没自然到期。</p>
     *
     * @param player 玩家（服务端）
     * @param now    当前 gameTime（{@code player.level().getGameTime()}，由调用方传入避免重复取）
     * @return 是否生效
     */
    public static boolean isActive(ServerPlayer player, long now) {
        if (player == null) {
            return false;
        }
        if (!com.besson.dice_game.card.EffectCards.holdsInvestigator(player)) {
            return false;
        }
        return player.getPersistentData().getLong(KEY_RANGE_UNTIL) > now;
    }

    /** 清掉射程状态（卸卡 / 调试用；幂等）。 */
    public static void clear(ServerPlayer player) {
        if (player == null) {
            return;
        }
        player.getPersistentData().remove(KEY_RANGE_UNTIL);
    }
}
