package com.besson.dice_game.combat;

import com.besson.dice_game.util.GameClock;
import com.besson.dice_game.util.Notify;

import java.util.Map;
import java.util.UUID;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.affix.AffixSnapshot;
import com.besson.dice_game.affix.WuxingRules;
import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleCards;
import com.besson.dice_game.data.RoleEquip;
import com.besson.dice_game.data.role.RoleSkill;
import com.besson.dice_game.data.role.RoleSkillRegistry;
import com.besson.dice_game.net.NoticePayload;
import com.besson.dice_game.net.SkillCdPayload;

import com.besson.dice_game.data.role.NunSkillAdapter;
import com.besson.dice_game.entity.YouthMountEntity;

import net.minecraft.core.Holder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 技能卡主动技能（§135）。
 *
 * <p>冷却用「persistent NBT 存到期 gameTime + 每 tick 一次 nextDue 比较」实现，
 * 不挂 MobEffect（否则 buff 图标会堆满、且死亡会清掉）。</p>
 *
 * <p><b>§162 起改为「确认后才进冷却」</b>：主动技能先弹三视图选择器，
 * 玩家确认目标（或效果真的落地）才写冷却；中途取消、没选到目标、角色技能尚未实装，
 * 都<b>不扣冷却</b>——之前枪匠按一下就空转冷却就是这个 bug。</p>
 *
 * <p><b>A10 起改为查表派发</b>：具体技能实现在 {@code data.role} 包里（{@link RoleSkill} +
 * {@link RoleSkillRegistry}）。本类只剩「T 键入口 + 冷却 + 未实装兜底」，
 * 新增一张技能卡 = 在 {@code RoleSkillRegistry} 静态块加一行 {@code register(...)}，
 * 不再动本文件。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class RoleSkills {

    /** 玩家 NBT：主动技能到期 gameTime（值与 {@code data.NbtKeys.SKILL_CD} 同一键） */
    private static final String KEY_CD = com.besson.dice_game.data.NbtKeys.SKILL_CD;
    /** 玩家 NBT：潜能突破副技能到期 gameTime */
    private static final String KEY_SUB_CD = "dice_game_skill_sub_cd";
    /** 玩家 NBT：副技能总时长（客户端表盘算比例用） */
    private static final String KEY_SUB_TOTAL = "dice_game_skill_sub_total";

    /** 枪匠（{@code RoleCards.NAMES} 里第 23 位） */
    public static final int ROLE_GUNSMITH = 23;

    /** 到期时刻 → 到点发「冷却完毕」包（客户端放音效） */
    private static final Map<UUID, Long> READY_AT = new java.util.HashMap<>();
    private static long nextDue = Long.MAX_VALUE;

    private RoleSkills() {
    }

    /** M5：冷却统一走主世界权威时钟 GameClock.now()，消除跨维度时钟差异。 */
    private static long nowOf(ServerPlayer player) {
        long t = GameClock.now();
        if (t > 0L) {
            return t;
        }
        var server = player == null ? null : player.getServer();
        if (server != null) {
            return server.overworld().getGameTime();
        }
        return player == null ? 0L : player.level().getGameTime();
    }

    /** T 键入口 */
    public static void use(ServerPlayer player) {
        // H4：禁止死亡、移除或旁观者释放主动技能
        if (player == null || player.isRemoved() || !player.isAlive() || player.isSpectator()) {
            return;
        }
        // 用户 2026-11-17 裁定：决斗中禁止一切技能——主动技能与副技能都不能开启。
        // 副技能是「局外效果」，本就不该在局内决斗中使用（与旧理解相反）。
        // ★ 拦截必须放在「副技能派发」之前：放在最前面（role 判定之后）一处拦掉所有，
        //   否则冷却期间按 T 会在下面走 GunssmithBreak.tryCast / sub.onSub 把副技能漏出去。
        //   决斗中本就不会有「选目标」流程（选择器都是主动技能发起的），故置于最前安全。
        if (com.besson.dice_game.combat.duel.DuelTag.isDueling(player)) {
            Notify.to(player, "notice.dice_game.skill_blocked_duel", 0xFFFF7A7A);
            return;
        }
        int role = RoleEquip.equipped(player);
        if (role <= 0) {
            Notify.to(player, "notice.dice_game.no_role_card", 0xFFFF7A7A);
            return;
        }
        // §167：正在选目标（选择器还开着）时，技能键已经被复用成「确认」，
        // 这一下不能再当成「再放一次技能」——否则会重开选择器，看起来像主动和副技能叠在一起。
        if (TargetSessions.isOpen(player)) {
            return;
        }
        long now = nowOf(player);
        CompoundTag data = player.getPersistentData();
        long due = data.getLong(KEY_CD);
        if (due > now) {
            // §163：枪匠潜能突破——主动冷却期间按 T 走「冲刺 + 5 连发」副技能
            if (role == ROLE_GUNSMITH && GunsmithBreak.tryCast(player, true)) {
                return;
            }
            // A11：通用副技能派发——主动冷却期间按 T，由各卡自己决定有无副技能（如 role_09 暗影猎手）。
            // 返回 true 表示副技能已施放，不再弹「技能冷却中」。
            RoleSkill sub = RoleSkillRegistry.get(role - 1);
            if (sub != null && sub.onSub(player)) {
                return;
            }
            int remain = (int) (due - now);
            push(player);
            Notify.to(player, "notice.dice_game.skill_cd", 0xFFFFD75E, remain / 20 + 1);
            return;
        }
        // 用户 2026-11-17 裁定：决斗中禁止一切技能（主动 + 副技能），拦截已挪到方法最前面，
        // 在副技能派发（GunsmithBreak.tryCast / sub.onSub）之前一处拦掉，故此处不再重复判定。
        // §162：先执行、真的生效了才进冷却
        // A10：改为查表派发。索引口径不同，这里必须减一：
        //   RoleEquip.equipped 返回 1 起算（1 = role_01），RoleSkillRegistry 用 0 起算（0 = role_01）。
        // 未注册 / 实现返回 false 不扣冷却；触手召唤取消由适配器提示，其余失败保留「尚未实装」兜底。
        RoleSkill skill = RoleSkillRegistry.get(role - 1);
        // ★ 2026-11-18：骑着任何 YouthMountEntity（full 或 lite 呼啸摩托）期间按 T，
        //   冷却就绪也**不开新技能**（避免在 lite 摩托上又召一个 full 覆盖它），而是走冲刺（onSub）。
        //   这是「骑呼啸摩托按 T 变成开技能」bug 的修复点：lite 摩托的 onSub 因 activeMount 拿不到
        //   （lite 的 spawnFor 不写 KEY_MOUNT_UUID），且冷却就绪时走 onActive 会召 full 摩托。
        //   · 冲刺成功 → return；· 冲刺失败（未突破潜能 / 方块值不足）→ onSub 内部自行提示，恒返回，不开技能。
        //   onSub 的失败分支只写 LOGGER，不弹「尚未实装」误报，也不会在下方落到「尚未实装」提示。
        if (role == com.besson.dice_game.data.role.YouthGirlSkillAdapter.ROLE_YOUTH_GIRL
                && player.getVehicle() instanceof YouthMountEntity) {
            // ★ 2026-11-19 用户要求：冲刺失败不再弹提示，静默。恒 return（骑摩托时按 T 不开新技能）。
            if (skill != null) {
                skill.onSub(player);
            }
            return;   // 骑摩托时按 T 不开新技能（冲刺由 onSub 结算，失败静默）
        }
        if (skill == null || !skill.onActive(player)) {
            if (skill != null && role == com.besson.dice_game.data.role.TentacleSkillAdapter.ROLE_TENTACLE) {
                // 已注册触手返回 false 表示召唤取消，不能误报为技能尚未实装。
                return;
            }
            // 2026-11-18：太刀侍卫已取消「必须手持剑」前置，适配器不再有「前置条件未满足」的
            // 自行提示（原 consumePreconditionRejected 机制已随之删除），此处直接按「尚未实装」提示。
            Notify.to(player, "notice.dice_game.skill_not_implemented", 0xFFFF7A7A,
                    RoleCards.name(role - 1));
        }
        // §147：用户要求释放技能时不弹动作栏文案（进度看右侧表盘）
    }

    /**
     * 副技能独立键入口：只尝试副技能（潜能突破），绝不触发主动技能，
     * 也不因「主动技能还没进冷却」而沉默。
     *
     * <p>与 {@link #use} 的守卫完全同口径：决斗中禁一切技能、无技能卡、选择器开着时都直接返回。
     * 之后只走副技能派发：枪匠冲刺 + 5 连发、以及通用 {@code RoleSkill.onSub}。
     * 没副技能或副技能不可用时按「尚未实装 / 不可用」提示（与主动未实装口径一致）。</p>
     */
    public static void useSub(ServerPlayer player) {
        // H4：禁止死亡、移除或旁观者释放副技能
        if (player == null || player.isRemoved() || !player.isAlive() || player.isSpectator()) {
            return;
        }
        if (com.besson.dice_game.combat.duel.DuelTag.isDueling(player)) {
            Notify.to(player, "notice.dice_game.skill_blocked_duel", 0xFFFF7A7A);
            return;
        }
        int role = RoleEquip.equipped(player);
        if (role <= 0) {
            Notify.to(player, "notice.dice_game.no_role_card", 0xFFFF7A7A);
            return;
        }
        if (TargetSessions.isOpen(player)) {
            return;
        }
        // 枪匠潜能突破：冲刺 + 5 连发（tryCast 内部判潜能/条件，不符合返回 false；notify=true 给出失败说明）
        if (role == ROLE_GUNSMITH && GunsmithBreak.tryCast(player, true)) {
            return;
        }
        // 通用副技能派发
        RoleSkill sub = RoleSkillRegistry.get(role - 1);
        if (sub != null && sub.onSub(player)) {
            return;
        }
        Notify.to(player, "notice.dice_game.no_sub_skill", 0xFFFF7A7A,
                RoleCards.name(role - 1));
    }

    /* ---------------- 冷却 ---------------- */

    /** 开始主动冷却（也用于「效果确认后」补扣）。 */
    public static void startCooldown(ServerPlayer player, int cdTicks, int totalTicks) {
        long now = nowOf(player);
        int cd;
        int total;
        double metalReduce = WuxingRules.metalCooldownReduceRatio(player);
        if (metalReduce > 0.0D) {
            // 五行·金：每层充能缩减主动技能冷却（0.5% / 1.0% / 1.5%，取消封顶），
            // 与词条主动冷却缩减累加；累计 >= 100% 时最终冷却按 0 tick 结算（直接清空冷却并同步客户端）。
            double affixReduce = player != null ? Math.max(0.0D, AffixSnapshot.activeSkillCdReducePct(player)) : 0.0D;
            double totalReduce = affixReduce + metalReduce;
            if (totalReduce >= 1.0D) {
                player.getPersistentData().remove(KEY_CD);
                player.getPersistentData().remove("dice_game_skill_cd_total");
                READY_AT.remove(player.getUUID());
                push(player);
                return;
            }
            double mult = 1.0D - totalReduce;
            if (player != null && ChipLoadout.equippedIds(player).contains("gen_hourglass")) {
                mult *= 0.65D;
            }
            cd = (int) Math.ceil(Math.max(1, cdTicks) * mult);
            if (cd <= 0) {
                player.getPersistentData().remove(KEY_CD);
                player.getPersistentData().remove("dice_game_skill_cd_total");
                READY_AT.remove(player.getUUID());
                push(player);
                return;
            }
            total = Math.max(1, (int) Math.ceil(Math.max(1, totalTicks) * mult));
        } else {
            // 筹码「备用电池-计时沙漏」：技能冷却 -35% + 词条减 CD（无金属性时沿用原下限口径）
            cd = com.besson.dice_game.chip.ChipHooks.skillCooldownTicks(player, Math.max(1, cdTicks));
            total = com.besson.dice_game.chip.ChipHooks.skillCooldownTicks(player, Math.max(1, totalTicks));
        }
        long end = now + cd;
        player.getPersistentData().putLong(KEY_CD, end);
        player.getPersistentData().putInt("dice_game_skill_cd_total", total);
        READY_AT.put(player.getUUID(), end);
        nextDue = Math.min(nextDue, end);
        push(player);
    }

    /**
     * §171：把「主动冷却 + 副技能冷却」一起推给客户端。
     *
     * <p>以前各处只发 {@link SkillCdPayload#cooldown(int, int)}，副技能字段恒为 0，
     * 于是浅蓝环永远不出现（用户反馈「副技能冷却时间未显示」）。</p>
     */
    public static void push(ServerPlayer player) {
        long now = nowOf(player);
        CompoundTag data = player.getPersistentData();
        int remain = (int) Math.max(0, data.getLong(KEY_CD) - now);
        int total = Math.max(1, Skills.cooldownOf(Math.max(1, RoleEquip.equipped(player)))) * 20;
        int subRemain = (int) Math.max(0, data.getLong(KEY_SUB_CD) - now);
        int subTotal = Math.max(0, data.getInt(KEY_SUB_TOTAL));
        // ★ 2026-11-18 黄圆：把「技能自身持续时间」的剩余/总量带上（内圈金色扇形倒计时）。
        //   sub 与 dur 在同一内圈位置互斥（用户 m16366）：有持续时间的技能没有副技能冷却，
        //   反之亦然，实际同时只有一个非 0，故直接用 record 构造器最全。
        int[] dur = computeDur(player);
        PacketDistributor.sendToPlayer(player,
                new SkillCdPayload(remain, total, dur[0], dur[1], subRemain, subTotal));
    }

    /**
     * ★ 2026-11-18 黄圆：按当前角色计算「技能自身持续时间」的剩余/总量（tick）。
     *
     * <p>无持续时间的角色返回 {@code {0, 0}}（客户端黄圆不显示）。</p>
     *
     * <p><b>支持情况</b>：</p>
     * <ul>
     *   <li>role_02 修女（60s 不被敌对生物锁定）：{@code NunSkillAdapter.activeDurationForHud} ✓</li>
     *   <li>role_04 吸血鬼（力量+吸血 90s）：{@link MobEffects#DAMAGE_BOOST} ✓</li>
     *   <li>role_09 暗影猎手（副技能就绪黄圆满圆）：{@code ShadowHunterSkillAdapter.subReadyDurForHud} ✓</li>
     *   <li>role_12 占卜少女（命定结局 90s）：{@code DiceGameMod.DESTINED_ENDING} ✓</li>
     *   <li>role_15 清扫机器人（50s 移速/护甲/骰点）：读 {@code dice_game_sweeper_active_until} ✓</li>
     *   <li>role_17 青春少女（坐骑 90s）：读所骑 {@link YouthMountEntity} 的 {@code tickCount} ✓</li>
     *   <li>role_14 女王（临时方块筹码）：读 {@code QueenTempChip.KEY_UNTIL} ✓</li>
     *   <li>role_22 小狐狸（追击 90s）：读 {@code ChaseBuff.remainingTicks} ✓</li>
     * </ul>
     */
    private static int[] computeDur(ServerPlayer player) {
        int role = RoleEquip.equipped(player);   // 1 起算
        switch (role) {
            case 2:
                return com.besson.dice_game.data.role.NunSkillAdapter.activeDurationForHud(player);
            case 4:
                return durFromEffect(player, MobEffects.DAMAGE_BOOST, 90 * 20);
            case 9:
                return com.besson.dice_game.data.role.ShadowHunterSkillAdapter.subReadyDurForHud(player);
            case 12:
                return durFromEffect(player, DiceGameMod.DESTINED_ENDING, 90 * 20);
            case 15: {
                var srv15 = player.getServer();
                long now15 = srv15 != null ? srv15.overworld().getGameTime() : player.level().getGameTime();
                long until15 = player.getPersistentData().getLong("dice_game_sweeper_active_until");
                if (until15 > now15) {
                    int total15 = com.besson.dice_game.data.role.SweeperSkillAdapter.ACTIVE_SECONDS * 20;
                    return new int[]{ (int) Math.min(total15, until15 - now15), total15 };
                }
                return new int[]{0, 0};
            }
            case 17:
                return durFromMount(player);
            case 22:
                // 小狐狸：追击加成（自身 50% 攻防，90s = 1800 tick）剩余时长。
                return new int[]{ com.besson.dice_game.combat.chase.ChaseBuff.remainingTicks(player), 90 * 20 };
            case 26:
                // 巨力怪神：优先显示主动二段 3s 待发窗口黄圆，否则回退强化路障 60s（+2 攻/+2 甲）黄圆。
                return com.besson.dice_game.data.role.TitanSkillAdapter.hudDuration(player);
            case 14: {
                // 女王：临时方块筹码持续 TEMP_CHIP_SECONDS（读 QueenTempChip 的 NBT 到期时刻）。
                long now14 = player.level().getGameTime();
                long until14 = player.getPersistentData().getLong(
                        com.besson.dice_game.data.role.QueenTempChip.KEY_UNTIL);
                if (until14 > now14) {
                    int total14 = com.besson.dice_game.data.role.QueenSkillAdapter.TEMP_CHIP_SECONDS * 20;
                    return new int[]{ (int)(until14 - now14), total14 };
                }
                return new int[]{0, 0};
            }
            // 其它无持续时间的角色：不显示黄圆
            default:
                return new int[]{0, 0};
        }
    }

    /**
     * 从 MobEffect 剩余时长取 dur：有该效果就返回 {@code {剩余 tick, 总量 tick}}，没有就 {@code {0, 0}}。
     *
     * <p>{@link MobEffectInstance#getDuration()} 返回剩余 tick（1.21.1 API）。{@code MobEffectInstance}
     * 没有「初始总时长」getter，故用文案的持续秒数（{@code totalTicks}）作为总时长基准。</p>
     */
    private static int[] durFromEffect(ServerPlayer player, Holder<MobEffect> effect, int totalTicks) {
        MobEffectInstance inst = player.getEffect(effect);
        if (inst == null) {
            return new int[]{0, 0};
        }
        return new int[]{Math.max(0, inst.getDuration()), Math.max(1, totalTicks)};
    }

    /**
     * 坐骑：读玩家所骑 {@link YouthMountEntity} 的真实剩余寿命与总寿命。
     *
     * <p>M7：直接通过 {@link YouthMountEntity#getRemainingLifetimeTicks()} 与
     * {@link YouthMountEntity#getTotalLifetimeTicks()} 读取服务端真实寿命，
     * 确保呼啸摩托续杯 +50s 与读档重连后黄圆读数完全准确。</p>
     */
    private static int[] durFromMount(ServerPlayer player) {
        // ★ 2026-11-19 修复：黄圆代表「技能持续时间」，只有骑【技能卡】召唤的 full 摩托才显示。
        //   骑呼啸摩托（lite，效果牌）不是技能期间 → 黄圆不显示（返 {0,0}）。
        if (player.getVehicle() instanceof YouthMountEntity mount && !mount.isLite()) {
            int remain = Math.max(0, mount.getRemainingLifetimeTicks());
            int total = Math.max(1, mount.getTotalLifetimeTicks());
            return new int[]{Math.min(remain, total), total};
        }
        return new int[]{0, 0};
    }

    /** 主动技能当前是否在冷却中（role_07 垃圾桶被动①「若主动技能在冷却」用）。 */
    public static boolean isCooling(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        long now = nowOf(player);
        return player.getPersistentData().getLong(KEY_CD) > now;
    }

    /** 清空主动冷却（「星愿之力」等效果牌用）。 */
    public static void clearCooldown(ServerPlayer player) {
        player.getPersistentData().remove(KEY_CD);
        READY_AT.remove(player.getUUID());
        push(player);
        DiceGameMod.LOGGER.info("[技能] {} 的主动冷却被清空", player.getName().getString());
    }

    /** 副技能（潜能突破）剩余冷却 tick；0 = 可用。 */
    public static int subRemain(ServerPlayer player) {
        long now = nowOf(player);
        return (int) Math.max(0, player.getPersistentData().getLong(KEY_SUB_CD) - now);
    }

    /** 开始副技能冷却。 */
    public static void startSubCooldown(ServerPlayer player, int cdTicks) {
        long now = nowOf(player);
        int cd = Math.max(1, cdTicks);
        player.getPersistentData().putLong(KEY_SUB_CD, now + cd);
        player.getPersistentData().putInt(KEY_SUB_TOTAL, cd);
        push(player);
    }

    /**
     * 登录/重生/跨维度时把当前冷却同步给客户端（客户端表盘要用）。
     *
     * <p><b>2026-11-18 修复「进入世界不显示技能冷却」</b>：客户端表盘 {@code SkillClientState}
     * 用 {@code armed} 布尔控制 {@code visible()}，只有收到 {@code total>0 || durTotal>0 || subTotal>0}
     * 的 {@link SkillCdPayload} 才会武装；未武装时 {@code SkillHud} 整个不画。而本方法此前
     * <b>全项目零调用点</b>（javadoc 写着登录/重生同步，实际没人调），于是登录后必须按一次技能键
     * 走 {@code RoleSkills.use → push()} 表盘才出现。现在由 {@link #onLogin} / {@link #onRespawn} /
     * {@link #onChangedDimension} 三个事件补上调用点。</p>
     *
     * <p><b>守卫</b>：没装技能卡就不推 —— 否则没卡的玩家登录后会看到一个空技能环（回归）。</p>
     */
    public static void sync(ServerPlayer player) {
        if (player == null || !RoleEquip.isEquipped(player)) {
            return;   // 没装技能卡：不武装表盘
        }
        push(player);
        long now = nowOf(player);
        long due = player.getPersistentData().getLong(KEY_CD);
        if (due > now) {
            READY_AT.put(player.getUUID(), due);
            nextDue = Math.min(nextDue, due);
        }
    }

    /** 进入世界/重生/跨维度：把当前冷却推给客户端，否则表盘要等玩家按一次技能键才出现。 */
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            sync(sp);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            READY_AT.remove(sp.getUUID());
        }
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            sync(sp);
        }
    }

    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            sync(sp);
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        READY_AT.clear();
        nextDue = Long.MAX_VALUE;
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (READY_AT.isEmpty()) {
            return;
        }
        long now = GameClock.now();
        if (now <= 0L) {
            now = event.getServer().overworld().getGameTime();
        }
        if (now < nextDue) {
            return;
        }
        long next = Long.MAX_VALUE;
        var it = READY_AT.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            if (e.getValue() <= now) {
                it.remove();
                ServerPlayer p = event.getServer().getPlayerList().getPlayer(e.getKey());
                if (p != null) {
                    // §171：就绪也要带上副技能字段，否则浅蓝环会被这一包清掉
                    push(p);
                }
            } else {
                next = Math.min(next, e.getValue());
            }
        }
        nextDue = next;
    }


}
