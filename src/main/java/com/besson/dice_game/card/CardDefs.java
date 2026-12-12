package com.besson.dice_game.card;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.besson.dice_game.api.card.CardKind;
import com.besson.dice_game.api.card.CardSpec;

/**
 * 卡牌数据表（战斗牌 / 效果牌）。新增内置卡牌在这里加一行即可。
 *
 * <h2>P1 起的扩展性</h2>
 * <ul>
 *   <li>{@link #ALL} 从 {@code List.of(...)}（不可变）改为 {@link ArrayList}——
 *       附属模组可通过 {@link #addCompat(CardDef)} 追加。</li>
 *   <li>{@link #byId(String)} 从线性扫 36 条改为 {@link HashMap} 查表（顺带修 P-3，
 *       52ns → 6ns 那一档）。</li>
 *   <li>{@link #RANDOM_POOL} 从 {@code Set.of(...)}（不可变）改为 {@link LinkedHashSet}——
 *       附属卡通过 {@code CardSpec.addToRandomPool(true)} 进池。</li>
 * </ul>
 *
 * <h2>P1-A：id 是完整命名空间字符串</h2>
 * <p>内置 36 张卡的 {@code id} 全部写成 {@code "dice_game:<path>"}
 * （用常量 {@link #NS} 拼，避免 36 处重复字面量）。
 * {@link #RANDOM_POOL} / {@link #NO_RANDOM} 的键同步改成完整 id。</p>
 *
 * <p><b>查表语义</b>：{@link #byId(String)} 的入参<b>可以是裸 path</b> ——
 * 它会先经 {@link CardDef#qualify(String)} 补成 {@code dice_game:<path>}。
 * 这是给「历史调用点仍写裸 id」留的兜底；新代码应当传 {@link CardDef#id()}（完整串）。
 * 要按「任意命名空间的某 path」查，用 {@link #byPath(String)}（返回 {@code null} 表示
 * 没有或<b>不唯一</b>，不猜）。</p>
 *
 * <p><b>时序铁律</b>：{@link #addCompat} 必须在 {@code DiceGameMod.registerContent}
 * 的注册循环（{@code RegisterEvent}，物品注册表）<b>之前</b>调用，否则该卡不会进
 * {@code DeferredRegister}。P1 起这个时机由 {@code RegisterEvent} 保证（不再是静态块）。
 * 与 {@code ChipDefs.addCompat} 的约定一致。</p>
 */
public final class CardDefs {

    /** 内置卡 id 前缀（{@code "dice_game:"}）。编译期常量，{@link #ALL} 初始化时可直接用。 */
    public static final String NS = CardDef.MOD_NAMESPACE + ":";

    /**
     * 随机卡池<b>白名单</b>（用户 m02899）：只有列在这里的卡会随机发。
     *
     * <p>白名单而不是黑名单：以后新增的卡默认<b>不进</b>随机池，
     * 想要进池必须显式加一行，省掉「新卡忘了排除」的维护成本。</p>
     *
     * <p>P1：改为可变集合，{@link #addToRandomPool(String)} 供附属模组追加。</p>
     * <p>P1-A：键是<b>完整 id</b>（{@code "dice_game:attack_mid"}）。</p>
     */
    public static final Set<String> RANDOM_POOL = new LinkedHashSet<>(List.of(
            NS + "attack_mid", NS + "attack_big", NS + "attack_xl", NS + "attack_extreme",
            NS + "shadow_kill", NS + "charge",
            NS + "defense_mid", NS + "defense_big", NS + "defense_xl", NS + "dodge_counter",
            NS + "roadblock", NS + "dice_point", NS + "extra_dice", NS + "feast", NS + "burger",
            NS + "donut", NS + "suspicious_stew",
            NS + "immovable", NS + "rage", NS + "kings_power", NS + "poison_heal", NS + "share_card",
            NS + "splash_strength",
            NS + "warp", NS + "destroy", NS + "laser", NS + "railgun", NS + "demolition",
            NS + "free_choice", NS + "howling_moto", NS + "targeted_assault"));

    /** 商店效果池固定名单：原有 18 张普通效果牌 + 3 张商店专属稀有牌 + 3 张新增效果牌。 */
    private static final List<String> SHOP_EFFECT_IDS = List.of(
            NS + "roadblock", NS + "dice_point", NS + "extra_dice", NS + "feast", NS + "burger",
            NS + "donut", NS + "suspicious_stew", NS + "immovable", NS + "rage", NS + "kings_power",
            NS + "poison_heal", NS + "splash_strength",
            NS + "share_card", NS + "warp", NS + "destroy", NS + "laser", NS + "railgun",
            NS + "demolition", NS + "free_choice", NS + "howling_moto", NS + "targeted_assault",
            NS + "soda", NS + "icecream", NS + "energy_combo");

