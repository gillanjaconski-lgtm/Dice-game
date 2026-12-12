package com.besson.dice_game.chip;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 全部筹码数据表。
 *
 * <p>数据来源：{@code 素材\卡牌\遗物\遗物对应效果.txt}（2026-11-05 版）。
 * 共 54 条：疗愈 9 / 标记 8 / 通用 15 / 方块 7 / 赏金 8 / 能源 7。
 * （标记 8 = 7 条标记系 + {@code mark_magazine} 自适应弹匣，后者数据上属标记系，
 * 只是排在通用注释块里；N3 新增通用 2 + 能源 1，故总数 49 → 53；
 * 枪口补偿器新增通用 1，故总数 53 → 54。）
 * {@code 自适应弹匣}（标记，2 点）标注「暂未设计完毕」，id 预留但不注册。</p>
 *
 * <p>N3（2026-11-15）新增 3 条：{@code gen_pierce} 破甲弹（2 点·通用）、
 * {@code gen_adrenaline} 肾上腺素（3 点·通用）、{@code tech_surge} 潮涌引擎（3 点·能源）。</p>
 *
 * <p>枪口补偿器（2026-11-15）新增 1 条：{@code gen_muzzle}（2 点·通用，效果牌伤害 +2）。</p>
 */
public final class ChipDefs {

    /** 同时可装配的体系数量上限（通用系不占名额）。 */
    public static final int MAX_SYSTEMS = 2;

    /** 预留但暂不注册的 id。 */
    public static final Set<String> RESERVED_IDS = Set.of("mark_adaptive");

