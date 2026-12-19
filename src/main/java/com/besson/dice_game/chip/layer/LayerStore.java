package com.besson.dice_game.chip.layer;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.besson.dice_game.affix.WuxingRules;
import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.chip.ability.ChipPhase;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;

/**
 * 五种层数 / 资源的统一读写口。
 *
 * <p>铁律：**只有这里能写层数**。任何能力（筹码、技能卡、地块、悬赏）想改层数都走
 * {@link #add}/{@link #set}/{@link #spend} 或 {@link #addPlateBounty}，统一夹上限与广播。</p>
 *
 * <p>赏金层数按来源相加：</p>
 * <ul>
 *   <li><b>基础段（base）</b>：来自当前装配的筹码（{@code 小袋金币 = 5}）。装备即生效、
 *       卸下即时减少，由 {@link ChipLoadout#equippedIds} 实时求和，不落盘。</li>
 *   <li><b>事件增量</b>：测重压力板已兑得的赏金单独跟随玩家存档，卸下仍保留。
 *       其余赏金增量和基础段被偷偏移由 {@link BountySessionStore} 按会话保存。
 *       疗愈 / 电量 / 方块值仍落盘到 {@link LayerKind#key()}。</li>
 * </ul>
 *
 * <p>方块值（{@code BLOCK}）按企划 §17 改为「上限由筹码提供、最高 20、未装方块系筹码时上限为 0」，
 * 值本身从 0 开始累计。</p>
 */
public final class LayerStore {

    /**
     * 疗愈 / 赏金上限（物理闸，非语义上限）。
     *
     * <p>2026-11-19 用户要求：赏金（赏金跑步机/行侠面具/袭击面具等可无上限叠加）与疗愈（史莱姆等叠加）
     * 均<b>不设上限</b>，故从 {@code 9999} 放开到 {@link Integer#MAX_VALUE}{@code - 1}（保留 1 级余量防溢出）。</p>
     */
    public static final int SOFT_CAP = Integer.MAX_VALUE - 1;
    /** 电量基础上限 */
    public static final int CHARGE_CAP = 10;
    /** 方块值绝对上限 */
    public static final int BLOCK_CAP = 20;
    /** 金克木：疗愈层数获取效率 -50% 的小数余量持久化键（避免吞单层或白送） */
    private static final String KEY_HEAL_HALF_REM = "dice_game_heal_half_rem";
    /** 测重压力板实际兑得、尚未被扣除的赏金。骰点余数由 ChipCounters 独立保存。 */
    private static final String KEY_PLATE_BOUNTY = "dice_game_plate_bounty";

    /**
     * 青春少女（role_17）<b>被动：骑乘任意摩托期间</b>的方块值上限临时加成（+6）。
     *
     * <p>决策 2 定稿：骑乘任何摩托（含主动技能 full 与效果牌「呼啸摩托」lite）+6 方块值上限
     * 归属青春少女被动，非青春少女骑呼啸摩托无此加成；下车或坐骑结束即撤销。</p>
     *
     * <p><b>★ 2026-11-21 发放口径</b>：骑上 full 摩托时还会<b>同时发放 6 点方块值</b>
     * （{@code YouthGirlSkillAdapter.MOUNT_BLOCK_GRANT}，走 {@code LayerStore.add}，同样被本上限夹住）；
     * 本常量只负责抬上限，发放逻辑不在本类。详见 {@link #skillBonusCap}。</p>
     *
     * <p><b>与 {@link com.besson.dice_game.data.role.YouthGirlSkillAdapter#DASH_COST} 的关系</b>：
     * 上限加成为 6、冲刺消耗 5，所以「坐骑存续期间的上限」至少容得下一次冲刺（6 ≥ 5）——
     * 没装方块系筹码时上限从 0 抬到 6，攒满即可冲一发，剩余 1 点。
     * 之所以不复用 {@code DASH_COST} 而写死 6：这是「上限」的独立数值（用户点名 6），
     * 下次改冲刺价时不应被动跟着改上限。</p>
     */
    public static final int YOUTH_GIRL_MOUNT_BLOCK_BONUS = 6;

    /** 筹码直接提供的层数（装备即生效） */
    private static final Map<String, EnumMap<LayerKind, Integer>> GRANTS = new HashMap<>();
    /** 筹码提高的上限 */
    private static final Map<String, EnumMap<LayerKind, Integer>> CAP_BONUS = new HashMap<>();

