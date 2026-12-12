package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ChipTechWheel;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleBonuses;
import com.besson.dice_game.data.RoleSeals;
import com.besson.dice_game.data.RoleState;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * role_15 清扫机器人：三层技能全实装（2026-11-18）。
 *
 * <h2>文案（{@code 角色升级文案.txt:153-156}，<b>以文件为准</b>）</h2>
 *
 * <pre>
 * 清扫机器人：
 * 主动：获得50s的迅捷2，护甲值临时-3。
 * 被动：骰点触发地块"疾行格"时重置主动技能冷却。
 * 潜能激发：每跑130米，攻击力和护甲交替永久+1（数据记录到技能卡）。
 * </pre>
 *
 * <h2>⚠ lang 与文件的差异（被动 / 潜能对调，本实装以文件为准并已改 lang）</h2>
 *
 * <table border="1">
 *   <caption>差异</caption>
 *   <tr><th>项</th><th>lang（旧，对调了）</th><th>文件（以此为准）</th></tr>
 *   <tr><td>被动</td><td>「每跑130格，攻击力和护甲交替永久+1」</td>
 *       <td>「骰点触发地块<b>疾行格</b>时重置主动技能冷却」</td></tr>
 *   <tr><td>潜能</td><td>「骰点触发地块疾行格时重置主动冷却」</td>
 *       <td>「<b>每跑130米</b>，攻击力和护甲交替永久+1（数据记录到技能卡）」</td></tr>
 * </table>
 *
 * <h2>三层拆解</h2>
 * <table border="1">
 *   <caption>技能层与落点</caption>
 *   <tr><th>层</th><th>效果</th><th>实现落点</th></tr>
 *   <tr><td>主动</td><td>50s 迅捷 II + 护甲临时 -3</td>
 *       <td>{@link #onActive}：{@link MobEffects#MOVEMENT_SPEED} amplifier 1（= II）1000 tick；
 *           护甲用 {@link Attributes#ARMOR} 上的 <b>{@code ADD_VALUE -3} 属性修饰符</b>，
 *           到期由 {@link #onServerTick} 惰性摘除（见「护甲临时 -3 的到期」）。</td></tr>
 *   <tr><td>被动</td><td>骰点踩到疾行格（{@code TileEffect.HASTE}）→ 重置主动冷却</td>
 *       <td>{@link #onHasteTile}，由 {@code tile/TileEffects#apply} 在 HASTE 结算时回调。</td></tr>
 *   <tr><td>潜能</td><td>每跑 130 米 → 攻击力 / 护甲交替永久 +1（数据记技能卡）</td>
 *       <td>{@link #tickPotential}（{@link PlayerTickEvent.Post} 驱动，读疾跑里程），
 *           累计步数存 {@link RoleSeals}（跟随技能卡）；实际加成由 {@link RoleBonuses#refresh}
 *           挂到 {@code ATTACK_DAMAGE} / {@code ARMOR} 上。</td></tr>
 * </table>
 *
 * <h2>★ 护甲临时 -3 的到期怎么摘</h2>
 *
 * <p>迅捷用 {@link MobEffectInstance}，50s 自动到期，不需要自己管。护甲减益原版没有对应
 * MobEffect，所以<b>不能</b>靠 MobEffect 自动到期。这里用「<b>属性修饰符 + 惰性定时摘除</b>」：</p>
 *
 * <ol>
 *   <li>开主动时给 {@code ARMOR} 挂一个固定 id（{@link #ID_TEMP_ARMOR}）的
 *       {@code ADD_VALUE -3} <b>transient</b> 修饰符；重复开启先摘旧再挂新（幂等，不叠加）；</li>
 *   <li>把到期时刻写进 persistentData（{@link #KEY_ARMOR_UNTIL}）；</li>
 *   <li>{@link #onServerTick} 每 tick 只对「有该键且已到期」的玩家摘除——与
 *       {@code QueenTempChip} 同一套惰性清理口径，不额外维护集合。</li>
 * </ol>
 *
 * <p>用 transient 而非 permanent：这是限时减益，不该进存档；死亡 / 换维度时 transient 会掉，
 * 但 50s 内到期检查每 tick 都重判一次（掉线再上线若已过期也会被清掉），不会残留。</p>
 *
 * <h2>★ 「跑 130 米」怎么统计</h2>
 *
 * <p>复用 {@link ChipTechWheel#totalCentimeters}（原版统计 {@code Stats.SPRINT_ONE_CM}，疾跑里程/厘米）。
 * 理由与 {@code ChipTechWheel} 类注释一致：这条统计由原版在「疾跑 + 在地面」时累加，
 * 天然区分走 / 跑 / 传送 / 换维度——正是文案「跑」的口径，也避免了自算位移要处理传送、换维度、
 * 死亡清锚点等一堆边界。与「发电跑轮」筹码同一数据源，全项目只有一个「奔跑里程」口径。</p>
 *
 * <p><b>快照语义</b>：{@code getValue} 是<b>累计总里程</b>，所以要存「上次结算到的厘米数」快照
 * （{@link #KEY_LAST_CM}）。<b>潜能未突破的玩家不结算、且每 tick 把快照对齐到当前总里程</b>
 * —— 这样突破之后的里程从 0 开始算，不会把突破前跑的里程追溯兑现（与跑轮「首次装备不追溯」同口径）。</p>
 *
 * <h2>★ 「交替加攻 / 甲」的计数器</h2>
 *
 * <p>累计「已发放的 130 米步数」存技能卡（{@link #KEY_SWEEP_STEPS}，跟随技能卡）。
 * 第 1/3/5… 步（奇数）加攻击，第 2/4/6… 步（偶数）加护甲。累计攻击增量
 * （{@link #KEY_SWEEP_ATK}）与护甲增量（{@link #KEY_SWEEP_ARMOR}）也分别存技能卡，
 * 由 {@link RoleBonuses#refresh} 挂到 {@code ATTACK_DAMAGE} / {@code ARMOR}（卸卡摘除）。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class SweeperSkillAdapter implements RoleSkill {

    /** 清扫机器人在 {@code RoleCards.NAMES} 里的编号（<b>1 起算</b>）。 */
    public static final int ROLE_SWEEPER = 15;

    /** 主动持续时间（秒）：50s。 */
    public static final int ACTIVE_SECONDS = 50;

    /** 主动移速临时增益量（+0.03，ADD_VALUE）。 */
    public static final double TEMP_SPEED_DELTA = 0.03D;

    /** 主动护甲临时减益量（-3，ADD_VALUE）。 */
    public static final double TEMP_ARMOR_DELTA = -3.0D;

    /** 主动地块骰点数临时加成（+3）。 */
    public static final int TEMP_DICE_BONUS = 3;

    /** 潜能：每跑这么多米发一次（文案「每跑130米」）。 */
    public static final int METERS_PER_STEP = 130;

    /** 每步换算成厘米（原版统计单位是厘米）。 */
    private static final int CMS_PER_STEP = METERS_PER_STEP * 100;

    /** 被动：踩到疾行格时主动技能冷却减少量（用户 2026-11-23：-60s = 1200 tick）。 */
    public static final long HASTE_CD_CUT_TICKS = 60L * 20L;

    // ---- persistentData 键（跟玩家走，只用于「跑米快照」和「护甲到期」这类运行时状态）----
    /** 已结算到的原版疾跑总里程（厘米）。 */
    private static final String KEY_LAST_CM = "dice_game_sweeper_last_cm";
    /** 主动临时效果（移速 +0.03 / 护甲 -3 / 地块骰点 +3）的到期 gameTime（0 = 无）。 */
    private static final String KEY_ACTIVE_UNTIL = "dice_game_sweeper_active_until";
    /** 旧版护甲临时 -3 的到期键（仅保留用于兼容清理旧存档）。 */
    private static final String KEY_ARMOR_UNTIL = "dice_game_sweeper_armor_until";

    /** 空闲自停：没有任何玩家处于清扫主动 50s 窗口时连 tick 回调都直接 return。 */
    private static final com.besson.dice_game.util.TickGate ACTIVE_GATE =
            new com.besson.dice_game.util.TickGate("sweeper-active-expiry");

    // ---- 技能卡印记键（跟技能卡走，data 记录到技能卡）----
    /** 潜能：已发放的 130 米步数（每次 +1，奇→攻 偶→甲）。 */
    public static final String KEY_SWEEP_STEPS = "sweeper_steps";
    /** 潜能：累计攻击力永久加成。 */
    public static final String KEY_SWEEP_ATK = "sweeper_atk";
    /** 潜能：累计护甲永久加成。 */
    public static final String KEY_SWEEP_ARMOR = "sweeper_armor";

    /** 移速临时增益的属性修饰符 id（每次挂之前先按 id 摘，幂等）。 */
    private static final ResourceLocation ID_TEMP_SPEED =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "sweeper_temp_speed");

    /** 护甲临时减益的属性修饰符 id（每次挂之前先按 id 摘，幂等）。 */
    private static final ResourceLocation ID_TEMP_ARMOR =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "sweeper_temp_armor");

    // ==================================================================
    // 主动：50s 移速 +0.03、护甲 -3、地块骰点数 +3
    // ==================================================================

    @Override
    public boolean onActive(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        int ticks = ACTIVE_SECONDS * 20;
        long now = currentGameTime(player);

        // ① 移速 +0.03（ADD_VALUE）、护甲 -3（ADD_VALUE）、地块骰点数 +3，共用 50s 到期键
        applyTempBuffs(player, now + ticks);

        // ② 筹码「释放技能」阶段（排在 startCooldown 之前）。
        ChipEngine.dispatchSkillCast(player, null);

        // ③ 生效 → 写主动冷却（清扫机器人 150s → Skills.cooldownOf(15) = 150）。
        int cd = Math.max(1, Skills.cooldownOf(ROLE_SWEEPER));
        RoleSkills.startCooldown(player, cd * 20, cd * 20);

        DiceGameMod.LOGGER.info("[技能] 清扫机器人 {} 主动：移速 +{}、护甲 {}、地块骰点 +{}（{}s，冷却 {}s）",
                player.getName().getString(), TEMP_SPEED_DELTA, (int) TEMP_ARMOR_DELTA,
                TEMP_DICE_BONUS, ACTIVE_SECONDS, cd);
        return true;
    }

    /** 统一取主世界 gameTime 作为到期判定时钟。 */
    private static long currentGameTime(ServerPlayer player) {
        var server = player.getServer();
        return server != null ? server.overworld().getGameTime() : player.level().getGameTime();
    }

    /** 仅挂上移速 +0.03 与护甲 -3 两条 transient 修饰符（幂等）。 */
    private static void applyTempModifiersOnly(ServerPlayer player) {
        AttributeInstance speedInst = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speedInst != null) {
            speedInst.removeModifier(ID_TEMP_SPEED);
            speedInst.addTransientModifier(new AttributeModifier(
                    ID_TEMP_SPEED, TEMP_SPEED_DELTA, AttributeModifier.Operation.ADD_VALUE));
        }
        AttributeInstance armorInst = player.getAttribute(Attributes.ARMOR);
        if (armorInst != null) {
            armorInst.removeModifier(ID_TEMP_ARMOR);
            armorInst.addTransientModifier(new AttributeModifier(
                    ID_TEMP_ARMOR, TEMP_ARMOR_DELTA, AttributeModifier.Operation.ADD_VALUE));
        }
    }

    /** 给玩家挂主动临时三件套（先摘旧再挂新，幂等），并记录到期时刻。 */
    private static void applyTempBuffs(ServerPlayer player, long until) {
        applyTempModifiersOnly(player);
        var data = player.getPersistentData();
        data.putLong(KEY_ACTIVE_UNTIL, until);
        data.remove(KEY_ARMOR_UNTIL);
        // 有活来了：把到期检查闸门叫醒
        ACTIVE_GATE.arm();
    }

    /**
     * 摘掉清扫机器人主动临时效果（移速 +0.03、护甲 -3 与地块骰点 +3 到期键）。
     * 幂等：未生效时调用也安全；可供 {@code RoleEquip.unequip}、死亡及到期清理共用。
     */
    public static void clearTempBuffs(ServerPlayer player) {
        if (player == null) {
            return;
        }
        AttributeInstance speedInst = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speedInst != null) {
            speedInst.removeModifier(ID_TEMP_SPEED);
        }
        AttributeInstance armorInst = player.getAttribute(Attributes.ARMOR);
        if (armorInst != null) {
            armorInst.removeModifier(ID_TEMP_ARMOR);
        }
        var data = player.getPersistentData();
        data.remove(KEY_ACTIVE_UNTIL);
        data.remove(KEY_ARMOR_UNTIL);
    }

    /**
     * 当前清扫机器人主动提供的地块骰点数加成（50s 窗口内返回 +3，否则返回 0）。
     * 由 {@code dice/DiceItem#performRoll} 在普通掷骰（非定骰）分支调用。
     */
    public static int activeDiceBonus(ServerPlayer player) {
        if (player == null) {
            return 0;
        }
        long until = player.getPersistentData().getLong(KEY_ACTIVE_UNTIL);
        if (until > 0L && currentGameTime(player) < until) {
            return TEMP_DICE_BONUS;
        }
        return 0;
    }

    // ==================================================================
    // 被动：骰点踩到疾行格 → 重置主动技能冷却
    //     由 tile/TileEffects#apply 在 HASTE 结算时回调
    // ==================================================================

    /**
     * 玩家骰点踩到「疾行格」（{@code TileEffect.HASTE}）时调用 —— <b>由
     * {@code tile/TileEffects#apply} 在 HASTE 地块真正执行时回调</b>。
     *
     * <p>★ 2026-11-23 用户要求：由「重置主动冷却」改为「<b>主动技能冷却 -60s</b>」
     * （剩余不足 60s 则直接归 0）。实现复用项目现有的减 CD 写法
     * （史莱姆 / 青春少女 / 暗影猎手同一口径：直接改玩家 NBT 的 {@code dice_game_skill_cd}
     * 到期 gameTime + {@code RoleSkills.push} 推客户端表盘）。</p>
     *
     * <p>只处理「当前装备的是清扫机器人」的玩家；其它角色直接返回。</p>
     */
    public static void onHasteTile(ServerPlayer player) {
        if (!isSweeper(player)) {
            return;
        }
        // 主动本来没在冷却 → 减冷却无意义，跳过（不无谓推包）。
        if (!RoleSkills.isCooling(player)) {
            return;
        }
        long now = player.level().getGameTime();
        var data = player.getPersistentData();
        long due = data.getLong("dice_game_skill_cd");
        long newDue = Math.max(now, due - HASTE_CD_CUT_TICKS);   // 不早于现在（剩余不足 60s → 归 0）
        data.putLong("dice_game_skill_cd", newDue);
        RoleSkills.push(player);   // 同步客户端表盘
        DiceGameMod.LOGGER.info("[技能] 清扫机器人 {} 被动：踩到疾行格 → 主动冷却 -{}s（{} → {}）",
                player.getName().getString(), HASTE_CD_CUT_TICKS / 20, due, newDue);
    }

    // ==================================================================
    // 潜能：每跑 130 米 → 攻击力 / 护甲交替永久 +1（数据记技能卡）
    // ==================================================================

    /**
     * 每 tick 结算一次跑米（{@link PlayerTickEvent.Post}）。
     *
     * <p><b>只有潜能已突破的清扫机器人才结算</b>；未突破 / 非清扫机器人的玩家把快照对齐到当前
     * 总里程（不追溯）。到阈值后按步数奇偶交替给攻 / 甲。</p>
     */
    public static void tickPotential(ServerPlayer player) {
        if (!isSweeper(player)) {
            return;
        }
        int nowCm = ChipTechWheel.totalCentimeters(player);
        var data = player.getPersistentData();
        // 潜能未突破：只对齐快照，不累计、不发奖励（突破后从 0 开始算）。
        if (!RoleState.potential(player)) {
            if (data.getInt(KEY_LAST_CM) != nowCm) {
                data.putInt(KEY_LAST_CM, nowCm);   // 值变了才写，避免每 tick 重复写同值
            }
            return;
        }
        int lastCm = data.getInt(KEY_LAST_CM);
        if (nowCm < lastCm) {
            // 统计被外部重置（/stat set 等）：拉回快照，不倒扣
            data.putInt(KEY_LAST_CM, nowCm);
            return;
        }
        int delta = nowCm - lastCm;
        if (delta < CMS_PER_STEP) {
            return;
        }
        int steps = delta / CMS_PER_STEP;
        data.putInt(KEY_LAST_CM, lastCm + steps * CMS_PER_STEP);
        for (int i = 0; i < steps; i++) {
            grantAlternatingStep(player);
        }
    }

    /**
     * 发放一步（跑满 130 米一次的奖励）：奇数步加攻击、偶数步加护甲。
     *
     * <p>步数与累计攻 / 甲全部存技能卡（{@link RoleSeals}），再 {@link RoleBonuses#refresh}
     * 把累计值挂到属性修饰符上。</p>
     */
    private static void grantAlternatingStep(ServerPlayer player) {
        int steps = RoleSeals.add(player, KEY_SWEEP_STEPS, 1, Integer.MAX_VALUE);
        boolean odd = (steps % 2) == 1;
        if (odd) {
            RoleSeals.add(player, KEY_SWEEP_ATK, 1, Integer.MAX_VALUE);
        } else {
            RoleSeals.add(player, KEY_SWEEP_ARMOR, 1, Integer.MAX_VALUE);
        }
        RoleBonuses.refresh(player);
        DiceGameMod.LOGGER.info("[技能] 清扫机器人 {} 潜能：跑满 {} 米第 {} 步 → {}+1（累计 攻 {} / 甲 {}）",
                player.getName().getString(), METERS_PER_STEP, steps,
                odd ? "攻击力" : "护甲值",
                RoleSeals.get(player, KEY_SWEEP_ATK), RoleSeals.get(player, KEY_SWEEP_ARMOR));
    }

    // ==================================================================
    // 读取点：潜能累计加成（RoleBonuses#refresh 调用）
    // ==================================================================

    /** 潜能累计攻击力加成（非清扫机器人恒 0）。 */
    public static int permanentAttackBonus(ServerPlayer player) {
        if (!isSweeper(player)) {
            return 0;
        }
        return RoleSeals.get(player, KEY_SWEEP_ATK);
    }

    /** 潜能累计护甲加成（非清扫机器人恒 0）。 */
    public static int permanentArmorBonus(ServerPlayer player) {
        if (!isSweeper(player)) {
            return 0;
        }
        return RoleSeals.get(player, KEY_SWEEP_ARMOR);
    }

    /** 当前装备的是不是清扫机器人（role_15）的技能卡。 */
    public static boolean isSweeper(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_SWEEPER;
    }

    // ==================================================================
    // 事件接线
    // ==================================================================

    /** 每 tick：跑米结算（仅潜能已突破的清扫机器人真正累计，其余只对齐快照）。 */
    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            tickPotential(player);
        }
    }

    /** 每 tick：清扫主动临时效果到期惰性摘除（只对「有到期键」的玩家动作）。 */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (ACTIVE_GATE.asleep()) {
            return;
        }
        long now = event.getServer().overworld().getGameTime();
        boolean hasActive = false;
        for (ServerPlayer p : event.getServer().getPlayerList().getPlayers()) {
            var data = p.getPersistentData();
            long until = data.getLong(KEY_ACTIVE_UNTIL);
            long legacyUntil = data.getLong(KEY_ARMOR_UNTIL);
            if (until != 0L) {
                if (now >= until) {
                    clearTempBuffs(p);
                    DiceGameMod.LOGGER.info("[技能] 清扫机器人 {} 主动临时效果已到期摘除",
                            p.getName().getString());
                } else {
                    hasActive = true;
                }
            } else if (legacyUntil != 0L) {
                if (now >= legacyUntil) {
                    clearTempBuffs(p);
                    DiceGameMod.LOGGER.info("[技能] 清扫机器人 {} 旧版护甲临时 -3 已到期摘除",
                            p.getName().getString());
                } else {
                    hasActive = true;
                }
            }
        }
        ACTIVE_GATE.finish(hasActive);
    }

    /** 登录时若处于未过期窗口则补挂 transient 修饰符并唤醒闸门；已过期或旧键残留则立即清理。 */
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) {
            return;
        }
        var data = p.getPersistentData();
        long now = currentGameTime(p);
        long until = data.getLong(KEY_ACTIVE_UNTIL);
        if (until != 0L) {
            if (now >= until) {
                clearTempBuffs(p);
            } else {
                applyTempModifiersOnly(p);
                ACTIVE_GATE.arm();
            }
            return;
        }
        if (data.getLong(KEY_ARMOR_UNTIL) != 0L) {
            clearTempBuffs(p);
        }
    }

    /** 换维度时若仍处于未过期窗口则补挂 transient 修饰符并唤醒闸门；已过期则立即清理。 */
    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) {
            return;
        }
        long until = p.getPersistentData().getLong(KEY_ACTIVE_UNTIL);
        if (until != 0L) {
            if (currentGameTime(p) >= until) {
                clearTempBuffs(p);
            } else {
                applyTempModifiersOnly(p);
                ACTIVE_GATE.arm();
            }
        }
    }

    /** 死亡时同步清除清扫主动临时三件套，防止 transient 属性已失而 NBT 骰点加成残留。 */
    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            var data = p.getPersistentData();
            if (data.getLong(KEY_ACTIVE_UNTIL) != 0L || data.getLong(KEY_ARMOR_UNTIL) != 0L) {
                clearTempBuffs(p);
            }
        }
    }
}