    /**
     * 全部筹码（含联动筹码）。
     *
     * <p><b>为什么是 ArrayList 而不是 {@code List.of(...)}</b>：联动筹码（如 Create 的
     * 「曲柄」）只有在对应模组加载时才应该存在，而 {@code ChipDefs} 是静态数据表，
     * 没法在编译期知道运行时装了哪些模组。所以改成可变列表，由
     * {@link #addCompat(ChipDef)} 在 {@code CompatManager.register()} 里追加。</p>
     *
     * <p><b>时序铁律</b>：追加必须发生在 {@code DiceGameMod} 遍历本列表注册
     * {@code CHIPS} <b>之前</b>，否则该筹码不会进 {@code DeferredRegister}，
     * 物品就永远不存在。见 {@code DiceGameMod} 静态块首行的
     * {@code CompatManager.register()} 调用。</p>
     */
    public static final List<ChipDef> ALL = new java.util.ArrayList<>(List.of(
            // ---- 疗愈（9）----
            new ChipDef("heal_tonic_nine", "chip.dice_game.heal_tonic_nine.name", ChipSystem.HEAL, 2,
            "chip.dice_game.heal_tonic_nine.desc"),
            new ChipDef("heal_tonic_ten", "chip.dice_game.heal_tonic_ten.name", ChipSystem.HEAL, 3,
            "chip.dice_game.heal_tonic_ten.desc"),
            new ChipDef("heal_stance", "chip.dice_game.heal_stance.name", ChipSystem.HEAL, 1,
            "chip.dice_game.heal_stance.desc"),
            new ChipDef("heal_soup", "chip.dice_game.heal_soup.name", ChipSystem.HEAL, 3,
            "chip.dice_game.heal_soup.desc"),
            new ChipDef("heal_bandage", "chip.dice_game.heal_bandage.name", ChipSystem.HEAL, 1,
            "chip.dice_game.heal_bandage.desc"),
            new ChipDef("heal_medkit", "chip.dice_game.heal_medkit.name", ChipSystem.HEAL, 3,
            "chip.dice_game.heal_medkit.desc"),
            new ChipDef("heal_capsule", "chip.dice_game.heal_capsule.name", ChipSystem.HEAL, 2,
            "chip.dice_game.heal_capsule.desc"),
            new ChipDef("heal_candy", "chip.dice_game.heal_candy.name", ChipSystem.HEAL, 2,
            "chip.dice_game.heal_candy.desc"),
            new ChipDef("heal_handshake", "chip.dice_game.heal_handshake.name", ChipSystem.HEAL, 2,
            "chip.dice_game.heal_handshake.desc"),
            // ---- 标记（7）----
            new ChipDef("mark_sight", "chip.dice_game.mark_sight.name", ChipSystem.MARK, 1,
            "chip.dice_game.mark_sight.desc"),
            new ChipDef("mark_danger", "chip.dice_game.mark_danger.name", ChipSystem.MARK, 1,
            "chip.dice_game.mark_danger.desc"),
            new ChipDef("mark_laser", "chip.dice_game.mark_laser.name", ChipSystem.MARK, 1,
            "chip.dice_game.mark_laser.desc"),
            new ChipDef("mark_sniper", "chip.dice_game.mark_sniper.name", ChipSystem.MARK, 3,
            "chip.dice_game.mark_sniper.desc"),
            new ChipDef("mark_knife", "chip.dice_game.mark_knife.name", ChipSystem.MARK, 2,
            "chip.dice_game.mark_knife.desc"),
            new ChipDef("mark_blade", "chip.dice_game.mark_blade.name", ChipSystem.MARK, 3,
            "chip.dice_game.mark_blade.desc"),
            new ChipDef("mark_bullet", "chip.dice_game.mark_bullet.name", ChipSystem.MARK, 2,
            "chip.dice_game.mark_bullet.desc"),
            // ---- 通用（14）----
            new ChipDef("gen_knuckle2", "chip.dice_game.gen_knuckle2.name", ChipSystem.GENERAL, 1,
            "chip.dice_game.gen_knuckle2.desc"),
            new ChipDef("gen_knuckle3", "chip.dice_game.gen_knuckle3.name", ChipSystem.GENERAL, 2,
            "chip.dice_game.gen_knuckle3.desc"),
            new ChipDef("gen_knuckle4", "chip.dice_game.gen_knuckle4.name", ChipSystem.GENERAL, 3,
            "chip.dice_game.gen_knuckle4.desc"),
            new ChipDef("gen_mouthguard", "chip.dice_game.gen_mouthguard.name", ChipSystem.GENERAL, 2,
            "chip.dice_game.gen_mouthguard.desc"),
            new ChipDef("gen_radio", "chip.dice_game.gen_radio.name", ChipSystem.GENERAL, 2,
            "chip.dice_game.gen_radio.desc"),
            new ChipDef("gen_tome", "chip.dice_game.gen_tome.name", ChipSystem.GENERAL, 2,
            "chip.dice_game.gen_tome.desc"),
            new ChipDef("gen_recycle", "chip.dice_game.gen_recycle.name", ChipSystem.GENERAL, 1,
            "chip.dice_game.gen_recycle.desc"),
            new ChipDef("gen_belt", "chip.dice_game.gen_belt.name", ChipSystem.GENERAL, 2,
            "chip.dice_game.gen_belt.desc"),
            new ChipDef("gen_hourglass", "chip.dice_game.gen_hourglass.name", ChipSystem.GENERAL, 2,
            "chip.dice_game.gen_hourglass.desc"),
            new ChipDef("gen_vip", "chip.dice_game.gen_vip.name", ChipSystem.GENERAL, 1,
            "chip.dice_game.gen_vip.desc"),
            new ChipDef("gen_wingman", "chip.dice_game.gen_wingman.name", ChipSystem.GENERAL, 3,
            "chip.dice_game.gen_wingman.desc"),
            // ---- 通用（新增）----
            // 破甲弹（2 点）：射程 +16（在 ChipHooks.cardRangeBonus），效果牌伤害额外 + 目标护甲值
            new ChipDef("gen_pierce", "chip.dice_game.gen_pierce.name", ChipSystem.GENERAL, 2,
            "chip.dice_game.gen_pierce.desc"),
            // 肾上腺素（3 点）：生命 <50% 时攻击 +8；自身发起的决斗不会被反击
            new ChipDef("gen_adrenaline", "chip.dice_game.gen_adrenaline.name", ChipSystem.GENERAL, 3,
            "chip.dice_game.gen_adrenaline.desc"),
            // 枪口补偿器（2 点）：效果牌伤害 +2（固定值，在 ChipHooks.cardDamage）
            new ChipDef("gen_muzzle", "chip.dice_game.gen_muzzle.name", ChipSystem.GENERAL, 2,
            "chip.dice_game.gen_muzzle.desc"),
            // 银行卡（2 点）：转账上限 +50%（10% → 60%），并在转账界面解锁「存储」按钮以生成可携带的银行卡物品
            new ChipDef("gen_bank_card", "chip.dice_game.gen_bank_card.name", ChipSystem.GENERAL, 2,
            "chip.dice_game.gen_bank_card.desc"),
            // ---- 方块（7）----
            new ChipDef("block_furnace", "chip.dice_game.block_furnace.name", ChipSystem.BLOCK, 1,
            "chip.dice_game.block_furnace.desc"),
            new ChipDef("block_shoes", "chip.dice_game.block_shoes.name", ChipSystem.BLOCK, 2,
            "chip.dice_game.block_shoes.desc"),
            new ChipDef("block_elytra", "chip.dice_game.block_elytra.name", ChipSystem.BLOCK, 3,
            "chip.dice_game.block_elytra.desc"),
            new ChipDef("block_totem", "chip.dice_game.block_totem.name", ChipSystem.BLOCK, 3,
            "chip.dice_game.block_totem.desc"),
            new ChipDef("block_undying", "chip.dice_game.block_undying.name", ChipSystem.BLOCK, 2,
            "chip.dice_game.block_undying.desc"),
            new ChipDef("block_bench", "chip.dice_game.block_bench.name", ChipSystem.BLOCK, 1,
            "chip.dice_game.block_bench.desc"),
            new ChipDef("block_tool", "chip.dice_game.block_tool.name", ChipSystem.BLOCK, 1,
            "chip.dice_game.block_tool.desc"),
            // ---- 赏金（8）----
            new ChipDef("bounty_mask_hero", "chip.dice_game.bounty_mask_hero.name", ChipSystem.BOUNTY, 3,
            "chip.dice_game.bounty_mask_hero.desc"),
            new ChipDef("bounty_mask_raid", "chip.dice_game.bounty_mask_raid.name", ChipSystem.BOUNTY, 2,
            "chip.dice_game.bounty_mask_raid.desc"),
            new ChipDef("bounty_coin_bag", "chip.dice_game.bounty_coin_bag.name", ChipSystem.BOUNTY, 3,
            "chip.dice_game.bounty_coin_bag.desc"),
            new ChipDef("bounty_terminal", "chip.dice_game.bounty_terminal.name", ChipSystem.BOUNTY, 1,
            "chip.dice_game.bounty_terminal.desc"),
            new ChipDef("bounty_treadmill", "chip.dice_game.bounty_treadmill.name", ChipSystem.BOUNTY, 1,
            "chip.dice_game.bounty_treadmill.desc"),
            new ChipDef("bounty_wanted", "chip.dice_game.bounty_wanted.name", ChipSystem.BOUNTY, 2,
            "chip.dice_game.bounty_wanted.desc"),
            new ChipDef("bounty_small", "chip.dice_game.bounty_small.name", ChipSystem.BOUNTY, 1,
            "chip.dice_game.bounty_small.desc"),
            new ChipDef("bounty_big", "chip.dice_game.bounty_big.name", ChipSystem.BOUNTY, 2,
            "chip.dice_game.bounty_big.desc"),
            new ChipDef("bounty_gold_block", "chip.dice_game.bounty_gold_block.name", ChipSystem.BOUNTY, 3,
            "chip.dice_game.bounty_gold_block.desc"),
            // ---- 充能（7）----
            new ChipDef("tech_generator", "chip.dice_game.tech_generator.name", ChipSystem.TECH, 3,
            "chip.dice_game.tech_generator.desc"),
            new ChipDef("tech_crank", "chip.dice_game.tech_crank.name", ChipSystem.TECH, 1,
            "chip.dice_game.tech_crank.desc"),
            new ChipDef("tech_wheel", "chip.dice_game.tech_wheel.name", ChipSystem.TECH, 1,
            "chip.dice_game.tech_wheel.desc"),
            new ChipDef("tech_tesla", "chip.dice_game.tech_tesla.name", ChipSystem.TECH, 2,
            "chip.dice_game.tech_tesla.desc"),
            new ChipDef("tech_battery", "chip.dice_game.tech_battery.name", ChipSystem.TECH, 2,
            "chip.dice_game.tech_battery.desc"),
            new ChipDef("tech_baton", "chip.dice_game.tech_baton.name", ChipSystem.TECH, 3,
            "chip.dice_game.tech_baton.desc"),
            // ---- 能源（新增）----
            // 侦测器（2 点）：开主动技能重置效果牌冷却；充能 >6 时额外耗 6 点减 60s 技能冷却
            new ChipDef("tech_surge", "chip.dice_game.tech_surge.name", ChipSystem.TECH, 2,
            "chip.dice_game.tech_surge.desc")));