    /**
     * 「某个筹码自带的层数被偷掉多少」的偏移（chipId → 非正整数）。
     *
     * <p>面具要<b>从对方的某一条赏金筹码里随机扣</b>，就必须能改「这一条筹码贡献的层数」，
     * 光扣总数做不到。偏移永远是负数，{@code base} 里按 {@code max(0, grant + offset)} 求和，
     * 于是偷到 0 的筹码就是「空袋子」。</p>
     *
     * <p><b>2026-12-05：不再落盘</b>——偏移与赏金增量段一起收进
     * {@link BountySessionStore}（会话级），旧 NBT 键
     * {@code dice_game_chip_grant_offset} 只在登录时被清理，不再读写。</p>
     */

    static {
        // 赏金：基础段自带层数（金粒 +4、金锭 +7、金块！ +10、秒仁斧 +6）
        grant("bounty_small", LayerKind.BOUNTY, 4);
        grant("bounty_big", LayerKind.BOUNTY, 7);
        grant("bounty_gold_block", LayerKind.BOUNTY, 10);
        grant("bounty_coin_bag", LayerKind.BOUNTY, 6);

        // 电量上限
        bonus("tech_battery", LayerKind.CHARGE, 10);

        // 方块值上限（上限最高 20，基底 0）——数值与 lang 文案逐条对齐
        // （chip.dice_game.block_*.desc：强化熔炉 +3 / 万用工具 +4 / 随身工作台 +6 / 不灭图腾 +6）
        bonus("block_furnace", LayerKind.BLOCK, 3);
        bonus("block_shoes", LayerKind.BLOCK, 4);
        bonus("block_elytra", LayerKind.BLOCK, 12);
        bonus("block_totem", LayerKind.BLOCK, 12);
        bonus("block_undying", LayerKind.BLOCK, 6);
        bonus("block_bench", LayerKind.BLOCK, 6);
        bonus("block_tool", LayerKind.BLOCK, 4);
    }

    private LayerStore() {
    }

    private static void grant(String chipId, LayerKind kind, int amount) {
        GRANTS.computeIfAbsent(chipId, k -> new EnumMap<>(LayerKind.class)).put(kind, amount);
    }

    private static void bonus(String chipId, LayerKind kind, int amount) {
        CAP_BONUS.computeIfAbsent(chipId, k -> new EnumMap<>(LayerKind.class)).put(kind, amount);
    }

    /**
     * 追加「联动筹码」的上限加成：仅当对应模组加载时才调用。
     *
     * <p>与 {@link #grant} / {@link #bonus} 的区别只是可见性：那两个是静态块内部用的
     * private 方法，本方法是给 {@code compat/} 下的联动 dispatch 用的公开入口。</p>
     *
     * <p><b>时序</b>：必须在玩家首次查询上限之前完成（即 mod 构造期）。由
     * {@code CompatManager.register()} → {@code CreateDispatch.registerContent()}
     * 在静态初始化阶段调用，早于任何玩家登录，安全。</p>
     *
     * <p><b>未装对应模组时不会调用</b>，所以 {@code ChipLoadout} 里那条 id
     * 永远不会出现，加成也就不会生效 —— 这正是需求「未装 Create 时筹码不出现」的效果。</p>
     *
     * @param chipId 筹码 id（与 {@code ChipDefs} 里的一致）
     * @param kind   层数种类
     * @param amount 上限加成量（正数）
     */
    public static void bonusCompat(String chipId, LayerKind kind, int amount) {
        if (chipId == null || kind == null || amount <= 0) {
            return;
        }
        bonus(chipId, kind, amount);
    }

    /** 当前装配筹码提供的基础层数（赏金同步计入已装筹码的赏金词条加成） */
    public static int base(ServerPlayer player, LayerKind kind) {
        int sum = 0;
        for (String id : ChipLoadout.equippedIds(player)) {
            EnumMap<LayerKind, Integer> m = GRANTS.get(id);
            if (m != null) {
                int grant = m.getOrDefault(kind, 0);
                if (grant > 0) {
                    sum += Math.max(0, grant + grantOffset(player, id));
                }
            }
        }
        if (kind == LayerKind.BOUNTY && player != null) {
            sum += Math.max(0, com.besson.dice_game.affix.AffixSnapshot.bountyFlatBonus(player));
            sum += Math.max(0, com.besson.dice_game.data.RoleSeals.get(
                    player, com.besson.dice_game.data.RoleSeals.KEY_AFFIX_BOUNTY));
        }
        return Math.max(0, sum);
    }

