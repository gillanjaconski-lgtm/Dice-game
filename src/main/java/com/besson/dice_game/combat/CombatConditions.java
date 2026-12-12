package com.besson.dice_game.combat;

import net.minecraft.server.level.ServerPlayer;

/**
 * 战斗条件判定的<b>公共出口</b>：目前只有「生命 &lt; 50%」一条。
 *
 * <h2>为什么从 {@code ChipAbilities} 提取出来</h2>
 *
 * <p>原实现是 {@code chip/ability/ChipAbilities} 里的一个 {@code private static}
 * 方法 {@code belowHalfHp(ChipContext)}，只有护齿 / 肾上腺素 / 破损金币袋三个筹码在调。
 * 2026-11-17 实装 role_04 吸血鬼时出现第二类使用方：</p>
 *
 * <ul>
 *   <li><b>技能卡被动</b>「自身血量低于 50% 时，攻击力 +30%」（{@code VampireSkillAdapter}）；</li>
 *   <li><b>技能卡潜能</b>「开启技能时自身血量视为 50% 以下」——需要一个「覆盖」通道。</li>
 * </ul>
 *
 * <p>如果各写一份，「50%」这条口径就有了两个真源，将来改阈值必然漂移
 * （项目里 {@code NunSkillAdapter#isFullHp} 与 {@code ChipAbilities#isFullHp}
 * 已经因为同构而各自留了一份，那是历史包袱，不该再复制第三份）。</p>
 *
 * <h2>「视为半血」为什么是<b>全局</b>覆盖，而不是只服务吸血鬼</h2>
 *
 * <p>文案（{@code 角色升级文案.txt:186}）写的是「开启技能时自身血量<b>视为</b> 50% 以下」——
 * 语义是「这个角色此刻<b>算作</b>半血」，不是「吸血鬼的被动额外算一次」。
 * 所以覆盖做成 {@link #forceBelowHalf} 这个与角色无关的通用开关：</p>
 *
 * <ul>
 *   <li>吸血鬼开启技能 → 打开开关 → 被动 +30% 生效；</li>
 *   <li>同一时刻护齿（生命 &lt; 50% 时攻击 +4）、肾上腺素（+8）、
 *       破损金币袋等「半血类」筹码也一并生效 —— 这是「视为」二字的应有之义。</li>
 * </ul>
 *
 * <p>⚠ 若将来用户裁定「覆盖只作用于吸血鬼自己的被动」，改动点只有一处：
 * 让 {@code ChipAbilities#belowHalfHp} 转调 {@link #belowHalfHp}（原始判定）而不是
 * {@link #belowHalfHpOrForced}（含覆盖）。本类的两个方法已经把两条路分开留好。</p>
 *
 * <h2>为什么覆盖状态存玩家 NBT 而不是 MobEffect</h2>
 *
 * <p>MobEffect 在星斗场里会被 {@code ArenaFreeze#onEffectExpired} 拦截到期、
 * 把时长顶到 400 tick（{@code ArenaEffects#hold}）—— 那是为「战斗中药水不该掉」设计的，
 * 但会让「覆盖持续 90 秒」这个时长语义在决斗中失真（90s 变 20s 且反复续期）。
 * 存 gameTime 到期时刻没有这个副作用，也不占效果栏。</p>
 *
 * <h2>「半血」的口径</h2>
 *
 * <p>与迁移前<b>完全一致</b>（原 {@code ChipAbilities#belowHalfHp} 的逐字搬移）：</p>
 *
 * <ul>
 *   <li>决斗中优先读 {@link ArenaStats} 的虚拟快照 —— 那才是本场结算真正认的那份；</li>
 *   <li>没有快照（不在决斗里）才读实体血量。</li>
 * </ul>
 *
 * <p>为什么要优先虚拟快照：{@code ArenaBattle} 的结算读的是进场快照 + 落地后刷新值，
 * 若这里直接读实体血量，会出现「服务端按 6/20 判半血、界面显示 11/20」的判定漂移。</p>
 */
public final class CombatConditions {

    /**
     * 「视为半血」的到期 gameTime 的玩家 NBT 键。
     *
     * <p>写 0 / 删键 = 没有覆盖。存<b>到期时刻</b>而不是剩余 tick：
     * 剩余量每 tick 都要减，到期时刻只写一次，读取时比一次大小即可
     * （与 {@code RoleSkills.KEY_CD} / {@code ChipAbilities.KEY_NO_COUNTER_UNTIL} 同款）。</p>
     */
    public static final String KEY_FORCED_BELOW_HALF_UNTIL = "dice_game_forced_below_half_until";

    private CombatConditions() {
    }

    // ------------------------------------------------------------------
    // 原始判定
    // ------------------------------------------------------------------

    /**
     * 生命是否 &lt; 50%（<b>原始判定</b>，不看「视为半血」覆盖）。
     *
     * <p>决斗中优先看 {@link ArenaStats} 的虚拟快照，避免结算前血量已被写实。</p>
     *
     * <p>严格小于：{@code hp * 2 < maxHp}。所以 10/20（正好 50%）<b>不算</b>半血，
     * 9/20 才算 —— 与文案「低于 50%」的字面一致。</p>
     */
    public static boolean belowHalfHp(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        ArenaStats.Vitals vitals = ArenaStats.get(player);
        if (vitals != null && vitals.maxHp > 0) {
            return vitals.hp * 2 < vitals.maxHp;
        }
        return player.getHealth() * 2.0F < player.getMaxHealth();
    }

    // ------------------------------------------------------------------
    // 「视为半血」覆盖
    // ------------------------------------------------------------------

    /**
     * 此刻是否处于「视为半血」状态（{@link #KEY_FORCED_BELOW_HALF_UNTIL} 未到期）。
     *
     * <p>只读到期末尾，不判角色 —— 角色归属由写入方（吸血鬼潜能）自己负责。</p>
     */
    public static boolean isForcedBelowHalf(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        long until = player.getPersistentData().getLong(KEY_FORCED_BELOW_HALF_UNTIL);
        return until > 0L && player.level().getGameTime() < until;
    }

    /**
     * 半血判定 + 「视为半血」覆盖（<b>筹码与技能卡共用的那个</b>）。
     *
     * @return true = 原始血量 &lt; 50% <b>或</b> 处于「视为半血」状态
     */
    public static boolean belowHalfHpOrForced(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        return belowHalfHp(player) || isForcedBelowHalf(player);
    }

    /**
     * 打开「视为半血」覆盖，持续 {@code ticks} tick。
     *
     * <p>重复调用是<b>覆盖</b>而不是叠加：后一次会重新计满
     * （技能不可能比它的持续时间更长，叠加没有语义）。</p>
     *
     * @param ticks 持续 tick 数；&le; 0 时等价于 {@link #clearForced}
     */
    public static void forceBelowHalf(ServerPlayer player, int ticks) {
        if (player == null) {
            return;
        }
        if (ticks <= 0) {
            clearForced(player);
            return;
        }
        long until = player.level().getGameTime() + ticks;
        player.getPersistentData().putLong(KEY_FORCED_BELOW_HALF_UNTIL, until);
    }

    /** 关掉「视为半血」覆盖（写 0 = 删键）。 */
    public static void clearForced(ServerPlayer player) {
        if (player == null) {
            return;
        }
        player.getPersistentData().remove(KEY_FORCED_BELOW_HALF_UNTIL);
    }
}
