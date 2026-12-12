package com.besson.dice_game.data.role;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.CardDefs;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.chip.layer.ChipLayerSync;
import com.besson.dice_game.combat.ArenaDamage;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.combat.TargetSessions;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleSeals;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.util.Notify;
import com.besson.dice_game.net.NoticePayload;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * role_13 太刀侍卫：<b>三层技能全实装</b>（2026-11-17，阶段一 + 阶段二）。
 *
 * <h2>文案（{@code 角色升级文案.txt:174-176}，以此为准）</h2>
 *
 * <pre>
 * 太刀侍卫：
 * 主动：在接下来1.5秒静止，期间受到任意有来源的伤害后抵消此次伤害并立刻瞬移至该目标
 *      （最大距离12米）背后（若时间结束未触发则直接进入技能冷却，此次冷却时间为30s），
 *      造成当前攻击力的星斗伤害并跃起（高度为目标碰撞箱高度的3倍），
 *      随后在落地前造成的第一次伤害类型变为星斗伤害并额外增加1~20
 *      （此范围受被动层数影响：若为0层，则为1-10，若为1-2层，则为1-20，若为3，则为10-20）。
 *      若开启技能时被动层数为3，则开启技能后消耗2层数，获得一张"居合斩"。若未满3层，则获得1层。
 * 被动：星斗场内造成伤害、闪避成功或开启主动技能造成伤害时获得1层数，上限3层。
 *      每层使攻击力+1，3层时额外增加2攻击力（数据记在技能卡）
 * </pre>
 *
 * <p><b>⚠ 静止时长：以文件为准 1.5 秒</b>（{@code lang} 的 skill.1 写的是 0.8 秒，是错的，
 * 本实装按用户指令取 1.5 秒）。</p>
 *
 * <h2>★ 设计冲突：决斗中禁技能 vs 主动是「受击反击」</h2>
 *
 * <p>{@link RoleSkills#use} 全局拦截「决斗中禁止一切技能」。但太刀侍卫的主动本质是
 * <b>受击反击</b>——只在挨打时才有意义，而「挨打」在星斗场决斗里才是常态。
 * 这是一个真实的设计冲突，详细裁定见开发日志与提交报告。
 * <b>本实装的处理</b>：遵守全局规则（决斗中{@literal T}键被 {@code RoleSkills.use} 拦掉，
 * 主动无法在决斗中开启），并在报告里明确标注，交用户裁定是否要特批「太刀侍卫主动在决斗中可用」。</p>
 *
 * <h2>★ 阶段一：被动层数（本类 + {@code ArenaDamage} / {@code ArenaBattle} 接线）</h2>
 *
 * <ul>
 *   <li><b>层数存储</b>：{@link RoleSeals#KEY_TACHI_LAYERS}（跟随技能卡），
 *       普通上限 3（{@link #layerCap}），潜能突破后取消上限，
 *       物理上限 {@link RoleSeals#MAX_LAYERS}。</li>
 *   <li><b>+1 触发点</b>：
 *     <ul>
 *       <li>「星斗场内造成伤害」→ {@link com.besson.dice_game.combat.ArenaDamage#apply}
 *           在「造成者装备 role_13 且确实造成了伤害」时回调 {@link #onStarlightDamage}；</li>
 *       <li>「闪避成功」→ {@link com.besson.dice_game.combat.ArenaBattle#judge} 判定
 *           {@code dodged==true} 且守方是 role_13 时回调 {@link #onDodgeSuccess}；</li>
 *       <li>「开启主动技能造成伤害」→ 主动命中的那一下本身就是星斗伤害，走
 *           {@code ArenaDamage#apply} 已经会 +1；这里不重复加。</li>
 *     </ul>
 *   </li>
 *   <li><b>攻击力 +1/层，满 3 层再 +2</b>（潜能后层数无上限、每层 +1、不再有「满 3 再 +2」的封顶，
 *       见 {@link #attackBonus}）→ 挂到 {@code ATTACK_DAMAGE} 属性修饰符，
 *       刷新点 {@link com.besson.dice_game.data.RoleBonuses#refresh}。</li>
 * </ul>
 *
 * <h2>★ 阶段二：主动反击</h2>
 *
 * <p>状态机（服务端 {@link ServerPlayer#getPersistentData()} 记到期 gameTime）：</p>
 * <ol>
 *   <li>{@link #onActive}：写「静止窗口」= now + 1.5s（30 tick），
 *       不立刻进冷却（要等触发 / 超时才进冷却）。清掉上一次的残留。</li>
 *   <li>窗口内每次 {@link #onIncomingDamage}（{@code LivingDamageEvent.Pre} 回调）：
 *       若有来源 → <b>抵消</b>（{@code setNewDamage(0)}），关闭窗口，<b>开始冲刺</b>至攻击者背后
 *       （纯水平，不跃起），并写主动冷却 30s。冲刺<b>到达背后点</b>时才：
 *       造成「当前攻击力」星斗伤害 → 跃起 → 登记「落地前首伤转化」。</li>
 *   <li>窗口到期且未触发 → 每 tick 扫描（{@link #onServerTick}）关闭窗口并写主动冷却 30s。</li>
 * </ol>
 *
 * <p><b>静止怎么实现</b>：窗口内每 tick 把玩家 {@code deltaMovement} 清零（服务端权威）；
 * 这是项目里「软定身」的口径（不锁客户端输入、不挂极慢 MobEffect，避免掉线/HUD 堆图标）。</p>
 *
 * <p><b>落地前首伤转化怎么挂起</b>：窗口触发后写一个「挂起的伤害修改」状态
 * （{@link #KEY_PENDING_UNTIL} 到期 + {@link #KEY_PENDING_EXTRA} 额外值 + {@link #KEY_PENDING_DONE} 一次性标记），
 * 在 {@link com.besson.dice_game.combat.ArenaDamage#apply} 的「造成者=太刀」时读出，
 * 把额外 1~20 叠到本次伤害、并把类型强制为星斗（本出口本来就是星斗伤害）。
 * 「落地前」用「跃起后到落地」的时间窗近似：跃起时登记，落地（或 60 tick 上限）前有效，首次造成伤害即消费。</p>
 *
 * <p>完整的设计取舍与「为什么这么做」见开发日志 {@code 技能卡实装记录.md} 的 role_13 小节。</p>
 */
public final class TachiGuardSkillAdapter implements RoleSkill {

    /** 太刀侍卫在 {@code RoleCards.NAMES} 里的编号（1 起算）= role_13 → index 12。 */
    public static final int ROLE_TACHI_GUARD = RoleSeals.ROLE_TACHI_GUARD;

    /** 静止窗口时长（tick）。文案 1.5 秒 = 30 tick。 */
    public static final int STILL_TICKS = 30;

    /** 主动触发/超时后的冷却（秒）。文案「此次冷却时间为30s」。 */
    public static final int TRIGGER_COOLDOWN_SECONDS = 30;

    /** 瞬移最大距离（米）。文案「最大距离12米」。冲刺冲程按此封顶。 */
    public static final double MAX_BLINK_DISTANCE = 12.0D;

    /**
     * 冲刺水平速度（格/tick）。参考 {@code GunsmithBreak#DASH_SPEED}（1.9），取 1.9。
     * 用户口径「先给个合理值 1.5~2.0，可调」，这里取上限附近，冲过去更有手感。
     *
     * <p><b>★ 2026-11-17 修复</b>：原实现按距离缩（{@code clamp(horizDist,0.6,1.9)}），
     * 近距离时只有 0.6/tick，刚起步就撞上攻击者碰撞箱被卡住，表现为「朝目标原地跃起」。
     * 现在<b>固定</b>用此值，不再按距离缩——配合 {@link #DASH_NO_PHYSICS} 穿身而过。</p>
     */
    public static final double DASH_SPEED = 1.9D;

    /**
     * 「背后点」相对攻击者的退后距离（格）。
     *
     * <p><b>★ 2026-11-17 修复</b>：原为 1.0 格。攻击者碰撞箱半宽约 0.3，玩家碰撞箱半宽约 0.3，
     * 迭加后 1 格退后仍贴在攻击者身上 → 冲过去被卡在攻击者身上。加大到 1.8 格脱离碰撞箱。</p>
     *
     * <p><b>★ 2026-11-18 用户反馈「背后位置太远，要靠近目标」</b>：1.8 格观感偏远，用户依次裁定缩到 1.3 格、再缩到 0.8 格；</p>
     * 双方碰撞箱半宽叠加约 0.6 最小，0.8 留有余量（不会贴脸穿模）；且冲刺期间 {@code noPhysics=true}
     * 即使个别重叠也会穿过去、不会卡位。取 0.8 = 近战贴身但不穿进模型的折中值。</p>
     */
    public static final double BEHIND_DISTANCE = 0.8D;

    /**
     * 冲刺最大时长（tick）。到时无论是否到达都恢复物理 + 清状态（兜底，防永久穿墙）。
     * 约 0.75 秒；1.9/tick × 15 ≈ 28 格，足够走完 12 米封顶 + 退后距离。
     */
    public static final int DASH_TIMEOUT_TICKS = 15;

    /** 到达背后点的判定阈值（格，水平距离）。小于它即视为「已冲到」，清水平动量。 */
    public static final double DASH_ARRIVE_DIST = 0.6D;

    /**
     * 冲刺期间是否关闭碰撞（{@code player.noPhysics}）。
     * <b>★ 2026-11-17 修复</b>：用户口径「冲刺期间无碰撞箱来避免被卡位」。
     * 冲刺开始置 {@code true}，到达 / 超时 / 下线 / 死亡一律恢复 {@code false}。
     */
    public static final boolean DASH_NO_PHYSICS = true;

    /**
     * 冲刺期间是否沿途撒烟雾粒子（视觉，参考铁魔法「传送到目标视线背后并留下烟雾」）。
     * 里程碑 4（可选）：默认开启。
     */
    public static final boolean DASH_SMOKE = true;

    /**
     * 进行中的冲刺状态：玩家 UUID → 状态。
     *
     * <p>用静态 {@link ConcurrentHashMap} 而非 NBT：冲刺是每 tick 推进的短生命周期瞬态，
     * 放在服务端内存里推进最直接（与 {@code GunsmithBreak#ACTIVE} 同口径）。
     * 防泄漏：{@link #tick} 每 tick 兜底清理「已不在冲刺时间窗内 / 已死 / 已下线 / 超时」的条目。</p>
     */
    private static final Map<UUID, DashState> DASHING = new ConcurrentHashMap<>();

    /** 一次冲刺的瞬态状态（仅存 UUID，避免对 Entity 的强引用泄漏）。 */
    private static final class DashState {
        /** 目标背后安全落点（世界坐标，含 Y）。 */
        final Vec3 behind;
        /** 起冲前玩家的安全原位（落地遇阻时的最终兜底）。 */
        final Vec3 safeOrigin;
        /** 起冲所在维度（换维时立即失效）。 */
        final ResourceKey<Level> dimension;
        /** 起冲 gameTime。 */
        final long startTick;
        /** 到期 gameTime（兜底恢复物理）。 */
        final long expireTick;
        /**
         * 跃起垂直速度（触发时按「目标碰撞箱高度 × 3」算好存进来；
         * 冲刺开始<b>不</b>用它，到达背后点时才 {@code setDeltaMovement(0, jumpVel, 0)}）。
         */
        final double jumpVel;
        /** 攻击者 UUID（到达时按当前维度重新解析；中途失效则跳过伤害）。 */
        final UUID causerUuid;
        /** 是否已到达并发过「落地」处理（防重复）。 */
        boolean arrived;

        DashState(Vec3 behind, Vec3 safeOrigin, ResourceKey<Level> dimension,
                  long startTick, long expireTick, double jumpVel, UUID causerUuid) {
            this.behind = behind;
            this.safeOrigin = safeOrigin;
            this.dimension = dimension;
            this.startTick = startTick;
            this.expireTick = expireTick;
            this.jumpVel = jumpVel;
            this.causerUuid = causerUuid;
        }
    }

    /** 「居合斩」效果牌 id（{@code item.dice_game.attack_extreme}）。 */
    public static final String IAI_CARD = CardDefs.NS + "attack_extreme";

    // ---- 玩家 NBT 键 ----
    /** 静止窗口到期 gameTime（>now 表示处于窗口内）。 */
    private static final String KEY_WINDOW_UNTIL = "dice_game_tachi_window_until";
    /** 「落地前首伤转化」到期 gameTime（跃起后到落地前的窗口）。 */
    private static final String KEY_PENDING_UNTIL = "dice_game_tachi_pending_until";
    /** 挂起的额外伤害（1~20）。 */
    private static final String KEY_PENDING_EXTRA = "dice_game_tachi_pending_extra";
    /** 挂起状态是否还在（一次性，消费即清除）。 */
    private static final String KEY_PENDING_DONE = "dice_game_tachi_pending_done";

    /**
     * ★ 2026-11-23 用户要求：<b>未突破潜能</b>时的主动效果 ——
     * 「选择 <b>8 米内</b>的一个生物，造成 <b>2 星斗伤害</b>」。
     *
     * <p>走 {@link TargetSessions} 三视图选择器（source = {@code "role:13"}），
     * 选完在回调里结算；冷却只在真正结算后写（§162）。突破潜能后不走这里，
     * 仍是原主动（1.5s 格挡 → 冲刺到背后 → 攻击力星斗伤害 → 跃起 → 首伤 +1~20）。</p>
     */
    public static final double BASIC_RANGE_METERS = 8.0D;
    /** 未突破潜能时主动造成的星斗伤害（用户 2026-11-23：2 星斗伤害）。 */
    public static final int BASIC_ACTIVE_DAMAGE = 2;

    /** 未突破潜能时的主动：选 8 米内生物 → 2 星斗伤害。 */
    private static boolean basicActive(ServerPlayer player) {
        double rangeSqr = BASIC_RANGE_METERS * BASIC_RANGE_METERS;
        List<LivingEntity> targets = new ArrayList<>(player.level().getEntitiesOfClass(
                LivingEntity.class, player.getBoundingBox().inflate(BASIC_RANGE_METERS),
                e -> e != player && e.isAlive() && !e.isRemoved()
                        && e.distanceToSqr(player) <= rangeSqr));
        if (targets.isEmpty()) {
            Notify.to(player, "notice.dice_game.no_target_nearby", 0xFFFF7A7A);
            return true;   // 已实装但条件不满足：不扣冷却、不弹「尚未实装」
        }
        TargetSessions.request(player,
                com.besson.dice_game.data.Lang.t("text.dice_game.pick_target.trashcan"), targets, rangeSqr,
                TargetSessions.KIND_ANY, "role:" + ROLE_TACHI_GUARD,
                (caster, target) -> {
                    if (caster == null || target == null || !target.isAlive()) {
                        return;
                    }
                    ArenaDamage.apply(target, caster, BASIC_ACTIVE_DAMAGE);
                    // 筹码 S2「释放技能」阶段（排 startCooldown 之前）。
                    ChipEngine.dispatchSkillCast(caster, target);
                    int cd = Math.max(1, Skills.cooldownOf(ROLE_TACHI_GUARD));
                    RoleSkills.startCooldown(caster, cd * 20, cd * 20);
                    DiceGameMod.LOGGER.info("[技能] 太刀侍卫 {} 主动（未突破）：对 {} 造成 {} 星斗伤害（冷却 {}s）",
                            caster.getName().getString(), target.getName().getString(),
                            BASIC_ACTIVE_DAMAGE, cd);
                });
        return true;
    }

    @Override
    public boolean onActive(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        // ★ 2026-11-23：未突破潜能 → 走「选择 8 米内生物，造成 2 星斗伤害」的简化主动；
        //   已突破 → 走原主动（1.5s 格挡 → 冲刺背后 → 攻击力星斗伤害 → 跃起 → 首伤 +1~20）。
        if (!RoleState.potential(player)) {
            return basicActive(player);
        }
        long now = player.level().getGameTime();
        var data = player.getPersistentData();

        // ① 进入「静止 1.5s」窗口。不立刻进冷却——触发/超时才进冷却（文案口径）。
        data.putLong(KEY_WINDOW_UNTIL, now + STILL_TICKS);
        clearPending(player);

        // ④ 开技能时：满 3 层 → 消耗 2 层 + 得 1 张居合斩；未满 3 层 → +1 层。
        //    （文案：「若开启技能时被动层数为3，则开启技能后消耗2层数，获得一张居合斩。若未满3层，则获得1层。」）
        int layers = layers(player);
        if (layers >= 3) {
            RoleSeals.add(player, RoleSeals.KEY_TACHI_LAYERS, -2, layerCap(player));
            EffectCards.giveCard(player, IAI_CARD);
        } else {
            addLayer(player, "开启主动");
        }
        ChipLayerSync.push(player);
        com.besson.dice_game.data.RoleBonuses.refresh(player);

        // 筹码 S2：释放技能阶段（排冷却之前）。
        ChipEngine.dispatchSkillCast(player, null);

        // ★ 注意：这里不写主动冷却。冷却在「触发反击」或「窗口超时」时才写 30s。
        //   ——§162「确认生效才扣冷却」在这里细化为「反击真的触发/窗口真的空转才扣」。
        //   若不触发，玩家可以立刻再按下（但窗口会重开，等同无操作浪费），不会白拿冷却。
        DiceGameMod.LOGGER.info("[技能] 太刀侍卫 {} 主动：进入静止窗口 {}tick（当前层数 {}）",
                player.getName().getString(), STILL_TICKS, layers);
        return true;
    }

    // ------------------------------------------------------------------
    // 阶段一：层数 / 攻击力
    // ------------------------------------------------------------------

    /** 这个玩家当前装备的是不是太刀侍卫（role_13）的技能卡。 */
    public static boolean isTachiGuard(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_TACHI_GUARD;
    }

    /**
     * 层数上限：<b>固定 3</b>（{@link RoleSeals#TACHI_LAYERS_CAP}）。
     *
     * <p>★ 2026-11-23 用户要求：<b>移除</b>「潜能突破取消上限」的逻辑 —— 无论是否突破，被动层数上限恒为 3。</p>
     */
    public static int layerCap(ServerPlayer player) {
        return RoleSeals.TACHI_LAYERS_CAP;
    }

    /** 当前层数（从技能卡读）。 */
    public static int layers(ServerPlayer player) {
        if (!isTachiGuard(player)) {
            return 0;
        }
        return Math.min(layerCap(player), RoleSeals.get(player, RoleSeals.KEY_TACHI_LAYERS));
    }

    /**
     * 攻击力加成（挂到 {@code ATTACK_DAMAGE} 修饰符的数值）：
     * <ul>
     *   <li>普通：每层 +1；满 3 层时额外 +2（即 0/1/2 层 = 0/1/2，满 3 层 = 3+2 = 5）。</li>
     *   <li>潜能：层数无上限、每层 +1，<b>不再</b>有「满 3 再 +2」的封顶叠加
     *       （层数本身就是「1×层数」；潜能下允许超过 3 层继续 +1）。
     *       为保持连续，潜能下仍给「满 3 层的那一刻」+2 的既有加成不变，超出的层继续 +1。</li>
     * </ul>
     * <p>返回非太刀角色为 0（{@link com.besson.dice_game.data.RoleBonuses} 会先摘后挂，幂等）。</p>
     */
    public static double attackBonus(ServerPlayer player) {
        if (!isTachiGuard(player)) {
            return 0.0D;
        }
        int layers = layers(player);
        double bonus = layers * (double) RoleSeals.TACHI_ATTACK_PER_LAYER;
        if (layers >= RoleSeals.TACHI_LAYERS_CAP) {
            // 满 3 层额外 +2。潜能下 >3 层仍然吃这一条（因为层数已越过 3），
            // 这与「无上限、每层继续 +1」并不冲突：额外 +2 是「3 层这个里程碑」的奖励，一次性、不随 4/5 层翻倍。
            bonus += RoleSeals.TACHI_ATTACK_BONUS_AT_CAP;
        }
        return bonus;
    }

    /**
     * +1 层（带上限），推 HUD + 刷攻击力。返回加完后的层数。
     *
     * @param reason 触发原因（日志 / 提示用）
     */
    private static int addLayer(ServerPlayer player, String reason) {
        if (player == null) {
            return 0;
        }
        int cap = layerCap(player);
        int now = RoleSeals.add(player, RoleSeals.KEY_TACHI_LAYERS, 1, cap);
        ChipLayerSync.push(player);
        com.besson.dice_game.data.RoleBonuses.refresh(player);
        DiceGameMod.LOGGER.info("[太刀侍卫] {} 层数 +1（{}/{}，{}）",
                player.getName().getString(), now, cap, reason);
        return now;
    }

    /**
     * 被动触发①：「星斗场内造成伤害」+1 层。由 {@code ArenaDamage#apply} 在
     * 「造成者装备 role_13 且实际造成了伤害（applied>0）」时调用。
     *
     * @param applied 实际扣血（&le;0 忽略）
     */
    public static void onStarlightDamage(ServerPlayer attacker, int applied) {
        if (!isTachiGuard(attacker) || applied <= 0) {
            return;
        }
        addLayer(attacker, "星斗伤害");
    }

    /**
     * 被动触发②：「闪避成功」+1 层。由 {@code ArenaBattle#judge} 在
     * 「守方闪避成功（dodged）且守方是 role_13」时调用。
     */
    public static void onDodgeSuccess(ServerPlayer defender) {
        if (!isTachiGuard(defender)) {
            return;
        }
        addLayer(defender, "闪避成功");
    }

    // ------------------------------------------------------------------
    // 阶段二：静止窗口 + 受击抵消 + 瞬移 + 跃起 + 首伤转化
    // ------------------------------------------------------------------

    /** 秒内是否处于静止窗口（供 {@code ArenaFreeze} 之外的伤害钩子判定）。 */
    public static boolean inStillWindow(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        long until = player.getPersistentData().getLong(KEY_WINDOW_UNTIL);
        return until > 0L && player.level().getGameTime() <= until;
    }

    /**
     * 受击拦截（由 {@code LivingDamageEvent.Pre} 回调，见 {@code TachiGuardEvents}）。
     *
     * <p>窗口内、有来源、伤害 &gt; 0：抵消本次伤害（返回 true 让调用方 {@code setNewDamage(0)}），
     * 并触发完整反击链。窗口外返回 false 不动。</p>
     *
     * @return 是否已抵消本次伤害
     */
    public static boolean onIncomingDamage(ServerPlayer player, net.minecraft.world.damagesource.DamageSource source,
                                           float incoming) {
        if (player == null || incoming <= 0.0F) {
            return false;
        }
        if (!inStillWindow(player)) {
            return false;
        }
        // 「有来源」：必须能拿到直接/间接造成伤害的实体。无主伤害（虚空、/kill）不触发反击。
        net.minecraft.world.entity.Entity causer = source.getEntity();
        if (causer == null) {
            causer = source.getDirectEntity();
        }
        if (causer == null) {
            return false;   // 无来源 → 不触发，窗口继续
        }

        // 关闭静止窗口（避免同 tick 第二段伤害重复触发）。
        player.getPersistentData().putLong(KEY_WINDOW_UNTIL, 0L);

        triggerCounter(player, causer);
        return true;
    }

    /**
     * 反击链<b>第一阶段</b>：只负责「关窗 + 登记冲刺状态」，<b>不做</b>伤害 / 跃起 / 首伤登记。
     *
     * <p><b>★ 2026-11-18 用户裁定：跃起与伤害改到「冲刺到达背后点」后触发</b>。
     * 原实现在这里（冲刺<b>开始</b>）就给 jumpVel 跃起并立刻造成伤害，导致「一边冲刺一边跃起」。
     * 现在：{@code triggerCounter} 只给<b>纯水平</b>冲刺冲量（垂直 0）、登记 {@link DashState}
     * （含 behind 点 + jumpVel + causer 引用），伤害 / 跃起 / 首伤登记全部挪到
     * {@link #tickDash} 的「到达」分支里执行。</p>
     *
     * <p>时序（用户文案口径）：冲刺到背后 → <b>到达时</b>造成当前攻击力星斗伤害 → 跃起 →
     * 登记落地前首伤转化。</p>
     *
     * <h2>★ 历史修复（落点 / 无碰撞）仍保留</h2>
     * <ol>
     *   <li><b>方向/落点</b>：背后落点退后 {@link #BEHIND_DISTANCE}=0.8 格，固定 {@link #DASH_SPEED}=1.9，
     *       冲过攻击者、落到其视线背面。</li>
     *   <li><b>无碰撞</b>：冲刺期间 {@code noPhysics=true}，穿过攻击者/地形不被卡位
     *       （到达/超时/下线/死亡恢复，见 {@link #tick}）。</li>
     * </ol>
     */
    private static void triggerCounter(ServerPlayer player, net.minecraft.world.entity.Entity causer) {
        // ★ 2026-11-18 双保险：反击触发时显式关闭静止窗口。
        //   onIncomingDamage 已在调用前关过一次，但若那条路径被绕过（后续新增调用点 / 覆盖），
        //   窗口仍开着会让同一 tick 的软定身把下面设的冲刺速度清 0。这里再关一次。
        player.getPersistentData().putLong(KEY_WINDOW_UNTIL, 0L);

        // ① 校验同维度后计算冲刺落点：截断在 MAX_BLINK_DISTANCE（12 格）内并验证无碰撞安全空间。
        Vec3 from = player.position();
        Vec3 behind = causer.level() == player.level() ? behindPos(player, causer, from) : null;
        double jumpVel = 0.0D;
        if (causer instanceof LivingEntity livingTarget) {
            // 跃起垂直速度（目标碰撞箱高度 × 3）。文案「高度为目标碰撞箱高度的3倍」。
            // ★ 只是「算好存进 DashState」，冲刺开始不施加，到达时才用。
            jumpVel = jumpVelocityFor(livingTarget.getBbHeight() * 3.0D);
        }
        if (behind != null) {
            Vec3 toBehind = behind.subtract(from);
            Vec3 flatDir = new Vec3(toBehind.x, 0.0D, toBehind.z);
            if (flatDir.lengthSqr() < 1.0E-6D) {
                // 与背后点重合：用攻击者朝向反方向兜底
                Vec3 look = causer.getLookAngle();
                flatDir = new Vec3(-look.x, 0.0D, -look.z);
            }
            if (flatDir.lengthSqr() < 1.0E-6D) {
                flatDir = new Vec3(0.0D, 0.0D, 1.0D);
            }
            flatDir = flatDir.normalize();

            // ★ 固定高速，不再按距离缩（原按距离缩在近处只有 0.6/tick，冲不动）。
            double speed = DASH_SPEED;

            // ★ 冲刺期间关闭碰撞箱：穿过攻击者/地形，避免被卡位。
            if (DASH_NO_PHYSICS) {
                player.noPhysics = true;
            }
            // ★ 2026-11-18：触发时<b>只给水平冲动量</b>，垂直分量 = 0（不跃起）。
            //   跃起（jumpVel）改到 tickDash 到达背后点时施加（见 DashState.jumpVel）。
            player.hasImpulse = true;
            player.setDeltaMovement(flatDir.x * speed, 0.0D, flatDir.z * speed);
            player.hurtMarked = true;
            player.fallDistance = 0.0F;

            // ★ 登记冲刺状态：仅存攻击者 UUID 与起冲安全原位，避免 Entity 强引用泄漏。
            long now = player.level().getGameTime();
            DASHING.put(player.getUUID(), new DashState(
                    behind, from, player.level().dimension(),
                    now, now + DASH_TIMEOUT_TICKS, jumpVel, causer.getUUID()));

            if (DASH_SMOKE) {
                puffSmoke(player, player.position());
            }
        }

        // ※ 注意：这里<b>不再</b>造成伤害、跃起、登记首伤——全部挪到 tickDash 到达时执行。
        //   写主动冷却仍在这里（触发即扣，避免冲刺途中超时导致漏扣）。
        // ★ 2026-11-18 用户裁定：<b>成功触发</b> → 正常技能冷却（{@code Skills.cooldownOf(13)}，
        //   太刀不在 90s/150s 例外名单 → 默认 120s）；<b>未触发超时</b>才走 30s
        //   （见 {@link #tick} 超时分支，仍用 {@link #TRIGGER_COOLDOWN_SECONDS}）。
        int cdSeconds = Math.max(1, Skills.cooldownOf(ROLE_TACHI_GUARD));
        RoleSkills.startCooldown(player, cdSeconds * 20, cdSeconds * 20);

        DiceGameMod.LOGGER.info("[太刀侍卫] {} 反击触发：冲向目标={} 背后（到达后再造成伤害并跃起）",
                player.getName().getString(), causer.getName().getString());
    }

    /**
     * 沿途撒刀光粒子（视觉）。服务端调用 {@code ServerLevel.sendParticles}：
     * 以 {@code at} 为中心少量撒一簇 {@code SWEEP_ATTACK}（横扫刀光）与 {@code CRIT}（暴击），
     * 配合太刀冲刺的锐利感，不显眼、数量少（2026-11-17 去烟雾改粒子）。
     * 只发给附近玩家（距离 32 格内），开销可控。
     */
    private static void puffSmoke(ServerPlayer player, Vec3 at) {
        if (!(player.level() instanceof ServerLevel level)) {
            return;
        }
        level.sendParticles(ParticleTypes.SWEEP_ATTACK,
                at.x, at.y + 0.9D, at.z, 1, 0.2D, 0.2D, 0.2D, 0.0D);
        level.sendParticles(ParticleTypes.CRIT,
                at.x, at.y + 0.6D, at.z, 4, 0.2D, 0.2D, 0.2D, 0.02D);
    }

    /** 玩家当前 ATTACK_DAMAGE 属性总值（= 面板攻击力，含等级 / 层数 / 筹码加成）。 */
    private static double currentAttack(ServerPlayer player) {
        var inst = player.getAttribute(Attributes.ATTACK_DAMAGE);
        return inst == null ? 1.0D : inst.getValue();
    }

    /**
     * 由目标「跳跃高度」反推初速度（原版重力 0.08 / tick，阻力 0.98）。
     *
     * <p>近似公式：{@code h ≈ v²/(2g)} 的离散修正——直接解 {@code v = sqrt(2*g*h)} 再放大一点点，
     * 让实际峰值接近目标高度。跳跃初速度上限钳到 3.0（防止把玩家弹出世界 / 触发反作弊）。</p>
     */
    private static double jumpVelocityFor(double height) {
        double g = 0.08D;
        double v = Math.sqrt(2.0D * g * Math.max(0.0D, height));
        return Math.min(3.0D, Math.max(0.0D, v));
    }

    /**
     * 攻击者「背后」安全落点：攻击者朝向向量取反、退后 {@link #BEHIND_DISTANCE} 格，
     * 并将距起点的位移截断在 {@link #MAX_BLINK_DISTANCE}（12 格）内；
     * 若背后点存在实心方块碰撞，则依次回退至攻击者位置（距起点 ≤12 格内）或玩家安全原位，
     * 绝不将玩家卡进墙体窒息。
     */
    private static Vec3 behindPos(ServerPlayer player, net.minecraft.world.entity.Entity causer, Vec3 safeOrigin) {
        if (!(player.level() instanceof ServerLevel level) || causer.level() != level) {
            return null;
        }
        Vec3 look = causer.getLookAngle();
        Vec3 flat = new Vec3(look.x, 0.0D, look.z);
        if (flat.lengthSqr() < 1.0E-6D) {
            flat = new Vec3(0.0D, 0.0D, 1.0D);   // 朝正上/正下时给个默认
        }
        flat = flat.normalize();
        // 背后 = 面朝方向取反、退后 BEHIND_DISTANCE 格（脱离碰撞箱）
        Vec3 rawBehind = causer.position().subtract(flat.scale(BEHIND_DISTANCE));
        Vec3 clampedBehind = clampToBlinkDistance(safeOrigin, rawBehind);
        if (isSafeSpace(level, player, clampedBehind)) {
            return clampedBehind;
        }
        Vec3 clampedCauser = clampToBlinkDistance(safeOrigin, causer.position());
        if (isSafeSpace(level, player, clampedCauser)) {
            return clampedCauser;
        }
        return safeOrigin;
    }

    /** 将目标点相对起点的距离截断在 {@link #MAX_BLINK_DISTANCE} 内。 */
    private static Vec3 clampToBlinkDistance(Vec3 origin, Vec3 target) {
        Vec3 delta = target.subtract(origin);
        double dist = delta.length();
        if (dist <= MAX_BLINK_DISTANCE || dist < 1.0E-6D) {
            return target;
        }
        return origin.add(delta.scale(MAX_BLINK_DISTANCE / dist));
    }

    /** 校验玩家碰撞箱移动到 {@code pos} 后是否处于已加载、世界高度内且无实心碰撞的安全空间。 */
    private static boolean isSafeSpace(ServerLevel level, ServerPlayer player, Vec3 pos) {
        if (level == null || player == null || pos == null) {
            return false;
        }
        BlockPos feet = BlockPos.containing(pos);
        BlockPos head = BlockPos.containing(pos.x, pos.y + Math.max(0.1D, player.getBbHeight() - 0.05D), pos.z);
        if (level.isOutsideBuildHeight(feet) || level.isOutsideBuildHeight(head)
                || !level.hasChunkAt(feet) || !level.hasChunkAt(head)) {
            return false;
        }
        AABB box = player.getBoundingBox().move(pos.subtract(player.position()));
        return level.noCollision(player, box);
    }

    /** 落地前安全空间校验：若玩家当前所在位置卡在实心方块内，依次回退至背后点、攻击者位置或安全原位。 */
    private static void ensureSafeLanding(ServerPlayer player, DashState st) {
        if (player == null || st == null || player.isRemoved() || !player.isAlive() || player.isSpectator()) {
            return;
        }
        ServerLevel level = player.serverLevel();
        if (!st.dimension.equals(level.dimension())) {
            return;
        }
        if (isSafeSpace(level, player, player.position())) {
            return;
        }
        Vec3 fallback = null;
        if (isSafeSpace(level, player, st.behind)) {
            fallback = st.behind;
        } else if (st.causerUuid != null) {
            net.minecraft.world.entity.Entity causer = level.getEntity(st.causerUuid);
            if (causer != null && !causer.isRemoved() && causer.level() == level) {
                Vec3 clampedCauser = clampToBlinkDistance(st.safeOrigin, causer.position());
                if (isSafeSpace(level, player, clampedCauser)) {
                    fallback = clampedCauser;
                }
            }
        }
        if (fallback == null) {
            fallback = st.safeOrigin;
        }
        player.teleportTo(level, fallback.x, fallback.y, fallback.z, player.getYRot(), player.getXRot());
        DiceGameMod.LOGGER.warn("[太刀侍卫] {} 冲刺落地位置存在实心碰撞，已回退至安全位置 ({}, {}, {})",
                player.getName().getString(),
                String.format("%.2f", fallback.x),
                String.format("%.2f", fallback.y),
                String.format("%.2f", fallback.z));
    }

    // ------------------------------------------------------------------
    // 冲刺状态推进（到达：清水平 + 跃起 + 伤害 + 首伤登记 + 恢复物理）
    // ------------------------------------------------------------------

    /**
     * 推进一次冲刺（由 {@link #tick} 每 tick 调用）：
     * <ul>
     *   <li>沿冲刺路径继续每 tick 撒烟雾（视觉）；</li>
     *   <li>水平距背后点 &lt; {@link #DASH_ARRIVE_DIST} → <b>到达</b>（★ 2026-11-18：
     *       跃起/伤害改在此刻）：{@code setDeltaMovement(0, jumpVel, 0)} 清水平 + 跃起 →
     *       用<b>到达时</b>的 currentAttack 造成星斗伤害（causer 失效则跳过）→ 登记首伤转化 →
     *       恢复 {@code noPhysics=false} + 清状态；</li>
     *   <li>超过到期时间（{@link #DASH_TIMEOUT_TICKS}）→ 兜底恢复物理 + 清状态。</li>
     * </ul>
     */
    private static void tickDash(ServerPlayer player) {
        DashState st = DASHING.get(player.getUUID());
        if (st == null) {
            return;
        }
        long now = player.level().getGameTime();
        // 死亡 / 下线 / 换维度 / 超时 → 兜底恢复，防止永久穿墙。
        boolean invalid = player.isRemoved() || !player.isAlive()
                || !st.dimension.equals(player.level().dimension())
                || now > st.expireTick;
        if (invalid) {
            endDash(player, st, false);
            return;
        }
        if (st.arrived) {
            return;
        }
        // 冲刺期间：每 tick 沿路径撒烟雾（视觉）。
        if (DASH_SMOKE) {
            puffSmoke(player, player.position());
        }
        // 到达检测（只看水平距离；Y 由跃起自然抬升，不参与判定）。
        double horizDist = Math.hypot(player.getX() - st.behind.x, player.getZ() - st.behind.z);
        if (horizDist <= DASH_ARRIVE_DIST) {
            st.arrived = true;
            // 先校验落地安全空间再施加跃起（teleportTo 会清零速度，故必须在 setDeltaMovement 前执行）。
            ensureSafeLanding(player, st);
            // ★ 2026-11-18：到达背后点 = 「跃起」与「造成伤害」的触发时机（不再在冲刺开始时）。
            //   ① 清水平动量 + 施加跃起：setDeltaMovement(0, jumpVel, 0)。
            player.setDeltaMovement(0.0D, st.jumpVel, 0.0D);
            player.hurtMarked = true;
            player.fallDistance = 0.0F;   // 防摔伤害（跃起后落地的落差不算摔伤）
            // ② 造成「当前攻击力」的星斗伤害——按 UUID 现解析攻击者，避免强引用过期实体。
            //    causer 中途死亡 / 移除 / 换维度 → 跳过伤害（目标没了），但照常跃起 + 登记首伤。
            int dealt = 0;
            ServerLevel level = player.serverLevel();
            net.minecraft.world.entity.Entity causer = st.causerUuid == null ? null : level.getEntity(st.causerUuid);
            boolean causerValid = causer instanceof LivingEntity living
                    && !living.isRemoved() && living.isAlive()
                    && living.level() == level;
            if (causerValid) {
                int atk = (int) Math.round(currentAttack(player));
                if (atk > 0) {
                    ArenaDamage.apply((LivingEntity) causer, player, atk);
                    dealt = atk;
                }
            }
            // ③ 登记「落地前首伤转化」（跃起之后的下一刀吃额外 1~20）。
            registerPendingFirstHit(player);
            DiceGameMod.LOGGER.info(
                    "[太刀侍卫] {} 到达背后点：跃起 jumpVel={} 造成伤害={}（causer 有效={}）",
                    player.getName().getString(), st.jumpVel, dealt, causerValid);
            endDash(player, st, true);
            return;
        }
        // ★ 2026-11-18：未到达 → 每 tick 重新维持<b>纯水平</b>速度（朝背后点），垂直 = 0
        //   （冲刺期间不跃起；跃起改到到达时施加）。水平动量不被摩擦逐 tick 衰减，能一路冲到背后点。
        //   单 tick 步长取 min(DASH_SPEED, 到背后点剩余距离)，最后一 tick 精确落点、不过头。
        Vec3 toBehind = new Vec3(st.behind.x - player.getX(), 0.0D, st.behind.z - player.getZ());
        double remainSqr = toBehind.lengthSqr();
        if (remainSqr > 1.0E-6D) {
            Vec3 dir = toBehind.normalize();
            double step = Math.min(DASH_SPEED, Math.sqrt(remainSqr)); // 不超过剩余距离
            player.hasImpulse = true;
            player.setDeltaMovement(dir.x * step, 0.0D, dir.z * step);
            player.hurtMarked = true;
        }
    }

    /**
     * 结束一次冲刺：落地前校验安全空间，恢复 {@code noPhysics=false}，移除状态，必要日志。
     *
     * @param arrived true = 正常到达背后点（清水平动量 + 跃起 + 伤害 + 首伤登记已在调用处完成）；false = 超时/失效兜底
     */
    private static void endDash(ServerPlayer player, DashState st, boolean arrived) {
        if (!arrived) {
            // 超时/异常结束时先检查当前位置是否卡墙，若卡墙则先回退至安全位置再恢复物理碰撞。
            ensureSafeLanding(player, st);
        }
        // ★ 铁律：无论如何先恢复物理，绝不让玩家带着 noPhysics 留在世界里。
        if (!player.isSpectator()) {
            player.noPhysics = false;
        }
        DASHING.remove(player.getUUID());
        if (!arrived) {
            DiceGameMod.LOGGER.info("[太刀侍卫] {} 冲刺结束（超时/失效兜底，恢复碰撞）",
                    player.getName().getString());
        } else {
            DiceGameMod.LOGGER.info("[太刀侍卫] {} 到达目标视线背后，清水平动量 + 跃起 + 结算伤害",
                    player.getName().getString());
        }
    }

    /** 登出 / 换维 / 死亡时强制终止冲刺并复位 {@code noPhysics = false}。 */
    public static void cancelDash(ServerPlayer player) {
        if (player == null) {
            return;
        }
        DashState removed = DASHING.remove(player.getUUID());
        if (removed != null) {
            ensureSafeLanding(player, removed);
            if (!player.isSpectator()) {
                player.noPhysics = false;
            }
        }
    }

    /** 停服时复位所有冲刺中玩家的物理状态并清空静态表，防止跨存档残留。 */
    public static void onServerStopping(MinecraftServer server) {
        if (server != null && !DASHING.isEmpty()) {
            for (UUID id : new ArrayList<>(DASHING.keySet())) {
                ServerPlayer sp = server.getPlayerList().getPlayer(id);
                if (sp != null && !sp.isSpectator()) {
                    sp.noPhysics = false;
                }
            }
        }
        DASHING.clear();
    }

    /** 是否正处于冲刺中（供外部/调试判定）。 */
    public static boolean isDashing(ServerPlayer player) {
        return player != null && DASHING.containsKey(player.getUUID());
    }

    // ------------------------------------------------------------------
    // 首伤转化（挂起的伤害修改）
    // ------------------------------------------------------------------

    /**
     * 登记「落地前第一次伤害转化」：写到期窗口（跃起后 60 tick 兜底）+ 额外值（1~20，按层数范围）。
     *
     * <p>额外值范围受层数影响：0 层 = 1-10、1-2 层 = 1-20、3 层及以上 = 10-20。</p>
     */
    private static void registerPendingFirstHit(ServerPlayer player) {
        int extra = rollExtra(layers(player));
        var data = player.getPersistentData();
        long now = player.level().getGameTime();
        data.putLong(KEY_PENDING_UNTIL, now + 60L);   // 跃起后 3 秒内落地前有效（兜底）
        data.putInt(KEY_PENDING_EXTRA, extra);
        data.putBoolean(KEY_PENDING_DONE, true);
        DiceGameMod.LOGGER.info("[太刀侍卫] {} 登记首伤转化：额外 +{}（层数 {}）",
                player.getName().getString(), extra, layers(player));
    }

    /** 按层数掷额外伤害：0 层 = 1-10、1-2 层 = 1-20、3 层+ = 10-20。 */
    private static int rollExtra(int layers) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        if (layers <= 0) {
            return r.nextInt(1, 11);       // 1..10
        }
        if (layers >= 3) {
            return r.nextInt(10, 21);      // 10..20
        }
        return r.nextInt(1, 21);           // 1..20
    }

    /**
     * 消费「首伤转化」：由 {@code ArenaDamage#apply} 在「造成者=太刀」时调用。
     *
     * <p>若挂起仍未消费且未过期 → 返回额外值并清除挂起（一次性）。
     * 调用方把返回的额外值叠到本次伤害（类型本来就是星斗伤害）。</p>
     *
     * @return 额外伤害（0 = 无挂起 / 已消费 / 已过期）
     */
    public static int consumePendingFirstHit(ServerPlayer attacker) {
        if (!isTachiGuard(attacker)) {
            return 0;
        }
        var data = attacker.getPersistentData();
        if (!data.getBoolean(KEY_PENDING_DONE)) {
            return 0;
        }
        long until = data.getLong(KEY_PENDING_UNTIL);
        long now = attacker.level().getGameTime();
        int extra = data.getInt(KEY_PENDING_EXTRA);
        clearPending(attacker);
        if (until <= 0L || now > until) {
            return 0;   // 已过期（落地太晚），不转化
        }
        DiceGameMod.LOGGER.info("[太刀侍卫] {} 落地首伤转化：额外 +{}", attacker.getName().getString(), extra);
        return Math.max(0, extra);
    }

    private static void clearPending(ServerPlayer player) {
        var data = player.getPersistentData();
        data.remove(KEY_PENDING_UNTIL);
        data.remove(KEY_PENDING_EXTRA);
        data.remove(KEY_PENDING_DONE);
    }

    // ------------------------------------------------------------------
    // 静止窗口每 tick 维护（软定身 + 超时转冷却）
    // ------------------------------------------------------------------

    /**
     * 服务端每 tick：
     * <ol>
     *   <li>窗口内 → 每 tick 把 {@code deltaMovement} 清零（软定身）；</li>
     *   <li>窗口到期且仍未触发 → 关闭窗口并写主动冷却 30s（文案「若时间结束未触发则直接进入技能冷却，此次冷却时间为30s」）。</li>
     * </ol>
     */
    public static void tick(ServerPlayer player) {
        // ★ 冲刺推进放在最前：无论是否还在静止窗口 / 是否仍是太刀，都要推进已登记的冲刺，
        //   保证「到达清动量」「超时/死亡/下线恢复物理」一定被执行（不能因换卡而漏掉恢复）。
        tickDash(player);

        if (!isTachiGuard(player)) {
            // 卸卡 / 换卡：清掉可能残留的窗口与挂起状态。
            if (player.getPersistentData().contains(KEY_WINDOW_UNTIL)) {
                player.getPersistentData().putLong(KEY_WINDOW_UNTIL, 0L);
            }
            return;
        }
        var data = player.getPersistentData();
        long until = data.getLong(KEY_WINDOW_UNTIL);
        if (until <= 0L) {
            return;
        }
        long now = player.level().getGameTime();
        if (now <= until) {
            // ★ 2026-11-18 修复「反击向目标原地跃起而非冲刺到背后」：
            //   onIncomingDamage 关窗后调 triggerCounter 给一次性冲刺冲量（setDeltaMovement），
            //   但若「关窗的 putLong(KEY_WINDOW_UNTIL,0L)」因其它玩家侧的覆盖/回写未生效，
            //   或关窗与软定身落在同一 gameTime，本分支会把刚设的水平冲量再清成 0 →
            //   只剩垂直跃起 = 「原地向上跳」。
            //   冲刺期间（DASHING 有此玩家）软定身一律不干预，让冲量正常生效。
            if (DASHING.containsKey(player.getUUID())) {
                // 反击已触发、正在冲刺：跳过软定身，不清冲刺速度。
            } else {
                // 软定身：每 tick 清零速度（水平 + 垂直），并标脏让客户端同步。
                player.setDeltaMovement(Vec3.ZERO);
                player.hurtMarked = true;
            }
        } else {
            // 超时未触发 → 关闭窗口 + 进冷却 30s。
            data.putLong(KEY_WINDOW_UNTIL, 0L);
            clearPending(player);
            RoleSkills.startCooldown(player, TRIGGER_COOLDOWN_SECONDS * 20, TRIGGER_COOLDOWN_SECONDS * 20);
            DiceGameMod.LOGGER.info("[太刀侍卫] {} 静止窗口超时未触发 → 冷却 {}s",
                    player.getName().getString(), TRIGGER_COOLDOWN_SECONDS);
        }
    }


}