    /** 该筹码自带的层数被偷掉了多少（≤0）；会话级存储，见 {@link BountySessionStore}。 */
    public static int grantOffset(ServerPlayer player, String chipId) {
        return BountySessionStore.grantOffset(player, chipId);
    }

    private static void bumpGrantOffset(ServerPlayer player, String chipId, int delta) {
        BountySessionStore.bumpGrantOffset(player, chipId, delta);
    }

    /**
     * 从玩家的「自带层数」里随机偷 1 层：在所有还剩余额的筹码里等概率抽一条。
     *
     * <p>用于面具：扣层要求落到「生效的赏金筹码」上，而不是笼统地减总数。</p>
     *
     * @return 有没有偷到（没有可偷的筹码时 false）
     */
    public static boolean takeGrantRandom(ServerPlayer player, LayerKind kind, RandomSource random) {
        List<String> pool = new ArrayList<>();
        for (String id : ChipLoadout.equippedIds(player)) {
            EnumMap<LayerKind, Integer> m = GRANTS.get(id);
            if (m == null) {
                continue;
            }
            int grant = m.getOrDefault(kind, 0);
            if (grant > 0 && grant + grantOffset(player, id) > 0) {
                pool.add(id);
            }
        }
        if (pool.isEmpty()) {
            return false;
        }
        bumpGrantOffset(player, pool.get(random.nextInt(pool.size())), -1);
        if (kind == LayerKind.BOUNTY) {
            clampChargeToCap(player, false);
        }
        ChipEngine.dispatch(ChipPhase.S7_LAYER, player, null);
        ChipLayerSync.push(player);
        return true;
    }

    private static int plateBounty(ServerPlayer player) {
        return player == null ? 0 : Math.clamp(player.getPersistentData().getInt(KEY_PLATE_BOUNTY), 0, SOFT_CAP);
    }

    /** 可扣的事件增量。赏金含压力板已兑层数与普通会话增量，两者都只计一次。 */
    public static int volatileLayers(ServerPlayer player, LayerKind kind) {
        if (kind == LayerKind.BOUNTY) {
            return (int) Math.min(SOFT_CAP, (long) plateBounty(player) + BountySessionStore.volatileLayers(player));
        }
        return Math.max(0, player.getPersistentData().getInt(kind.key()));
    }

    /** 普通增长只写会话。扣赏金先用会话增量，再扣压力板，避免被偷后重装或重登补回。 */
    private static void putVolatile(ServerPlayer player, LayerKind kind, int value) {
        if (kind == LayerKind.BOUNTY) {
            int saved = plateBounty(player);
            // drain 可从基础段透支。会话负偏移与持久层数分开，普通加层不会用存量去填偏移。
            int offset = Math.min(0, BountySessionStore.volatileLayers(player));
            int kept = Math.clamp((long) value - offset, 0, saved);
            if (kept != saved) {
                player.getPersistentData().putInt(KEY_PLATE_BOUNTY, kept);
            }
            BountySessionStore.setVolatileLayers(player, value - kept);
            return;
        }
        player.getPersistentData().putInt(kind.key(), value);
    }

    /** 显示值 = min(上限, 基础 + 增量)（在 long 中防溢出） */
    public static int get(ServerPlayer player, LayerKind kind) {
        long sum = (long) base(player, kind) + (long) volatileLayers(player, kind);
        return (int) Math.max(0L, Math.min((long) cap(player, kind), sum));
    }

    public static int cap(ServerPlayer player, LayerKind kind) {
        return switch (kind) {
            case HEAL, BOUNTY -> SOFT_CAP;
            case CHARGE -> {
                int total = CHARGE_CAP + capBonus(player, kind);
                if (player != null) {
                    total += Math.max(0, com.besson.dice_game.affix.AffixSnapshot.chargeMaxBonus(player));
                    // 土生金：每 6 层赏金提升 1 充能上限
                    if (WuxingRules.hasEarthToMetal(player)) {
                        total += get(player, LayerKind.BOUNTY) / 6;
                    }
                    // 火克金：每枚火筹码减少 10 充能上限
                    if (WuxingRules.hasFireOverMetal(player)) {
                        total -= WuxingRules.fireChipCount(player) * 10;
                    }
                }
                yield Math.max(0, total);
            }
            case BLOCK -> Math.min(BLOCK_CAP, capBonus(player, kind) + skillBonusCap(player, kind));
        };
    }

