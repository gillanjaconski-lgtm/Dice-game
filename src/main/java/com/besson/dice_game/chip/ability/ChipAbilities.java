package com.besson.dice_game.chip.ability;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.affix.AffixComponent;
import com.besson.dice_game.chip.ChipCooldowns;
import com.besson.dice_game.chip.ChipCounters;
import com.besson.dice_game.chip.ChipHooks;
import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.chip.ChipSeals;
import com.besson.dice_game.chip.layer.ChipLayerSync;
import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;
import com.besson.dice_game.combat.ArenaDamage;
import com.besson.dice_game.combat.ArenaStats;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.mobeffect.Bounty;
import com.besson.dice_game.mobeffect.Marks;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * 阶段 → 能力列表的登记表（Artifacts {@code ModDataComponents} 的三张登记表思路）。
 *
 * <p>新增一条筹码 = 新增一行 {@code register(...)}，不动派发代码、不动 tooltip 代码。
 * 第一版只登记 B1 批次（纯属性 / 进场 / 赏金层 / 护齿），其余批次按报告 §6 逐步补。</p>
 *
 * <p>本类同时是事件监听器：只为了潮涌引擎的「技能冷却延迟补减」这一个每 tick 检查
 * （空闲时 {@link #pendingCuts} 为 0，立刻返回，零开销）。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ChipAbilities {

    /** 一条绑定：筹码 id + 能力实现 */
    public record Binding(String chipId, ChipAbility ability) {
    }

    private static final Map<ChipPhase, List<Binding>> BY_PHASE = new EnumMap<>(ChipPhase.class);

    /**
     * 派发用的<b>只读快照</b>：{@link #of(ChipPhase)} 只读这个字段，不碰 {@link #BY_PHASE}。
     *
     * <p><b>为什么要有快照</b>：{@code of()} 是热路径（每次阶段派发都会调，21 个调用点），
     * 而注册是冷路径（只在初始化 / 附属模组注册时发生）。如果让热路径直接读可变的
     * {@code BY_PHASE}，就必须加锁防 {@code ConcurrentModificationException}，
     * 那是 15 ns/次的白开销。改成「冷路径重建、热路径 volatile 读」之后，
     * 热路径只剩一次 volatile 读 + 一次 map 查表，<b>零锁</b>。</p>
     *
     * <p>快照一旦发布就<b>永不修改</b>（每次重建都是新对象），所以多线程读是安全的，
     * 不需要任何同步。</p>
     */
    private static volatile Map<ChipPhase, List<Binding>> PUBLISHED = Map.of();

    /** 注册表的写锁：只保护 {@link #BY_PHASE} 的写入 + 快照重建（冷路径）。 */
    private static final Object LOCK = new Object();

    /**
     * 是否已完成内置注册。
     *
     * <p>{@code volatile}：让 {@link #of(ChipPhase)} 的幂等检查退化成一次 volatile 读
     * （≈0.07 ns）而不是一次 {@code synchronized}（≈15 ns）。</p>
     */
    private static volatile boolean initialized;

    /**
     * 批量注册模式：为 {@code true} 时 {@link #register} 不逐条重建快照。
     *
     * <p>{@link #registerBuiltins()} 里有 60 余条 {@code register(...)} 调用，
     * 若每条都重建一次 {@link #PUBLISHED}，初始化时就要白做 60 次 map 拷贝。
     * 所以内置批量注册期间关掉逐条发布，最后由 {@link #bootstrap()} 统一发布一次。</p>
     *
     * <p>只在持有 {@link #LOCK} 时读写。</p>
     */
    private static boolean bulk;


    // ---------------- N3（2026-11-15）三个新筹码的常量 ----------------

    // 肾上腺素「生命 <50% 时攻击力 +8」的数值常量（原 ADRENALINE_ATTACK = 8）
    // 已于 2026-11-17 迁到 combat/HalfHpAttribute#ADRENALINE_BONUS ——
    // 那条加成改成原版 ATTACK_DAMAGE 的属性修饰符，数值只留一处真源。

    /**
     * 肾上腺素：「本场不会被反击」标记的有效期（tick）。
     *
     * <p>覆盖最坏情况两轮（单轮 70 秒安全阀 × 2 = 140 秒）。用<b>到期时间</b>而不是布尔量：
     * 崩溃/强退不会留下永久标记，也就不需要额外的清理路径。</p>
     */
    private static final long NO_COUNTER_TICKS = 140L * 20L;

    /**
     * 肾上腺素：「不可被反击」标记的 NBT 键（{@code long}，gameTime 到期时刻）。
     *
     * <p><b>目前还没有读取方</b>：唯一能拦下反击轮的位置是
     * {@code ArenaBattle.counterAvailable()} / {@code canStartCounter()}，
     * 而 {@code ArenaBattle} 不在 N3 的改动范围（见开发日志「需后续批次」）。
     * 这里先把标记按最终形态写好，后续批次只需在 {@code counterAvailable()} 里加一行
     * {@code if (isCounterBlocked(sp)) return false;}。</p>
     */
    public static final String KEY_NO_COUNTER_UNTIL = "dice_game_no_counter_until";

    /**
     * 潮涌引擎的<b>筹码 id</b>（{@code ChipDefs} 里的那个，也是贴图文件名）。
     *
     * <p>⚠ <b>2026-11-17 起不再是印记的存储键</b>。用户裁定「印记改为跟随玩家」后，
     * 印记按<b>语义名</b>分键（{@link ChipSeals#KEY_RESET}），本常量只剩两个用途：</p>
     *
     * <ul>
     *   <li>{@code register("tech_surge", ...)} 的注册名（与 {@code ChipDefs} 对齐）；</li>
     *   <li>{@link com.besson.dice_game.seal.SealDef#RESET} 的图标来源
     *       （{@code textures/item/chip/tech_surge.png}）。</li>
     * </ul>
     *
     * <p>消耗侧（{@code EffectCards.commitUse}）<b>不再</b>读本常量判「装没装」——
     * 用户 2026-11-17：「重置印记即使卸下潮涌引擎也能生效，这是允许的」。</p>
     */
    public static final String TECH_SURGE_CHIP = "tech_surge";

    /**
     * 潮涌引擎「重置」印记的层数上限（用户 2026-11-17：「上限 1」）。
     *
     * <p>语义是「一次开技能只攒一层待用的重置」，不是「可以攒多次重置」。
     * 连开两次技能仍然只有 1 层 —— {@link ChipSeals#add} 的 {@code cap} 会钳住。</p>
     *
     * <p>⚠ 值<b>直接取自</b> {@link com.besson.dice_game.seal.SealDef#RESET} 的
     * {@code cap}，不写第二遍数字 —— 定义表是上限的唯一真源，HUD / 同步 / 发印记三处
     * 因此永远一致。改动上限只需改 {@code SealDef}。</p>
     */
    public static final int TECH_SURGE_SEAL_CAP = com.besson.dice_game.seal.SealDef.RESET.cap();

    /** 潮涌引擎：额外消耗的电量 */
    private static final int SURGE_COST = 6;
    /** 潮涌引擎：减少的主动技能冷却（60 秒 = 1200 tick） */
    private static final int SURGE_CD_CUT = 1200;
    /** 潮涌引擎：待落地的技能冷却减免（{@code int}，tick） */
    private static final String KEY_SURGE_PENDING = "dice_game_surge_pending_cut";
    /** 潮涌引擎：待落地减免的到期时刻（{@code long}，gameTime） */
    private static final String KEY_SURGE_PENDING_UNTIL = "dice_game_surge_pending_until";
    /** 潮涌引擎：待落地减免的有效期（tick）——技能一直没进冷却就丢弃，不许很久以后突然生效 */
    private static final int SURGE_PENDING_TTL = 200;

    // ---------------- O4（2026-11-15）发电机 ----------------

    /** 发电机：回电间隔（100 tick = 5 秒） */
    private static final int GENERATOR_INTERVAL = 100;
    /** 发电机：每次回的电量 */
    private static final int GENERATOR_CHARGE = 2;
    /** 发电机：筹码 id */
    private static final String GENERATOR_CHIP = "tech_generator";

    /**
     * 待落地减免的粗略计数：为 0 时每 tick 的回调直接返回（空闲零开销）。
     *
     * <p>初值取 1 而不是 0：让开服后的第一 tick 无条件扫一次，
     * 把「上次进程留下的待减免」清掉（否则计数器从 0 起步，那条记录永远不会被处理）。</p>
     */
    private static int pendingCuts = 1;

    /**
     * 主动技能冷却到期的 NBT 键。
     *
     * <p>与 {@code RoleSkills.KEY_CD} <b>同一个键</b>；那边是 {@code private}，
     * 而 {@code RoleSkills} 不在 N3 的改动范围，所以这里按字面量镜像一份。
     * 改键名时两边必须一起改（后续批次建议在 RoleSkills 里补
     * {@code reduceCooldown(player, ticks)} 把这个读写收回去）。</p>
     */
    private static final String KEY_SKILL_CD = com.besson.dice_game.data.NbtKeys.SKILL_CD;

    private ChipAbilities() {
    }

    /**
     * 取某个阶段上登记的全部能力（<b>热路径</b>：每次派发都会调）。
     *
     * <p>零锁：先读 {@code volatile initialized} 做幂等检查（≈0.07 ns），
     * 再读 {@code volatile PUBLISHED} 快照并查表。两者都不需要 {@code synchronized}。</p>
     *
     * <p><b>2026-11-17 改造</b>：原来这里直接 {@code bootstrap()}，而 {@code bootstrap()}
     * 是 {@code synchronized} 的——每次派发白付 15 ns，且 {@code ChipEngine.run()} 里
     * 还额外调了一次，合计 30 ns/派发（占单次派发开销的 42%）。
     * 现在只有「首次派发」会真的进同步块，之后全部走快照读。</p>
     */
    public static List<Binding> of(ChipPhase phase) {
        if (!initialized) {
            bootstrap();
        }
        return PUBLISHED.getOrDefault(phase, List.of());
    }

    /**
     * 幂等初始化：登记全部内置筹码效果。
     *
     * <p><b>调用时机</b>：首次派发时自动触发（避免静态块顺序问题），也可由模组初始化
     * 阶段显式调用一次。重复调用无副作用。</p>
     *
     * <p><b>不再每次派发加锁</b>：{@code synchronized} 只留在本方法内部，
     * 热路径（{@link #of(ChipPhase)}）读 {@code volatile initialized} 即可跳过。</p>
     */
    public static void bootstrap() {
        if (initialized) {
            return;   // 无锁快路径：绝大多数调用走这里
        }
        synchronized (LOCK) {
            if (initialized) {
                return;
            }
            bulk = true;
            try {
                registerBuiltins();
            } finally {
                bulk = false;
            }
            // 顺序要紧：先发布快照，最后才置 initialized。
            // 反过来的话，别的线程可能看到 initialized==true 却读到空快照（Map.of()），
            // 于是首批派发静默丢掉全部内置效果。
            publish();
            initialized = true;
        }
    }

    /**
     * 登记全部内置筹码效果（只在 {@link #bootstrap()} 的同步块里调一次）。
     *
     * <p>从原 {@code bootstrap()} 原样搬出来，逻辑一字未改。</p>
     */
    private static void registerBuiltins() {
        registerPhaseS0Engage();
        registerPhaseS4bAttack();
        registerPhaseS4eHit();
        registerPhaseS10Tick();
        registerPhaseS4cDefend();
        registerPhaseS9Passive();
        registerPhaseS7Layer();
        registerPhaseS1Dice();
        registerPhaseS4eTaken();
        registerPhaseS2CardGain();
        registerPhaseS2CardUse();
        registerPhaseS2Eat();
        registerPhaseS4ePost();
        registerPhaseS2SkillCast();
        registerPhaseS3Spare();
    }

    /** 内置注册 · S0_ENGAGE 阶段 */
    private static void registerPhaseS0Engage() {
        // ---------------- S0：进入决斗 ----------------
        // 光灵箭（原悬赏令）：
        //   ① 加攻定格与冷却解耦：每次进入决斗无条件按当前赏金层数刷新定格值（向上取整，1 层赏金也给 +1）；
        //   ② 向敌对生物发起决斗且目标未持悬赏、冷却就绪时施加 60 秒悬赏（冷却 90 秒）。
        register("bounty_wanted", ChipPhase.S0_ENGAGE, ctx -> {
            int lv = LayerStore.get(ctx.player, LayerKind.BOUNTY);
            ctx.player.getPersistentData().putInt("dice_game_wanted_atk", (lv + 3) / 4);
            if (ctx.target == null || !(ctx.target instanceof net.minecraft.world.entity.monster.Enemy)) {
                return;
            }
            if (Bounty.has(ctx.target)) {
                return;
            }
            if (!ready(ctx.player, "bounty_wanted", 1800)) {
                return;
            }
            Bounty.apply(ctx.target, 60);
        });

        // 随身小刀（紫·普通瞄具）：进入决斗对目标 +1 标记
        register("mark_knife", ChipPhase.S0_ENGAGE, ctx -> addMark(ctx.player, ctx.target, 1));

        // 危险刀刃（金·鹰眼瞄具）：进入决斗 +1 标记
        register("mark_blade", ChipPhase.S0_ENGAGE, ctx -> addMark(ctx.player, ctx.target, 1));

        // 手摇发电机（蓝）：发起决斗时 +1 电量
        register("tech_crank", ChipPhase.S0_ENGAGE,
                ctx -> LayerStore.add(ctx.player, LayerKind.CHARGE, 1));

        // 手摇发电机（蓝）：电量 > 7 时攻击力 +2
        //
        // 【2026-11-17 迁走】文案「电量层数＞7时攻击力+2」没有决斗限定 →
        //   按用户裁定「攻击力加成默认加到原版」，改挂 ATTACK_DAMAGE 属性修饰符，
        //   原版近战也生效。实现见 ChipPassives#refreshTechCrank
        //   （条件型，电量层数变化时由 ChipLayerSync#push 重挂）。
        //   ⚠ 这里<b>必须保持删除状态</b>：若再 ctx.addAttack(2)，
        //   属性 +2 与面板 +2 会叠加成 +4。
        // 肾上腺素（金·通用，N3）：自身发起的决斗不会被反击
        // 只在「自己是发起方」的进场时刻打标记（S0 只在 ArenaBattle.start 里派发，
        // 而 start 的 player 恒为发起方），标记带到期时间，不会跨场残留。
        register("gen_adrenaline", ChipPhase.S0_ENGAGE, ctx -> {
            long until = ctx.player.level().getGameTime() + NO_COUNTER_TICKS;
            ctx.player.getPersistentData().putLong(KEY_NO_COUNTER_UNTIL, until);
            DiceGameMod.LOGGER.info("[筹码] 肾上腺素：{} 本场不可被反击（至 gameTime {}）",
                    ctx.player.getName().getString(), until);
        });

        // ---------------- S9：装备变化时的一次性占位 ----------------
        // 小袋金币 / 大袋金币的层数已改为「筹码自带」（LayerStore 的基础段），不在这里加。
        // 见 2026-11-10 企划 §5：装备即生效，卸下即减少。

        // ---------------- S0：星斗场进场额外攻击定格（不写 ATTACK_DAMAGE，走 S4B 参与开场 0.3s 跳变） ----------------
        // 金苹果（原九全大补丸）：决斗中额外 +等于疗愈层数的攻击力（进场定格，战后清理）
        register("heal_tonic_nine", ChipPhase.S0_ENGAGE, ctx ->
                ctx.player.getPersistentData().putInt("dice_game_tonic_nine_atk",
                        Math.max(0, LayerStore.get(ctx.player, LayerKind.HEAL))));

        // 秒仁斧（原破损金币袋）：额外 +「金币数×10%」攻击力，之后扣掉等于赏金层数的金币
        register("bounty_coin_bag", ChipPhase.S0_ENGAGE, ctx -> {
            int coins = Math.max(0, Coins.get(ctx.player));
            // 加攻走「额外加攻」段（S4B），不走属性修正器，才能在第二段动画里跳出来
            ctx.player.getPersistentData().putInt("dice_game_coinbag_atk",
                    (int) Math.ceil(coins * 0.1D));
            int layers = LayerStore.get(ctx.player, LayerKind.BOUNTY);
            Coins.take(ctx.player, Math.min(coins, layers));
        });

    }

    /**
     * PvP 守方对称进场定格：仅执行不带「发起决斗」限定的进场额外攻击定格
     * （金苹果、秒仁斧、光灵箭定格），不误触发仅限发起方的禁反击/充能/施加悬赏或标记。
     */
    public static void engageDefender(ServerPlayer defender, LivingEntity opponent) {
        if (defender == null || defender.isRemoved()) {
            return;
        }
        List<String> equipped = ChipLoadout.equippedIds(defender);
        if (equipped.contains("heal_tonic_nine")) {
            defender.getPersistentData().putInt("dice_game_tonic_nine_atk",
                    Math.max(0, LayerStore.get(defender, LayerKind.HEAL)));
        }
        if (equipped.contains("bounty_wanted")) {
            int lv = LayerStore.get(defender, LayerKind.BOUNTY);
            defender.getPersistentData().putInt("dice_game_wanted_atk", (lv + 3) / 4);
        }
        if (equipped.contains("bounty_coin_bag")) {
            int coins = Math.max(0, Coins.get(defender));
            defender.getPersistentData().putInt("dice_game_coinbag_atk",
                    (int) Math.ceil(coins * 0.1D));
            int layers = LayerStore.get(defender, LayerKind.BOUNTY);
            Coins.take(defender, Math.min(coins, layers));
        }
    }

    /** 决斗结束统一清理 S0 进场定格键，防止跨场/反击轮残留旧值。 */
    public static void clearBattleSnapshots(ServerPlayer player) {
        if (player == null) {
            return;
        }
        var data = player.getPersistentData();
        data.remove("dice_game_tonic_nine_atk");
        data.remove("dice_game_coinbag_atk");
        data.remove("dice_game_wanted_atk");
    }

    /** 内置注册 · S4B_ATTACK 阶段 */
    private static void registerPhaseS4bAttack() {
        // 金苹果（原九全大补丸）：进场定格的疗愈层数加攻
        register("heal_tonic_nine", ChipPhase.S4B_ATTACK,
                ctx -> ctx.addAttack(ChipFormulaValues.tonicNineAttack(ctx.player)));

        // 光灵箭（原悬赏令）：决斗中目标带悬赏 -> 自身每 4 点赏金 +1 攻击力
        register("bounty_wanted", ChipPhase.S4B_ATTACK,
                ctx -> ctx.addAttack(ChipFormulaValues.wantedAttack(ctx.player, ctx.target)));

        // ---------------- S4b：攻方增伤 ----------------
        // 标记附加Ⅱ（原危险刀刃）：本场额外 +标记层数×2 攻击
        register("mark_blade", ChipPhase.S4B_ATTACK,
                ctx -> ctx.addAttack(ChipFormulaValues.markBladeAttack(ctx.target)));

        // 秒仁斧（原破损金币袋）：进场定格的金币 10% 加攻
        register("bounty_coin_bag", ChipPhase.S4B_ATTACK,
                ctx -> ctx.addAttack(ChipFormulaValues.coinBagAttack(ctx.player)));

    }

    /** 内置注册 · S4E_HIT 阶段 */
    private static void registerPhaseS4eHit() {
        // 悬赏令：击杀带悬赏目标 -> +1 赏金
        register("bounty_wanted", ChipPhase.S4E_HIT, ctx -> {
            if (ctx.target == null || !Bounty.has(ctx.target)) {
                return;
            }
            // 文案：攻击命中带悬赏目标即 +1 赏金（闪避成功不加，0 伤害也加）
            LayerStore.add(ctx.player, LayerKind.BOUNTY, 1);
        });

    }

    /** 内置注册 · S10_TICK 阶段 */
    private static void registerPhaseS10Tick() {
        // 激光瞄具（蓝·标靶）：攻击力 +1 —— 属性修正器在 ChipPassives（mark_laser → ATTACK_DAMAGE +1.0），
        // 与二指指虎 gen_knuckle2 同一套常驻修正器，这里不重复加，否则会双计。
        // 激光瞄具（蓝·标靶）：每 60 秒对 30 米内随机目标施加 1 层标记
        register("mark_laser", ChipPhase.S10_TICK, ctx -> {
            if (!ready(ctx.player, "mark_laser", 1200)) {
                return;   // 1200 tick = 60 秒
            }
            // 30 米内随机一个生物（排除自己）。inflate(30) 出来的包围盒角落会超过 30 米，
            // 所以再用 distanceToSqr <= 900（30²）筛一次，保证「30 米内」是圆的不是方的。
            List<LivingEntity> cands = ctx.player.serverLevel().getEntitiesOfClass(
                    LivingEntity.class,
                    ctx.player.getBoundingBox().inflate(30.0D),
                    e -> e != ctx.player && com.besson.dice_game.combat.ArenaTargets.isHarmableBy(ctx.player, e)
                            && e.distanceToSqr(ctx.player) <= 900.0D);
            if (cands.isEmpty()) {
                return;
            }
            LivingEntity target = cands.get(ctx.player.getRandom().nextInt(cands.size()));
            addMark(ctx.player, target, 1);
        });

    }

    /** 内置注册 · S4C_DEFEND 阶段 */
    private static void registerPhaseS4cDefend() {
        // 护齿 / 肾上腺素的「生命 < 50% 时攻击力 +4 / +8」<b>已迁出本类</b>（2026-11-17）。
        //
        // 【用户裁定】所有的攻击力增加类说明，只要没有明确表示「星斗场内/决斗时」，
        //   均为直接加到原版上。护齿与肾上腺素的文案都只写「生命值低于50%时，攻击力+N」，
        //   没有决斗限定 → 必须挂到原版 ATTACK_DAMAGE，原版近战也生效。
        //
        // 原实现是 ctx.addAttack(4) / ctx.addAttack(8)，只进 BattleState.atkAtk，
        // 也就是只影响星斗场面板伤害，原版左键完全拿不到 —— 与修女「满血 +4」是同一个 bug。
        //
        // 新实现：combat/HalfHpAttribute（属性修饰符，ADD_VALUE +4 / +8）
        //         + combat/HalfHpEvents（受伤/回血/登录/重生/换维度/潜能到期 驱动）
        // 数值常量也搬过去了（HalfHpAttribute.MOUTHGUARD_BONUS / ADRENALINE_BONUS），
        // 只留一处真源。这里<b>必须保持删除状态</b>：若再 addAttack，
        // 属性 +4 与面板 +4 会叠加成 +8（修女那次已经踩过同一个坑）。
        //
        // ⚠ 护齿的「受到伤害 -1」<b>不动</b>：那是防御效果，见下面的 S4c 段。
        // 破甲弹（紫·通用，N3）：效果牌伤害额外 + 目标护甲值
        //
        // 【N4 已合并，这里不再注册任何阶段】
        //   N3 为了不动 ChipHooks（那是 N2 的改动范围），在 S4E_POST 里「补一刀」等价实现：
        //   牌本身打一次，破甲再 hurt() 一次。代价是伤害数字分两段跳，而且必须手动清
        //   invulnerableTime 才能让第二下不被无敌帧吃掉。
        //   N4 把加成搬进了 {@code ChipHooks.cardDamage}（与狙击枪那段并排），
        //   算法直接用 {@link #pierceBonus}，两段合成一次 ArenaDamage.apply ——
        //   所以下面这段 S4E_POST 注册<b>必须保持删除状态</b>，否则护甲值会被算两遍。

        // ---------------- S4c：守方减伤 ----------------
        // 护齿（紫·磨刀石）：生命 < 50% 时受到伤害 -1
        register("gen_mouthguard", ChipPhase.S4C_DEFEND,
                ctx -> ctx.addFlat(ChipFormulaValues.mouthguardFlat(ctx.player)));

    }

    /** 内置注册 · S9_PASSIVE 阶段 */
    private static void registerPhaseS9Passive() {
        // 十全大补丸（金·美工刀）：决斗内外都 +等于疗愈层数的攻击力（常驻加成，层数变化时重算）
        register("heal_tonic_ten", ChipPhase.S9_PASSIVE, ctx -> ChipBattleBuffs.refreshTonicTen(ctx.player));

    }

    /** 内置注册 · S7_LAYER 阶段 */
    private static void registerPhaseS7Layer() {
        register("heal_tonic_ten", ChipPhase.S7_LAYER, ctx -> ChipBattleBuffs.refreshTonicTen(ctx.player));

    }

    /** 内置注册 · S1_DICE 阶段 */
    private static void registerPhaseS1Dice() {
        // ---------------- S1：骰点累计 ----------------
        // 充电跑轮（蓝）：每 6 骰点 +1 电量
        register("tech_wheel", ChipPhase.S1_DICE, ctx -> {
            int gain = ChipCounters.addAndFold(ctx.player, "dice_charge", ctx.dice, 6);
            if (gain > 0) {
                LayerStore.add(ctx.player, LayerKind.CHARGE, gain);
            }
        });

        // 测重压力板（原赏金跑步机）：每累计 8 地块骰点 +1 赏金；地块骰点为 8 时 +8 金币（受赏金加成）
        register(ChipCounters.PLATE_ID, ChipPhase.S1_DICE, ctx -> {
            if (ctx.dice <= 0) {
                return;
            }
            int gain = ChipCounters.addPlateDice(ctx.player, ctx.dice);
            boolean granted = LayerStore.addPlateBounty(ctx.player, gain);
            // 兑得赏金时 LayerStore 已推送完整快照。未满一层或被木克土限制时也要刷新余数。
            if (!granted && ctx.dice % ChipCounters.PLATE_STEP != 0) {
                ChipLayerSync.push(ctx.player);
            }
            if (ctx.dice == 8) {
                Coins.add(ctx.player, com.besson.dice_game.data.BountyFormula.apply(ctx.player, 8));
            }
        });

    }

    /** 内置注册 · S4E_TAKEN 阶段 */
    private static void registerPhaseS4eTaken() {
        // ---------------- S4e：挨打方 ----------------
        // 盾牌（原防御立场）：受到伤害时 +1 疗愈；决斗中受到伤害改为 +2 疗愈，并固定 +3 金币（不受赏金加成）
        register("heal_stance", ChipPhase.S4E_TAKEN, ctx -> {
            boolean dueling = com.besson.dice_game.combat.duel.DuelTag.isDueling(ctx.player);
            LayerStore.add(ctx.player, LayerKind.HEAL, dueling ? 2 : 1);
            if (dueling) {
                Coins.add(ctx.player, 3);
            }
        });

    }

    /** 内置注册 · S2_CARD_GAIN 阶段 */
    private static void registerPhaseS2CardGain() {
        // ---------------- S2 使用卡牌 ----------------
        // 健康胶囊（紫·维生素药丸）：获得新卡牌时 +1 疗愈
        register("heal_capsule", ChipPhase.S2_CARD_GAIN,
                ctx -> LayerStore.add(ctx.player, LayerKind.HEAL, 1));

    }

    /** 内置注册 · S2_CARD_USE 阶段 */
    private static void registerPhaseS2CardUse() {
        // 美味糖果（紫·可口糖果）：使用效果牌 +1 饱食 +1 饱和 +1 疗愈；饱食满则消耗 4 饱食重置冷却
        register("heal_candy", ChipPhase.S2_CARD_USE, ctx -> {
            LayerStore.add(ctx.player, LayerKind.HEAL, 1);
            var food = ctx.player.getFoodData();
            int lv = food.getFoodLevel();
            if (lv >= 20) {
                // 先 peek 闸门再扣饱食：本 tick 已被更高优先级（效果牌自身 / 同为疗愈的筹码）
                // 拿下时不再白扣 4 点饱食（用户 2026-11-17：避免浪费）
                if (!ChipHooks.canTakeReset(ctx.player, "heal_candy")) {
                    return;
                }
                food.setFoodLevel(16);
                com.besson.dice_game.chip.ChipHooks.clearCardCooldown(ctx.player, "heal_candy");
                return;
            }
            food.setFoodLevel(Math.min(20, lv + 1));
            food.setSaturation(Math.min(food.getFoodLevel(), food.getSaturationLevel() + 1.0F));
        });

        // 回收利用（蓝·小猪存钱罐）：每用 2 张效果牌得 3 金币
        register("gen_recycle", ChipPhase.S2_CARD_USE, ctx -> {
            int times = ChipCounters.addAndFold(ctx.player, "cards_used", 1, 2);
            if (times > 0) {
                Coins.add(ctx.player, 3 * times);
            }
        });

        // 狙击枪（标记·紫）：使用<b>任何</b>效果牌后重置效果牌冷却，该重置自身 60 秒冷却。
        // ★ 2026-11-21 用户裁定 A 方案：走 S2_CARD_USE（用任何效果牌即触发），与猎人腰带同口径；
        //   原实现挂在 S4E_POST + postDamage>0（必须用伤害牌打中）与文案「使用效果牌后重置冷却」不符。
        //   优先级 5（> 猎人腰带4），保留闸门：同 tick 被更高优先级抢先时本次不触发，避免浪费。
        //   ★ 2026-11-21：注册顺序已按优先级降序（美糖6→狙击5→腰带4），保证同 tick 只有最高优先的真正 ready+清冷却。
        register("mark_sniper", ChipPhase.S2_CARD_USE, ctx -> {
            if (!ChipHooks.canTakeReset(ctx.player, "mark_sniper")) {
                return;
            }
            if (ready(ctx.player, "mark_sniper", 1200)) {
                ChipHooks.clearCardCooldown(ctx.player, "mark_sniper");
            }
        });

        // 猎人腰带（紫·大背包）：效果牌冷却 -50%（乘算，见 EffectCards.sharedCooldownTicks）
        // + 用牌后立刻重置效果牌冷却，该重置自身冷却 60 秒（1200 tick）。
        // O2 核对：冷却 -50% 早已实现；重置也有；但重置的 CD 原来是 600（30 秒），
        // 与用户「冷却60s」不符，这里改成 1200。
        register("gen_belt", ChipPhase.S2_CARD_USE, ctx -> {
            // 先 peek 闸门再 ready：ready 会立刻起 1200 tick 自身冷却，若本 tick 已被
            // 更高优先级拿下，白起一次 60 秒冷却就是纯浪费（用户 2026-11-17）
            if (!ChipHooks.canTakeReset(ctx.player, "gen_belt")) {
                return;
            }
            if (ready(ctx.player, "gen_belt", 1200)) {
                ChipHooks.clearCardCooldown(ctx.player, "gen_belt");
            }
        });

        // 对讲机（紫·智能手表）：用牌后获得 1 张随机卡牌（CD 60 秒）
        register("gen_radio", ChipPhase.S2_CARD_USE, ctx -> {
            if (ready(ctx.player, "gen_radio", 1200)) {
                ChipHooks.giveRandomCard(ctx.player);
            }
        });

        // 古老典籍（紫）：用牌 +1 印记，满 3 清空并给回「最后使用的那张牌」（保留清洗后的原卡词条）
        register("gen_tome", ChipPhase.S2_CARD_USE, ctx -> {
            if (ctx.cardId != null) {
                var pdata = ctx.player.getPersistentData();
                pdata.putString("dice_game_chip_last_card", ctx.cardId);
                AffixComponent toSave = ctx.cardAffix == null ? AffixComponent.EMPTY : ctx.cardAffix;
                if (toSave.isEmpty() && toSave.maxSlots() == AffixComponent.DEFAULT_MAX_SLOTS) {
                    pdata.remove("dice_game_chip_last_card_affix");
                } else {
                    AffixComponent.CODEC.encodeStart(NbtOps.INSTANCE, toSave)
                            .result()
                            .ifPresent(tag -> pdata.put("dice_game_chip_last_card_affix", tag));
                }
            }
            int done = ChipCounters.addAndFold(ctx.player, "tome_marks", 1, 3);
            if (done > 0) {
                var pdata = ctx.player.getPersistentData();
                String last = pdata.getString("dice_game_chip_last_card");
                if (!last.isEmpty()) {
                    AffixComponent affix = AffixComponent.EMPTY;
                    if (pdata.contains("dice_game_chip_last_card_affix", Tag.TAG_COMPOUND)) {
                        affix = AffixComponent.CODEC.parse(NbtOps.INSTANCE,
                                        pdata.getCompound("dice_game_chip_last_card_affix"))
                                .result()
                                .orElse(AffixComponent.EMPTY);
                    }
                    ChipHooks.giveCard(ctx.player, last, affix);
                }
            }
        });

    }

    /** 内置注册 · S2_EAT 阶段 */
    private static void registerPhaseS2Eat() {
        // 胡萝卜（蓝）：自身进食后 +2 疗愈（CD 50 秒 = 1000 tick）
        register("heal_bandage", ChipPhase.S2_EAT, ctx -> {
            if (ready(ctx.player, "heal_bandage", 1000)) {
                LayerStore.add(ctx.player, LayerKind.HEAL, 2);
            }
        });

        // 金胡萝卜（金）：自身进食后 +6 疗愈（CD 50 秒 = 1000 tick）
        register("heal_medkit", ChipPhase.S2_EAT, ctx -> {
            if (ready(ctx.player, "heal_medkit", 1000)) {
                LayerStore.add(ctx.player, LayerKind.HEAL, 6);
            }
        });

        // 锅气浓汤（金·大碗炖肉）：自身进食 → 平面 6 米内玩家各 +1 饱食 +1 生命 +1 疗愈（CD 5 秒）
        // 决斗中 heal() 会被 DuelHealGate 压成 0，但饱食与疗愈层数照给（规则只管「回血」）。
        register("heal_soup", ChipPhase.S2_EAT, ctx -> {
            if (!ready(ctx.player, "heal_soup", 100)) {
                return;
            }
            for (ServerPlayer other : ctx.player.level().getEntitiesOfClass(
                    ServerPlayer.class, ctx.player.getBoundingBox().inflate(6.0D))) {
                var food = other.getFoodData();
                food.setFoodLevel(Math.min(20, food.getFoodLevel() + 1));
                other.heal(1.0F);
                LayerStore.add(other, LayerKind.HEAL, 1);
                // 握手协议：治疗其他玩家也要触发（双方同持才生效）
                com.besson.dice_game.chip.ChipTransfer.onHealOther(ctx.player, other);
            }
        });

    }

    /** 内置注册 · S4E_POST 阶段 */
    private static void registerPhaseS4ePost() {
        // ---------------- S4e 用牌造成伤害：标记三件套 + 僚机 ----------------
        // 标记瞄具（蓝·标记喷灌）：效果牌造成伤害时对目标 +1 标记
        register("mark_sight", ChipPhase.S4E_POST, ctx -> {
            if (ctx.cardId != null && ctx.postDamage > 0) {
                addMark(ctx.player, ctx.target, 1);
            }
        });

        // 魔术子弹（紫·魔法箭袋）：目标有标记时 +1 标记并复制该效果牌（CD 90 秒）
        //
        // 判定读 ctx.preMarkLayers（伤害落地之前的层数快照），不读实时层数：
        // 标记瞄具 mark_sight 也在这个阶段且登记在前，会先给目标 +1 标记。
        // 若这里读实时值，则「没标记的目标」也会被本张牌自己施加的那层骗过，
        // 变成「只要装了瞄具，子弹就必定触发」—— 与文案「若目标持有标记」不符。
        register("mark_bullet", ChipPhase.S4E_POST, ctx -> {
            if (ctx.cardId == null || ctx.postDamage <= 0 || ctx.target == null) {
                return;
            }
            if (ctx.preMarkLayers <= 0) {
                return;
            }
            if (!ChipCooldowns.ready(ctx.player, "mark_bullet")) {
                return;
            }
            addMark(ctx.player, ctx.target, 1);
            ChipHooks.giveCard(ctx.player, ctx.cardId, ctx.cardAffix);
            ChipCooldowns.start(ctx.player, "mark_bullet", 1800);
        });

        // 狙击枪（金·忍术飞镖）的「用牌后清牌冷却」已移到 S2_CARD_USE（用任何效果牌即触发，
        // 见上方 registerPhaseS2CardUse 的 mark_sniper），不再挂在 S4E_POST。下面这段是自适应弹匣。
        // 自适应弹匣（金·标记）：伤害类效果牌命中带标记目标 → 清牌冷却 + 1 层印记；
        // 狙击枪的清冷却移到 S2_CARD_USE（用任何效果牌即触发，与猎人腰带同口径，2026-11-21 定）

        // 僚机（金）：造成星斗伤害后获得 1 张「激光冲击」（CD 60 秒）
        register("gen_wingman", ChipPhase.S4E_POST, ctx -> {
            if (ctx.cardId == null && ctx.postDamage > 0 && ready(ctx.player, "gen_wingman", 1200)) {
                ChipHooks.giveCard(ctx.player, DiceGameMod.CARDS_KEY_RAILGUN);
            }
        });

    }

    /** 内置注册 · S2_SKILL_CAST 阶段 */
    private static void registerPhaseS2SkillCast() {
        // ---------------- S2：角色主动技能真的放出 ----------------
        // 循声撞钟（原标记雷达）：使用技能时对自身平面 10 米内其他生物 +1 标记，并向该范围内玩家（含施法者）定向播放敲钟音效
        register("mark_danger", ChipPhase.S2_SKILL_CAST, ctx -> {
            var area = ctx.player.getBoundingBox().inflate(10.0);
            for (LivingEntity e : ctx.player.serverLevel().getEntitiesOfClass(LivingEntity.class,
                    area,
                    e -> e != ctx.player && com.besson.dice_game.combat.ArenaTargets.isHarmableBy(ctx.player, e))) {
                addMark(ctx.player, e, 1);
            }
            ClientboundSoundPacket bellPacket = new ClientboundSoundPacket(
                    BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.BELL_BLOCK),
                    SoundSource.PLAYERS,
                    ctx.player.getX(), ctx.player.getY(), ctx.player.getZ(),
                    1.0F, 1.0F,
                    ctx.player.level().getRandom().nextLong());
            for (ServerPlayer listener : ctx.player.serverLevel().getEntitiesOfClass(ServerPlayer.class,
                    area, p -> !p.isRemoved())) {
                listener.connection.send(bellPacket);
            }
        });

        // 特斯拉线圈（紫）：开技能时电量 ≥8 → 耗 8，周围 8 米 8 点星斗伤害
        register("tech_tesla", ChipPhase.S2_SKILL_CAST, ctx -> {
            if (LayerStore.get(ctx.player, LayerKind.CHARGE) < 8) {
                return;
            }
            LayerStore.spend(ctx.player, LayerKind.CHARGE, 8);
            for (LivingEntity e : ctx.player.serverLevel().getEntitiesOfClass(LivingEntity.class,
                    ctx.player.getBoundingBox().inflate(8.0),
                    e -> e != ctx.player && com.besson.dice_game.combat.ArenaTargets.isHarmableBy(ctx.player, e))) {
                int dmg = Math.max(1, (int) Math.ceil(ctx.player.getAttributeValue(
                        net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE) * 0.3D));
                ArenaDamage.apply(e, ctx.player, dmg);
            }
        });

        // 潮涌引擎（金·能源，N3）：开启主动技能时①获得 1 层「重置」印记（上限 1）；
        // ②电量 ≥6 时额外耗 6 点，减 60s 技能冷却
        //
        // 用户 2026-11-17 改版（本次）：① 从「当场重置效果牌冷却」改成「发一层印记」。
        //   原因：忍者的主动技能也是「重置效果牌冷却」，两者同 tick 撞车时只有优先级高的
        //   那个真正生效（ChipHooks 的重置闸门），潮涌引擎白白浪费一次重置机会 →
        //   忍者技能 + 潮涌引擎的收益被压缩。改成印记后两者不再竞争同一时刻：
        //   潮涌引擎的重置被<b>推迟到下一次用效果牌之后</b>结算，与忍者主动彻底错峰。
        //
        // 顺序与「落地时机」的讲究：
        //  - ① 发印记：走 ChipSeals.add(player, ChipSeals.KEY_RESET, 1, TECH_SURGE_SEAL_CAP)。
        //    ⚠ 2026-11-17 用户裁定「印记改为跟随玩家」：键是<b>语义名</b> "reset"，
        //    不是筹码 id "tech_surge"。印记存在<b>玩家身上</b>，与筹码解耦 ——
        //    卸下潮涌引擎印记仍在，将来别的筹码产生「重置」印记也进同一个池子。
        //    ⚠ 这里<b>不再</b>调 ChipHooks.canTakeReset / clearCardCooldown —— 潮涌引擎
        //    在技能时刻不再参与「同一 tick 只让一个重置」的竞争，闸门对它已无意义。
        //    消耗与重置动作全部移到 EffectCards.commitUse 末尾（用牌之后）。
        //  - ② 减技能冷却：S2_SKILL_CAST 是在技能<b>落地之后</b>派发的（GunsmithSkillAdapter 55→58 行：
        //    dispatchSkillCast 在 startCooldown 之前），所以此刻「本次技能刚挂上的冷却」已经写进
        //    dice_game_skill_cd。这里直接减 1200 tick，等价于「本次技能冷却 -60s」。
        //    若派发时冷却还没写（未来若有适配器调整顺序），则登记一笔 200 tick 内有效的
        //    「待减免」，由 SkillCastPendingCut 在下一 tick 补扣，两种顺序都能落地。
        register("tech_surge", ChipPhase.S2_SKILL_CAST, ctx -> {
            // ① 获得 1 层「重置」印记（上限 1）。已满层时 add 不叠加（cap 生效），
            //    即「两次开技能只留一层」—— 用户口径「上限 1」。
            //    ⚠ 键是语义名 ChipSeals.KEY_RESET（"reset"），不是筹码 id ——
            //    用户 2026-11-17「印记改为跟随玩家」。
            int before = ChipSeals.get(ctx.player, ChipSeals.KEY_RESET);
            int now = ChipSeals.add(ctx.player, ChipSeals.KEY_RESET, 1, TECH_SURGE_SEAL_CAP);
            // 印记真的变了才推给客户端（HUD 要画「重置」图标 + 层数）。
            // 已经满层时 add 被 cap 钳住、值不变，就不必白发一个包 ——
            // 与 LayerStore 的「没有变化就一个包都不发」同一口径。
            if (now != before) {
                com.besson.dice_game.chip.layer.ChipLayerSync.push(ctx.player);
            }
            // ② 电量 ≥ 6 才额外消耗（正好 6 也触发 —— 用户 2026-11-15 明确「大于等于 6」）
            if (LayerStore.get(ctx.player, LayerKind.CHARGE) < SURGE_COST) {
                return;
            }
            int spent = LayerStore.spend(ctx.player, LayerKind.CHARGE, SURGE_COST);
            if (spent <= 0) {
                return;   // 电量全是「筹码自带的基础段」，扣不动 → 不白给冷却
            }
            boolean applied = cutSkillCooldown(ctx.player, SURGE_CD_CUT);
            DiceGameMod.LOGGER.info("[筹码] 潮涌引擎：{} 耗 {} 电量，技能冷却 -{}s（本次直接生效={}）",
                    ctx.player.getName().getString(), spent, SURGE_CD_CUT / 20, applied);
        });

    }

    /** 内置注册 · S3_SPARE 阶段 */
    private static void registerPhaseS3Spare() {
        // ---------------- S3：放过 ----------------
        // 行侠面具（金·金色飞星）：放过 → 偷目标 1 层赏金（目标没得偷就不加），击退 2，
        // 1 点星斗伤害 + 目标生命上限 ≥100 或同装不义面具时的额外伤害（CD 120 秒）
        register("bounty_mask_hero", ChipPhase.S3_SPARE, ctx -> {
            if (!ready(ctx.player, "bounty_mask_hero", 2400)) {
                return;
            }
            ctx.spareDone = true;
            stealBounty(ctx.player, ctx.target);
            knock(ctx.target, 2.0D);
            int extra = 0;
            if (ChipLoadout.equippedIds(ctx.player).contains("bounty_mask_raid")) {
                extra += 1;
            }
            if (ctx.target != null && ctx.target.getMaxHealth() >= 100.0F) {
                extra += LayerStore.get(ctx.player, LayerKind.BOUNTY);
            }
            if (ctx.target != null) {
                ArenaDamage.apply(ctx.target, ctx.player, 1 + extra);
            }
        });

        // 不义面具（紫·紫色飞星）：放过 → 偷目标 1 层赏金，击退 1，1 点星斗伤害（CD 120 秒）
        // 与行侠面具同时装备且都可用时，行侠优先、这张不触发
        register("bounty_mask_raid", ChipPhase.S3_SPARE, ctx -> {
            if (ctx.spareDone) {
                return;
            }
            if (!ready(ctx.player, "bounty_mask_raid", 2400)) {
                return;
            }
            ctx.spareDone = true;
            stealBounty(ctx.player, ctx.target);
            knock(ctx.target, 1.0D);
            if (ctx.target != null) {
                ArenaDamage.apply(ctx.target, ctx.player, 1);
            }
        });

    }


    /**
     * 面具的「偷赏金」：目标为玩家、且身上还有赏金层数时，扣掉其 1 层、自己 +1 层。
     *
     * <p>目标不是玩家、或赏金层数已为 0 时<b>什么也不做</b>（自己不获得赏金）——
     * 这是 2026-11-10 补充规则：赏金得从对方身上拿，不能凭空涨。</p>
     *
     * <p>扣层走 {@link LayerStore#drain}，所以对方「小袋赏金」带来的基础层数也会被偷走。</p>
     */
    private static boolean stealBounty(ServerPlayer self, LivingEntity target) {
        if (!(target instanceof ServerPlayer other)) {
            // 非玩家目标：没有「对方的赏金筹码」可偷，按普通赏金 +1 处理
            LayerStore.add(self, LayerKind.BOUNTY, 1);
            return true;
        }
        if (LayerStore.get(other, LayerKind.BOUNTY) <= 0) {
            return false;
        }
        // 优先从对方「生效的赏金筹码」里随机扣 1（小袋/大袋），扣不到再退回扣增量段
        boolean took = LayerStore.takeGrantRandom(other, LayerKind.BOUNTY, other.getRandom())
                || LayerStore.drain(other, LayerKind.BOUNTY, 1) > 0;
        if (!took) {
            return false;
        }
        LayerStore.add(self, LayerKind.BOUNTY, 1);
        return true;
    }

    /** 「冷却好了就放行并开始冷却」 */
    private static boolean ready(ServerPlayer player, String chipId, int cooldownTicks) {        if (player == null) {
            return false;
        }
        if (!ChipCooldowns.ready(player, chipId)) {
            return false;
        }
        ChipCooldowns.start(player, chipId, cooldownTicks);
        return true;
    }

    /** 朝「远离玩家」的方向击退 */
    private static void knock(LivingEntity target, double strength) {
        if (target == null || strength <= 0.0D) {
            return;
        }
        LivingEntity src = target.level().getNearestPlayer(target, 8.0D);
        double dx = src == null ? 0.0D : target.getX() - src.getX();
        double dz = src == null ? 0.0D : target.getZ() - src.getZ();
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1.0E-4D) {
            dx = 0.0D;
            dz = 1.0D;
            len = 1.0D;
        }
        // 原版 knockback 内部做的是 setDeltaMovement(-vec)，所以这里要传「指向玩家」的方向，
        // 实际效果才是把目标推离玩家（等价于一次正常攻击的击退）。
        target.knockback(strength, -dx / len, -dz / len);
    }

    /**
     * 注册一条筹码效果绑定。
     *
     * <p><b>供附属模组使用</b>：本方法为 {@code public}，附属模组可以在自己的初始化阶段
     * 调用它，把 {@link ChipAbility} 挂到已有的 {@link ChipPhase} 上，<b>不需要 Mixin，
     * 也不需要绕开筹码引擎自己写 NeoForge 事件监听</b>。配合
     * {@code ChipDefs.addCompat(...)}（登记数据）即可完整新增一枚筹码。</p>
     *
     * <p><b>时序</b>：推荐在首次派发（{@link #of(ChipPhase)}）之前调用，这样绑定顺序
     * 与注册顺序一致、可复现。但<b>晚于 {@code bootstrap()} 调用也是安全的</b>——
     * 本方法会重建只读快照并原子发布，正在进行的派发读的是旧快照，不会出现
     * {@code ConcurrentModificationException}，也不会丢绑定（新快照在下次派发生效）。</p>
     *
     * <p><b>线程安全</b>：写侧加锁（冷路径，只有注册时走一次）；读侧
     * （{@link #of(ChipPhase)}，热路径）读 {@code volatile} 快照，<b>零锁</b>。</p>
     *
     * <p><b>顺序即优先级</b>：同一阶段上的绑定按<b>注册先后</b>依次执行。若附属模组在
     * {@link #bootstrap()} 之前注册，则它的绑定排在内置绑定<b>之前</b>；在之后注册
     * （推荐）则排在后面。</p>
     *
     * @param chipId  筹码 id（不含 {@code chip_} 前缀），须与 {@code ChipDef.id()} 一致，
     *                否则 {@code ChipContext.has()} 永远为 {@code false}，效果不会触发
     * @param phase   触发阶段（复用现有 {@link ChipPhase}，不新增阶段）
     * @param ability 效果实现（函数式接口，可直接写 lambda）
     */
    public static void register(String chipId, ChipPhase phase, ChipAbility ability) {
        if (chipId == null || phase == null || ability == null) {
            return;
        }
        synchronized (LOCK) {
            BY_PHASE.computeIfAbsent(phase, k -> new ArrayList<>()).add(new Binding(chipId, ability));
            if (!bulk) {
                publish();   // 单条注册：立刻让热路径可见
            }
        }
    }

    /**
     * 重建只读快照并原子发布给热路径。
     *
     * <p>必须持有 {@link #LOCK} 调用。每次都是<b>新对象</b>，旧快照不会被改动，
     * 所以并发读旧快照的线程看到的永远是自洽的数据。</p>
     */
    private static void publish() {
        Map<ChipPhase, List<Binding>> snap = new EnumMap<>(ChipPhase.class);
        for (Map.Entry<ChipPhase, List<Binding>> e : BY_PHASE.entrySet()) {
            snap.put(e.getKey(), List.copyOf(e.getValue()));
        }
        PUBLISHED = snap;
    }

    private static void addMark(ServerPlayer source, LivingEntity target, int amount) {
        if (target != null && target.isAlive()) {
            Marks.add(source, target, amount);
        }
    }

    /**
     * 生命 &lt; 50%（决斗中优先看虚拟快照，避免结算前血量已被写实）。
     *
     * <p><b>2026-11-17 role_04 吸血鬼实装时提取</b>：原始判定与「视为半血」覆盖
     * 都搬到 {@link com.besson.dice_game.combat.CombatConditions}，本方法只剩转发。
     * 提取的理由是吸血鬼被动 / 潜能也要用同一条「50%」口径 —— 各写一份必然漂移。</p>
     *
     * <p><b>2026-11-17 第二次收窄</b>：护齿 +4 与肾上腺素 +8 的攻击加成已迁到
     * {@link com.besson.dice_game.combat.HalfHpAttribute}（原版属性修饰符）。
     * 本类现在只剩<b>两个</b>使用方，都在 {@code S4c} 段：</p>
     *
     * <ul>
     *   <li>护齿「受到伤害 -1」（{@code ctx.addFlat(-1)}）—— 防御效果，不是攻击力；</li>
     *   <li>（将来若有别的「半血类减伤」筹码，同样走这里。）</li>
     * </ul>
     *
     * <p><b>⚠ 这里用带覆盖的版本</b>（{@code belowHalfHpOrForced}）而不是原始判定：
     * 吸血鬼潜能的文案是「开启技能时自身血量<b>视为</b> 50% 以下」，
     * 「视为」意味着此刻<b>算作</b>半血，所以同一时刻护齿的「受到伤害 -1」也应当生效。
     * {@code HalfHpAttribute} 用的是同一个方法，两处口径一致。</p>
     *
     * <p>若用户裁定「覆盖只作用于吸血鬼自己的被动」，把这里改成
     * {@code CombatConditions.belowHalfHp(ctx.player)} 即可（一行），
     * 并同步改 {@code HalfHpAttribute#refresh} 的判定。</p>
     */
    private static boolean belowHalfHp(ChipContext ctx) {
        if (ctx.player == null) {
            return false;
        }
        return com.besson.dice_game.combat.CombatConditions.belowHalfHpOrForced(ctx.player);
    }

    /** 生命是否为满（决斗中同样看虚拟快照） */
    private static boolean isFullHp(net.minecraft.server.level.ServerPlayer player) {
        if (player == null) {
            return false;
        }
        com.besson.dice_game.combat.ArenaStats.Vitals vitals =
                com.besson.dice_game.combat.ArenaStats.get(player);
        if (vitals != null && vitals.maxHp > 0) {
            return vitals.hp >= vitals.maxHp;
        }
        return player.getHealth() >= player.getMaxHealth() - 1.0E-3F;
    }

    // ------------------------------------------------------------------
    // N3（2026-11-15）：破甲弹 / 肾上腺素 / 潮涌引擎 的支撑方法
    // ------------------------------------------------------------------

    /**
     * 目标的有效护甲值（破甲弹用）。
     *
     * <p>决斗中优先读 {@link ArenaStats} 的虚拟快照：那才是本场结算真正认的那份，
     * 直接读实体属性会和 {@code BattleRules.readStats()} 的口径漂移
     * （追击伤害的 {@code baseDef} 也是这么取的，见 ChaseEngine）。</p>
     */
    public static int armorOf(LivingEntity target) {
        if (target == null) {
            return 0;
        }
        ArenaStats.Vitals vit = ArenaStats.get(target);
        int armor = vit != null ? vit.def : (int) Math.floor(target.getAttributeValue(Attributes.ARMOR));
        return Math.max(0, armor);
    }

    /**
     * 破甲弹的伤害增量：装了 {@code gen_pierce} 就是目标护甲值，否则 0。
     *
     * <p><b>N4 已接线</b>：调用点是 {@code ChipHooks.cardDamage}（效果牌伤害的唯一出口），
     * 写法与狙击枪那一段并排，两段加成合并进同一次 {@code ArenaDamage.apply}：</p>
     * <pre>{@code
     * // 破甲弹：效果牌伤害额外 + 目标护甲值
     * dmg += ChipAbilities.pierceBonus(player, target);
     * }</pre>
     *
     * @param player 施法者（可为 null）
     * @param target 受伤目标（可为 null）
     * @return 要额外加的伤害；没装筹码或参数为空时 0
     */
    public static int pierceBonus(ServerPlayer player, LivingEntity target) {
        if (player == null || target == null) {
            return 0;
        }
        if (!ChipLoadout.equippedIds(player).contains("gen_pierce")) {
            return 0;
        }
        return armorOf(target);
    }

    /**
     * 肾上腺素的「不可被反击」判定。
     *
     * <p><b>给后续批次用</b>：目前 {@code ArenaBattle.counterAvailable()} 没有调用它，
     * 因为 {@code ArenaBattle} 不在 N3 的改动范围。接线方式见 {@link #KEY_NO_COUNTER_UNTIL}。</p>
     *
     * @return true = 该玩家本场发起的决斗不该出现反击轮
     */
    public static boolean isCounterBlocked(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        if (!ChipLoadout.equippedIds(player).contains("gen_adrenaline")) {
            return false;
        }
        long until = player.getPersistentData().getLong(KEY_NO_COUNTER_UNTIL);
        return until > 0L && player.level().getGameTime() < until;
    }

    /**
     * 直接把主动技能冷却减掉若干 tick（潮涌引擎用）。
     *
     * <p>只改 {@code dice_game_skill_cd} 这个到期时刻，并把剩余量推给客户端表盘。
     * 冷却还没开始（{@code due <= now}）时登记一笔「待减免」，由
     * {@link SkillCastPendingCut} 在下一 tick 补扣 —— 这样即便将来某个适配器把
     * {@code dispatchSkillCast} 挪到 {@code startCooldown} <b>之前</b>，效果也不会丢。</p>
     *
     * @return true = 冷却当场就被减掉了
     */
    private static boolean cutSkillCooldown(ServerPlayer player, int ticks) {
        if (player == null || ticks <= 0) {
            return false;
        }
        long now = player.level().getGameTime();
        CompoundTag data = player.getPersistentData();
        long due = data.getLong(KEY_SKILL_CD);
        if (due <= now) {
            // 冷却还没写（或已到期）：登记待减免，下一 tick 补。
            // 只在「上一笔还在有效期内」时累加 —— 已过期的旧账必须丢掉，
            // 否则玩家很久以前那次没落地的减免会跟着这次的再算一遍（多减 60s）。
            int already = data.getLong(KEY_SURGE_PENDING_UNTIL) >= now
                    ? data.getInt(KEY_SURGE_PENDING) : 0;
            data.putInt(KEY_SURGE_PENDING, already + ticks);
            data.putLong(KEY_SURGE_PENDING_UNTIL, now + SURGE_PENDING_TTL);
            pendingCuts++;
            return false;
        }
        data.putLong(KEY_SKILL_CD, Math.max(now, due - ticks));
        RoleSkills.push(player);
        return true;
    }

    /**
     * 潮涌引擎的「待减免」落地（每 tick 一次，空闲立即返回）。
     *
     * <p>为什么需要它：{@code dispatchSkillCast} 与 {@code startCooldown} 的先后
     * 目前由各 {@code RoleSkill} 适配器自己保证（枪匠是「先派发再写冷却」，
     * 小狐狸是「先写冷却再派发」），两边顺序<b>不一致</b>。只依赖其中一种顺序，
     * 另一种技能就会白扣电量却拿不到 -60s。这一层把两种顺序都兜住。</p>
     */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (pendingCuts == 0) {
            return;   // 空闲零开销
        }
        pendingCuts = 0;
        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
            CompoundTag data = player.getPersistentData();
            int pending = data.getInt(KEY_SURGE_PENDING);
            if (pending <= 0) {
                continue;
            }
            long now = player.level().getGameTime();
            if (now > data.getLong(KEY_SURGE_PENDING_UNTIL)) {
                // 超时（技能一直没进冷却）：丢弃，不许很久以后突然生效
                data.remove(KEY_SURGE_PENDING);
                data.remove(KEY_SURGE_PENDING_UNTIL);
                continue;
            }
            long due = data.getLong(KEY_SKILL_CD);
            if (due <= now) {
                pendingCuts++;   // 还没开始冷却，继续等（到 TTL 为止）
                continue;
            }
            data.putLong(KEY_SKILL_CD, Math.max(now, due - pending));
            data.remove(KEY_SURGE_PENDING);
            data.remove(KEY_SURGE_PENDING_UNTIL);
            RoleSkills.push(player);
            DiceGameMod.LOGGER.info("[筹码] 潮涌引擎：{} 的技能冷却补减 {}s（延迟落地）",
                    player.getName().getString(), pending / 20);
        }
    }

    // ---------------- O4（2026-11-15）发电机 ----------------

    /**
     * 发电机（白·发电机）：每 5 秒（100 tick）给装配者 +2 电量。
     *
     * <p>单独挂一个 {@code ServerTickEvent.Post} 监听，而不是塞进
     * {@link #onServerTick}：那个方法是潮涌引擎的「待减免」扫描，空闲时会在第一行
     * 直接 return（{@code pendingCuts == 0}），发电机挂进去就永远轮不到。
     * 分成两个监听器，两边的零开销策略互不干扰。</p>
     *
     * <p>用 {@code getTickCount() % 100} 而不是 {@code ready()}：回电是「全局节拍」，
     * 不需要每个玩家各自的 NBT 冷却。{@link LayerStore#add} 内部走 {@code get()} 的
     * {@code Math.min(cap, sum)}，所以电量到上限（默认 10、装蓄电池 20）后自然不再增长。</p>
     */
    @SubscribeEvent
    public static void onServerTickGenerator(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.getTickCount() % GENERATOR_INTERVAL != 0) {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!ChipLoadout.equippedIds(player).contains(GENERATOR_CHIP)) {
                continue;
            }
            if (LayerStore.get(player, LayerKind.CHARGE) >= LayerStore.cap(player, LayerKind.CHARGE)) {
                continue;   // 已满：不重复写 NBT / 不重复广播
            }
            LayerStore.add(player, LayerKind.CHARGE, GENERATOR_CHARGE);
        }
    }
}