    private ChipDefs() {
    }

    /**
     * {@code id → 定义} 的索引表，{@link #byId(String)} 的唯一实现。
     *
     * <p><b>为什么要这张表</b>：{@code byId} 原来是对 {@link #ALL} 做线性扫描
     * （54 条 → 52.14 ns/次）。而 {@code ChipLoadout.equipped()} 会对<b>每一个</b>已装筹码
     * 各调一次 {@code byId}，装 8 枚就是 8 × 52 ≈ 416 ns，且它被
     * {@code pointsUsed()} / {@code canEquip()} / {@code ChipAssemblyScreen} 反复调用。
     * 换成 {@code HashMap} 后 5.96 ns/次，<b>快 8.75 倍</b>（本机实测，见
     * {@code 开发日志/扩展性审查与重构方案.md} §5.2）。</p>
     *
     * <p><b>与 {@link #ALL} 的一致性铁律</b>：任何改动 {@code ALL} 的地方都必须同步维护本表。
     * 目前 {@code ALL} 的唯一写入口是 {@link #addCompat(ChipDef)}，它已经同步
     * {@code put}。新增其它写入口时必须照做，否则会出现「{@code ALL} 里有、{@code byId}
     * 查不到」的静默不一致。</p>
     *
     * <p>容量 64：当前 54 条 + Create 联动的 2 条，留一点余量避免扩容重哈希。</p>
     */
    private static final Map<String, ChipDef> BY_ID = new HashMap<>(64);