    /**
     * 土生金 / 火克金 / 装卸筹码导致充能上限变化后，若当前充能超过新上限则立刻截断并推送同步。
     */
    public static void clampChargeToCap(ServerPlayer player) {
        clampChargeToCap(player, true);
    }

    private static void clampChargeToCap(ServerPlayer player, boolean pushIfChanged) {
        if (player == null) {
            return;
        }
        int newCap = cap(player, LayerKind.CHARGE);
        int base = base(player, LayerKind.CHARGE);
        int curVol = volatileLayers(player, LayerKind.CHARGE);
        int maxVol = Math.max(0, newCap - base);
        if (curVol > maxVol) {
            putVolatile(player, LayerKind.CHARGE, maxVol);
            if (pushIfChanged) {
                ChipLayerSync.push(player);
            }
        }
    }

    /**
     * ★ 2026-11-18：技能卡提供的<b>临时</b>方块值上限加成（来源是角色技能状态，不是筹码）。
     *
     * <h2>为什么需要它</h2>
     * <p>方块值上限 = min(20, Σ方块系筹码加成)，<b>不装方块系筹码时上限为 0</b>（企划 §17）。
     * 而青春少女（role_17）的「潜能突破：坐骑期间再按主动键，消耗 5 方块值冲刺」并不要求玩家
     * 装方块系筹码 —— 于是没装方块筹码的玩家上限恒为 0 → {@code get()=0} →
     * {@code canAfford(BLOCK,5)} 恒 false → 按 T 永远无反应。这就是「潜能冲刺按 T 未生效」的根因。</p>
     *
     * <h2>用户裁定（2026-11-18，第二次修正）</h2>
     * <p>「开启技能期间的上限抬升至 6，每次冲刺消耗 5」—— 即：<b>仅在青春少女骑乘期间，
     * 额外 +6 方块值上限</b>；值本身靠被动「造成星斗伤害 +1」/ 方块回收自己攒。
     * <b>★ 2026-11-21 用户改口</b>：骑上 full 摩托时还会一次性<b>发放</b> 6 点方块值
     * （{@code YouthGirlSkillAdapter.MOUNT_BLOCK_GRANT}，不在本方法里，同样被本上限夹住）。
     * 坐骑结束即撤销，不留永久加成；与已装的方块系筹码加成<b>相加</b>（装了 block_shoes 就是 4+6=10）。</p>
     *
     * <h2>最小侵入 &amp; 对其他角色零影响（决策 2 定稿口径）</h2>
     * <p>只新增本钩子并在 {@link #cap} 的 BLOCK 分支里加一项；其余 {@link LayerKind}（疗愈/赏金/电量）
     * 完全不走这里。骑乘任何摩托（含技能 full 与呼啸摩托 lite）+6 方块值上限属于青春少女被动，
     * 非青春少女骑呼啸摩托无此加成；因此判定同时校验 {@code player.getVehicle() instanceof YouthMountEntity}
     * 与 {@code YouthGirlSkillAdapter.isYouthGirl(player)}。上车与坐骑 {@code YouthMountEntity#dismiss}
     * 时都会推一次 {@link ChipLayerSync#push}，HUD 上限即时刷新。</p>
     */
    private static int skillBonusCap(ServerPlayer player, LayerKind kind) {
        if (kind != LayerKind.BLOCK || player == null) {
            return 0;
        }
        int bonus = 0;
        // 青春少女被动：骑乘任何摩托（含技能 full 与呼啸摩托 lite）+6 方块值上限，非青春少女骑呼啸摩托无此加成
        if (player.getVehicle() instanceof com.besson.dice_game.entity.YouthMountEntity
                && com.besson.dice_game.data.role.YouthGirlSkillAdapter.isYouthGirl(player)) {
            bonus += YOUTH_GIRL_MOUNT_BLOCK_BONUS;
        }
        // 锦鲤（role_30）：每层龙鳞 +2 方块值上限（由 cap() 中的 Math.min(BLOCK_CAP, ...) 受全局 20 上限限制）
        if (com.besson.dice_game.data.RoleSeals.isKoi(player)) {
            bonus += com.besson.dice_game.data.RoleSeals.koiLayers(player) * 2;
        }
        return bonus;
    }