    /** 原有公共随机池不变；这是专供卡牌商店的均匀效果牌池（不含白卡）。 */
    public static List<CardDef> shopEffectPool() {
        List<CardDef> out = new ArrayList<>(SHOP_EFFECT_IDS.size());
        for (String id : SHOP_EFFECT_IDS) {
            CardDef def = byId(id);
            if (def != null && def.isEffect()) {
                out.add(def);
            }
        }
        return List.copyOf(out);
    }

    /** 全部卡牌（含附属模组追加的）。P1：可变，唯一写入口是 {@link #addCompat}。 */
    public static final List<CardDef> ALL = new ArrayList<>(List.of(
            new CardDef(NS + "attack_mid", "card.dice_game.attack_mid.name", CardKind.ATTACK, 1, 1, 3),
            new CardDef(NS + "attack_big", "card.dice_game.attack_big.name", CardKind.ATTACK, 2, 2, 6),
            new CardDef(NS + "attack_xl", "card.dice_game.attack_xl.name", CardKind.ATTACK, 3, 3, 10),
            new CardDef(NS + "attack_extreme", "card.dice_game.attack_extreme.name", CardKind.ATTACK, 4, 4, 20),
            new CardDef(NS + "shadow_kill", "card.dice_game.shadow_kill.name", CardKind.ATTACK, 2, 3, 3),
            new CardDef(NS + "charge", "card.dice_game.charge.name", CardKind.ATTACK, 5, 5, 5),
            new CardDef(NS + "blast", "card.dice_game.blast.name", CardKind.ATTACK, 3, 6, 6),
            new CardDef(NS + "defense_mid", "card.dice_game.defense_mid.name", CardKind.DEFENSE, 1, 1, 3),
            new CardDef(NS + "defense_big", "card.dice_game.defense_big.name", CardKind.DEFENSE, 2, 2, 6),
            new CardDef(NS + "defense_xl", "card.dice_game.defense_xl.name", CardKind.DEFENSE, 3, 3, 10),
            new CardDef(NS + "dodge_counter", "card.dice_game.dodge_counter.name", CardKind.DEFENSE, 3, 0, 0),
            new CardDef(NS + "roadblock", "card.dice_game.roadblock.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "dice_point", "card.dice_game.dice_point.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "extra_dice", "card.dice_game.extra_dice.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "feast", "card.dice_game.feast.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "burger", "card.dice_game.burger.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "donut", "card.dice_game.donut.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "immovable", "card.dice_game.immovable.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "rage", "card.dice_game.rage.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "kings_power", "card.dice_game.kings_power.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "poison_heal", "card.dice_game.poison_heal.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "share_card", "card.dice_game.share_card.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "warp", "card.dice_game.warp.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "heal", "card.dice_game.heal.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "damage", "card.dice_game.damage.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "wish", "card.dice_game.wish.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "demolition", "card.dice_game.demolition.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "free_choice", "card.dice_game.free_choice.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "destroy", "card.dice_game.destroy.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "laser", "card.dice_game.laser.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "deterrence", "card.dice_game.deterrence.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "framed", "card.dice_game.framed.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "tome", "card.dice_game.tome.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "railgun", "card.dice_game.railgun.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "soda", "card.dice_game.soda.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "icecream", "card.dice_game.icecream.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "energy_combo", "card.dice_game.energy_combo.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "wine", "card.dice_game.wine.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "howling_moto", "card.dice_game.howling_moto.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "suspicious_stew", "card.dice_game.suspicious_stew.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "splash_strength", "card.dice_game.splash_strength.name", CardKind.EFFECT, 0, 0, 0),
            new CardDef(NS + "targeted_assault", "card.dice_game.targeted_assault.name", CardKind.EFFECT, 0, 0, 0)));

    /**
     * 完整 id → CardDef 索引（修 P-3：原来 {@link #byId} 线性扫 36 条，约 35ns/次）。
     *
     * <p>{@link #addCompat} 会同步 put，所以附属卡也能查到。</p>
     * <p>P1-A：键是<b>完整 id</b>，因此 {@code mymod:attack_mid} 与
     * {@code dice_game:attack_mid} 是两个不同的键，可以共存。</p>
     */
    private static final Map<String, CardDef> BY_ID = new HashMap<>(64);

    static {
        for (CardDef def : ALL) {
            BY_ID.put(def.id(), def);
        }
    }

    private CardDefs() {
    }

    /**
     * 追加一张卡（供附属模组 / 联动用）。
     *
     * <p><b>时序铁律</b>：必须在 {@code DiceGameMod.registerContent} 的注册循环
     * （{@code RegisterEvent}）之前调用，否则这张卡不会被注册成物品。P1 起这个时机由
     * {@code RegisterEvent} 保证（不再是静态块）。</p>
     *
     * <p>本方法同时更新 {@link #ALL} 与索引表 {@link #BY_ID}，重复 id 直接忽略
     * （与 {@code ChipDefs.addCompat} 语义一致：重复调用不报错、不覆盖）。</p>
     *
     * <p>P1-A：去重键是<b>完整 id</b>。附属的 {@code mymod:attack_mid} 不会与内置的
     * {@code dice_game:attack_mid} 冲突。</p>
     *
     * @return {@code true} = 真的加进去了
     */
    public static boolean addCompat(CardDef def) {
        if (def == null || def.id() == null || BY_ID.containsKey(def.id())) {
            return false;
        }
        ALL.add(def);
        BY_ID.put(def.id(), def);
        return true;
    }

    /**
     * 把一张卡加入随机池（附属卡要在商店 / 抽奖 / 地块奖励里出现时调）。
     *
     * <p>P1-A：入参可以是裸 path，会先补成 {@code dice_game:<path>}；
     * 附属卡请直接传完整 id（如 {@code "mymod:fireball"}）。</p>
     *
     * @return {@code true} = 新加进去的；{@code false} = 本来就在
     */
    public static boolean addToRandomPool(String id) {
        return id != null && !id.isEmpty() && RANDOM_POOL.add(CardDef.qualify(id));
    }

    /**
     * 把 {@link CardSpec} 翻译成内部 {@link CardDef} 并追加。
     *
     * <p>供 {@code card.CardBootstrap} 在消费 {@code api.CardRegistry} 的 pending 队列时调用。
     * <b>只翻译数据</b>：效果实现（{@code CardEffect}）由 {@code CardBootstrap} 单独桥接到
     * {@code card.effect.CardEffects}，因为 {@link CardDef} 不持有实现。</p>
     *
     * <p>P1-A：{@link CardSpec#id()} 是<b>裸 path</b>，这里必须用
     * {@link CardSpec#key()} 的完整串，否则附属卡的命名空间会丢。</p>
     */
    public static boolean addFromSpec(CardSpec spec) {
        if (spec == null) {
            return false;
        }
        String fullId = spec.key().toString();
        // literalText 透传给 CardDef：true 时 cn()/desc() 直接返回原文，
        // 附属模组不写 lang 文件也能正常显示（代价是不支持多语言）。
        CardDef def = new CardDef(fullId, spec.nameKey(), spec.kind(),
                spec.cost(), spec.min(), spec.max(), spec.descKey(), spec.literalText());
        if (!addCompat(def)) {
            return false;
        }
        if (spec.randomPool()) {
            addToRandomPool(fullId);
        }
        return true;
    }

    /**
     * 按 id 查；O(1)。查不到返回 {@code null}。
     *
     * <p>P1-A：入参<b>可以</b>是裸 path（会补成 {@code dice_game:<path>}），
     * 也可以是完整 id。新代码建议传 {@link CardDef#id()}。</p>
     */
    public static CardDef byId(String id) {
        return id == null || id.isEmpty() ? null : BY_ID.get(CardDef.qualify(id));
    }

    /**
     * 按<b>任意命名空间</b>下的 path 查，跨命名空间唯一时返回它。
     *
     * <p>用于「只知道 path、不知道命名空间」的历史入口（如 {@code EffectCards.giveCard}）。
     * 有多个命名空间共用同一 path 时<b>返回 {@code null}</b> 而不是随便挑一个 ——
     * 猜错会把附属的同名卡换成内置卡，比查不到更难排查。</p>
     */
    public static CardDef byPath(String path) {
        if (path == null || path.isEmpty()) {
            return null;
        }
        CardDef found = null;
        for (CardDef def : ALL) {
            if (!path.equals(def.path())) {
                continue;
            }
            if (found != null) {
                return null;      // 不唯一
            }
            found = def;
        }
        return found;
    }

    /** 按完整 id 的 {@code namespace} + {@code path} 查；O(1)。 */
    public static CardDef byKey(String namespace, String path) {
        if (namespace == null || path == null) {
            return null;
        }
        return BY_ID.get(namespace + ":" + path);
    }

    /** 随机池：只放白名单里的卡（按 {@link #ALL} 的声明顺序）。 */
    public static List<CardDef> randomPool() {
        List<CardDef> out = new ArrayList<>();
        for (CardDef def : ALL) {
            if (RANDOM_POOL.contains(def.id())) {
                out.add(def);
            }
        }
        return out;
    }

    /** 已登记张数（启动自检 / 调试用）。 */
    public static int count() {
        return ALL.size();
    }
}