    static {
        // 静态初始化顺序：本块在 ALL 的字段初始化器之后执行（同一类里按文本顺序），
        // 所以这里 ALL 已经填好 54 条内置筹码。
        for (ChipDef d : ALL) {
            BY_ID.put(d.id(), d);
        }
    }

    /**
     * 追加一枚「联动筹码」：仅当对应模组加载时才调用。
     *
     * <p><b>必须在 {@code DiceGameMod} 遍历 {@link #ALL} 注册 {@code CHIPS}
     * 之前调用</b>（见 {@code DiceGameMod} 静态块首行的
     * {@code CompatManager.register()}）。晚于该时刻调用，物品不会被注册，
     * 但数据表里会多出一条指向不存在物品的 id —— 那种状态比不追加更糟。</p>
     *
     * <p>重复调用同一 id 会被忽略（{@code CompatManager} 的 {@code registered}
     * 标志已保证只跑一次，这里再加一层防御）。</p>
     *
     * <p><b>注意</b>：本方法会同时更新 {@link #ALL} 和索引表 {@link #BY_ID}，
     * 两者必须始终一致。绕开本方法直接往 {@code ALL} 里 {@code add} 会让
     * {@link #byId(String)} 查不到那一条。</p>
     *
     * @param def 联动筹码定义，{@code null} 忽略
     */
    public static void addCompat(ChipDef def) {
        if (def == null || BY_ID.containsKey(def.id())) {
            return;
        }
        ALL.add(def);
        BY_ID.put(def.id(), def);
    }

    /**
     * 按 id 查筹码定义。
     *
     * <p>O(1)：走索引表 {@link #BY_ID}，不再线性扫描 {@link #ALL}。</p>
     *
     * @param id 筹码 id（不含 {@code chip_} 前缀），{@code null} 返回 {@code null}
     * @return 定义；不存在返回 {@code null}（<b>不抛异常</b>，调用方都在判空）
     */
    public static ChipDef byId(String id) {
        return id == null ? null : BY_ID.get(id);
    }

    /** 某组筹码里出现的受限体系（通用 / 无体系不计）。 */
    public static Set<ChipSystem> systemsOf(Iterable<ChipDef> defs) {
        Set<ChipSystem> set = EnumSet.noneOf(ChipSystem.class);
        for (ChipDef d : defs) {
            if (d.system().restricted()) {
                set.add(d.system());
            }
        }
        return set;
    }
}