    private static int capBonus(ServerPlayer player, LayerKind kind) {
        int sum = 0;
        for (String id : ChipLoadout.equippedIds(player)) {
            EnumMap<LayerKind, Integer> m = CAP_BONUS.get(id);
            if (m != null) {
                sum += m.getOrDefault(kind, 0);
            }
        }
        return sum;
    }

    /** 木克土只限制新增赏金，不倒扣已有层数。 */
    private static int limitBounty(ServerPlayer player, int before, int target) {
        if (target > before && WuxingRules.hasWoodOverEarth(player)) {
            return Math.min(target, Math.max(before, get(player, LayerKind.HEAL)));
        }
        return target;
    }

    /** 只持久化本次掷骰实际获准增加的赏金。返回是否已随赏金变化推送层数快照。 */
    public static boolean addPlateBounty(ServerPlayer player, int gain) {
        if (player == null || gain <= 0) {
            return false;
        }
        int before = get(player, LayerKind.BOUNTY);
        int target = (int) Math.min(SOFT_CAP, (long) before + gain);
        int after = limitBounty(player, before, target);
        if (after <= before) {
            return false;
        }
        // 基础段被扣后再卸下，旧负偏移可能比现有层数还大。抹去低于零的部分，避免吞掉新赏金。
        if (before == 0 && BountySessionStore.volatileLayers(player) < 0) {
            BountySessionStore.setVolatileLayers(player, -base(player, LayerKind.BOUNTY) - plateBounty(player));
        }
        int saved = Math.clamp((long) plateBounty(player) + after - before, 0, SOFT_CAP);
        player.getPersistentData().putInt(KEY_PLATE_BOUNTY, saved);
        onLayerSet(player, LayerKind.BOUNTY, after);
        return true;
    }

    /**
     * 直接设值（会夹到 0..cap）。只写增量段，基础段由装备决定。
     *
     * <p><b>★ 2026-12-04</b>：{@code cap <= 0} 时<b>不落盘</b>，直接返回当前显示值（恒 0）——
     * 否则「卸下方块系筹码 → 任何一次 add → 重新装上」会把此前攒的方块值清零（见方法内注释）。
     *
     * @return 写入后的显示值
     */
    public static int set(ServerPlayer player, LayerKind kind, int value) {
        int before = get(player, kind);
        int cap = cap(player, kind);
        // ★ 2026-12-04 修复：上限为 0 时不落盘。
        //   方块值没装方块系筹码时 cap == 0，原先这里会把增量段一并写成 0 ——
        //   「卸下方块系筹码 → 挖一个方块 / 吃一口东西 / 用一张酒牌 → 重新装上」时，
        //   此前攒的方块值凭空消失；而 BlockRecovery 一直是「cap <= 0 直接 return（不记数）」，
        //   两条口径自相矛盾。上限为 0 时既加不上去、也没有可夹的显示值，直接返回即可。
        //   只有 BLOCK 会走到这里（HEAL / BOUNTY 上限是 SOFT_CAP，CHARGE 至少 10）。
        if (cap <= 0) {
            return before;
        }
        int target = Math.max(0, Math.min(cap, value));
        if (kind == LayerKind.BOUNTY) {
            target = limitBounty(player, before, target);
        }
        int base = base(player, kind);
        int vol = Math.max(0, target - base);
        int after = Math.max(0, Math.min(cap, base + vol));
        if (after == before && volatileLayers(player, kind) == vol) {
            return before;
        }
        putVolatile(player, kind, vol);
        onLayerSet(player, kind, after);
        return after;
    }

    private static void onLayerSet(ServerPlayer player, LayerKind kind, int after) {
        // 土生金：赏金变化可能改变充能上限，先截断再统一推送
        if (kind == LayerKind.BOUNTY) {
            clampChargeToCap(player, false);
        }
        ChipEngine.dispatch(ChipPhase.S7_LAYER, player, null);
        ChipLayerSync.push(player);
        // 成就：首次拿到疗愈 / 赏金层数
        if (after > 0) {
            if (kind == LayerKind.HEAL) {
                com.besson.dice_game.adv.Achievements.award(player, "healing_layer", "heal");
            } else if (kind == LayerKind.BOUNTY) {
                com.besson.dice_game.adv.Achievements.award(player, "bounty_layer", "bounty");
            }
        }
    }

    /** 加层（delta 可为负），在 long 中计算防 int 溢出，返回实际写入后的值 */
    public static int add(ServerPlayer player, LayerKind kind, int delta) {
        // 金克木：疗愈层数获取效率 -50%（通过 0.5 余量累计保证严格减半，不吞单层也不白送）
        if (kind == LayerKind.HEAL && delta > 0 && player != null && WuxingRules.hasMetalOverWood(player)) {
            var data = player.getPersistentData();
            float acc = Math.max(0.0F, data.getFloat(KEY_HEAL_HALF_REM)) + delta * 0.5F;
            int grant = (int) Math.floor(acc + 1.0E-5F);
            float rem = Math.max(0.0F, acc - grant);
            if (rem < 1.0E-4F) {
                rem = 0.0F;
            }
            data.putFloat(KEY_HEAL_HALF_REM, rem);
            if (grant <= 0) {
                return get(player, kind);
            }
            delta = grant;
        }
        long next = (long) get(player, kind) + (long) delta;
        int clamped = (int) Math.max(0L, Math.min((long) cap(player, kind), next));
        return set(player, kind, clamped);
    }

    /**
     * 创造模式下该层数是否<b>免消耗</b>（2026-11-16 需求：方块值在创造模式不消耗）。
     *
     * <p><b>只对 {@link LayerKind#BLOCK} 生效</b>，不影响电量（{@code CHARGE}）——
     * 电量走的是「蓄电池 + 技能消耗」，创造模式不扣电会直接让科技系技能无限连发，
     * 那是另一个平衡问题，不在本次需求内。</p>
     *
     * <h2>语义出处</h2>
     * <p>照 Artifacts（奇异饰品，MIT）「氦气火烈鸟」的做法。
     * {@code artifacts.component.SwimData#shouldDeplete} 的字节码是：</p>
     * <pre>
     *   isSwimming &amp;&amp; !player.isCreative() &amp;&amp; (...下潜中或带沉没效果...)
     * </pre>
     * <p>即：<b>创造模式下这个资源根本不进入「消耗」分支</b>，进度条不回退，
     * 能力可以无限使用。我们抄的正是这条语义 —— 创造模式下
     * {@link #spend} 假装扣了、实际一个点都不动。</p>
     *
     * <p>注意 Artifacts 的做法是「不消耗」，<b>不是</b>「无门槛」：
     * 它仍然要求玩家<b>装备</b>了那件饰品。对应到我们这里，
     * 「装没装方块系筹码」这个门槛保持不变（{@code cap > 0}），
     * 只有「值够不够」与「扣多少」被跳过。</p>
     */
    public static boolean isFreeInCreative(ServerPlayer player, LayerKind kind) {
        return kind == LayerKind.BLOCK && player != null && player.isCreative();
    }

    /**
     * 够不够付 {@code amount} 点（只判定，不改数据）。
     *
     * <p><b>生存模式</b>：{@code get(...) >= amount}，即真的要有这么多值。</p>
     *
     * <p><b>创造模式</b>（仅 {@link LayerKind#BLOCK}）：只要有方块系筹码
     * （{@code cap > 0}）就算够 —— 对应 Artifacts「装了饰品即可用」的语义。
     * 没装方块系筹码时 {@code cap == 0}，仍然付不出，能力不可用。</p>
     *
     * <p>所有「方块值 ≥ N」的前置判定都应改用本方法，否则创造模式下
     * 会因为值为 0 而<b>明明不消耗却用不了</b>。</p>
     */
    public static boolean canAfford(ServerPlayer player, LayerKind kind, int amount) {
        if (amount <= 0) {
            return true;
        }
        if (isFreeInCreative(player, kind)) {
            return cap(player, kind) > 0;
        }
        // 金生水：非创造模式下允许 BLOCK + CHARGE 合并判定
        if (kind == LayerKind.BLOCK && player != null && WuxingRules.hasMetalToWater(player)) {
            long total = (long) get(player, LayerKind.BLOCK) + (long) get(player, LayerKind.CHARGE);
            return total >= amount;
        }
        return get(player, kind) >= amount;
    }

    /**
     * 扣层，返回真正扣掉的量。
     *
     * <p>只扣增量段：筹码自带的基础层数不是「消耗品」，所以基础层数存在时
     * 显示值不会掉到基础层数以下。</p>
     *
     * <p><b>创造模式</b>（仅 {@link LayerKind#BLOCK}）：不改任何数据，
     * 直接返回「已扣 {@code amount}」的记账结果（前提是装了方块系筹码，
     * 见 {@link #canAfford}）。这样 {@code spend(...) < COST} 这类写法
     * 在创造模式下一律通过，而生存模式的语义完全不变。</p>
     *
     * <p><b>金生水</b>（仅非创造模式 {@link LayerKind#BLOCK}）：先扣完可用方块值，
     * 差额 1:1 由充能（{@link LayerKind#CHARGE}）代付。</p>
     */
    public static int spend(ServerPlayer player, LayerKind kind, int amount) {
        if (amount <= 0) {
            return 0;
        }
        // 创造模式：方块值免消耗（见 isFreeInCreative / canAfford）
        if (isFreeInCreative(player, kind)) {
            return cap(player, kind) > 0 ? amount : 0;
        }
        if (kind == LayerKind.BLOCK && player != null && WuxingRules.hasMetalToWater(player)) {
            int fromBlock = spendSingle(player, LayerKind.BLOCK, amount);
            int remain = amount - fromBlock;
            int fromCharge = 0;
            if (remain > 0) {
                fromCharge = spendSingle(player, LayerKind.CHARGE, remain);
            }
            return fromBlock + fromCharge;
        }
        return spendSingle(player, kind, amount);
    }

    private static int spendSingle(ServerPlayer player, LayerKind kind, int amount) {
        if (amount <= 0) {
            return 0;
        }
        int cur = get(player, kind);
        if (cur <= 0) {
            return 0;
        }
        int spent = Math.min(Math.min(cur, amount), volatileLayers(player, kind));
        if (spent <= 0) {
            return 0;
        }
        set(player, kind, cur - spent);
        return spent;
    }

    /**
     * 退还一次 {@link #spend}（失败回滚用），返回实际退回的量。
     *
     * <p><b>为什么需要它</b>：创造模式下 {@link #spend} 并没有真的扣，
     * 若回滚路径直接 {@link #add} 就会<b>凭空造出方块值</b>
     * （例如曲柄放置后被别的插件立刻拆掉，走退款分支）。
     * 所以回滚必须与扣减对称：创造模式扣的是「空气」，退的也该是「空气」。</p>
     *
     * <p>生存模式等价于 {@code add(player, kind, amount)}。</p>
     */
    public static int refund(ServerPlayer player, LayerKind kind, int amount) {
        if (amount <= 0) {
            return 0;
        }
        if (isFreeInCreative(player, kind)) {
            return 0;
        }
        add(player, kind, amount);
        return amount;
    }

    /**
     * 强行扣层（可以把「筹码自带的基础层数」一起扣掉），返回真正扣掉的量。
     *
     * <p>与 {@link #spend} 的区别：spend 只动增量段，基础层数视为不可消耗的常驻；
     * 而 drain 允许增量段写成负数，显示值因此能掉到基础层数以下。</p>
     *
     * <p>「面具偷赏金」这类<b>对抗性扣层</b>必须用它 —— 否则对方只要装着小袋赏金，
     * 基础层数永远偷不走，规则就失效了。</p>
     */
    public static int drain(ServerPlayer player, LayerKind kind, int amount) {
        int cur = get(player, kind);
        if (cur <= 0 || amount <= 0) {
            return 0;
        }
        int take = Math.min(cur, amount);
        int base = base(player, kind);
        int vol = volatileLayers(player, kind) - take;
        int floor = -base;
        if (vol < floor) {
            vol = floor;
        }
        int after = Math.max(0, base + vol);
        if (after == cur) {
            return 0;
        }
        putVolatile(player, kind, vol);
        if (kind == LayerKind.BOUNTY) {
            clampChargeToCap(player, false);
        }
        ChipEngine.dispatch(ChipPhase.S7_LAYER, player, null);
        ChipLayerSync.push(player);
        return cur - after;
    }

    /** 至少保证有 value 层（旧接口，保留给「不会随每次进战斗无限叠加」的场合） */
    public static void ensureAtLeast(ServerPlayer player, LayerKind kind, int value) {
        if (get(player, kind) < value) {
            set(player, kind, value);
        }
    }

    public static boolean has(ServerPlayer player, LayerKind kind) {
        return get(player, kind) > 0;
    }
}
