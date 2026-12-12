package com.besson.dice_game.api.card;

import java.util.Objects;

import com.besson.dice_game.api.ContentKey;

import net.minecraft.resources.ResourceLocation;

/**
 * 一张卡牌的规格（不可变，用 {@link Builder} 造）。
 *
 * <p>这是附属模组描述「我要加一张什么牌」的唯一方式。主模组拿到它之后
 * 会翻译成内部的 {@code CardDef} 并注册成物品，之后商店、抽奖、卡包、
 * 星斗场、tooltip 全都自动认得这张牌。</p>
 *
 * <h2>示例</h2>
 * <pre>
 * DiceGameAPI.cards().register(
 *     CardSpec.builder(ResourceLocation.fromNamespaceAndPath("mymod", "fireball"))
 *         .nameKey("mymod.card.fireball.name")
 *         .descKey("mymod.card.fireball.desc")
 *         .kind(CardKind.EFFECT)
 *         .effect((player, stack, ctx) -&gt; { ... })
 *         .build());
 * </pre>
 *
 * <p><b>铁律 1/2/3</b>：本类不含实现逻辑（只有数据 + 校验），不 import 任何内部包。</p>
 */
public final class CardSpec {

    private final ContentKey key;
    private final String nameKey;
    private final String descKey;
    private final boolean literalText;
    private final CardKind kind;
    private final int cost;
    private final int min;
    private final int max;
    private final CardEffect effect;
    private final String categoryTagPath;
    private final boolean randomPool;

    private CardSpec(Builder b) {
        this.key = b.key;
        this.nameKey = b.nameKey;
        this.descKey = b.descKey;
        this.literalText = b.literalText;
        this.kind = b.kind;
        this.cost = b.cost;
        this.min = b.min;
        this.max = b.max;
        this.effect = b.effect;
        this.categoryTagPath = b.categoryTagPath;
        this.randomPool = b.randomPool;
    }

    public static Builder builder(ResourceLocation id) {
        return new Builder(new ContentKey(id));
    }

    public static Builder builder(ContentKey key) {
        return new Builder(key);
    }

    // ------------------------------------------------------------------ 读取

    public ContentKey key() {
        return key;
    }

    /**
     * 内部卡牌 id（= {@link #key()} 的 path，<b>裸 path</b>，不含命名空间）。
     *
     * <p><b>P1-A</b>：主模组内部查表已改用 {@link #fullId()}（{@code namespace:path}），
     * 本方法保留是给「只需要 path 拼资源路径 / 文案」的场景用。
     * <b>不要</b>再拿它当查表键 —— {@code mymod:attack_mid} 与
     * {@code dice_game:attack_mid} 的 {@code id()} 都是 {@code "attack_mid"}。</p>
     */
    public String id() {
        return key.path();
    }

    /**
     * 完整卡牌 id（{@code "namespace:path"}）—— 主模组内部查表的键。
     *
     * <p>与 {@code CardDef#id()} 同一个口径。附属卡的命名空间在这里保留，
     * 所以 {@code mymod:fireball} 与 {@code dice_game:fireball} 可以共存。</p>
     */
    public String fullId() {
        return key.toString();
    }

    public String namespace() {
        return key.namespace();
    }

    public String nameKey() {
        return nameKey;
    }

    public String descKey() {
        return descKey;
    }

    /** {@code true} = 名字/描述是<b>字面文本</b>，不是 lang key（不做翻译查找）。 */
    public boolean literalText() {
        return literalText;
    }

    public CardKind kind() {
        return kind;
    }

    public int cost() {
        return cost;
    }

    public int min() {
        return min;
    }

    public int max() {
        return max;
    }

    /** 效果实现；战斗牌 / 防守牌为 {@code null}。 */
    public CardEffect effect() {
        return effect;
    }

    /**
     * 效果牌分类的 tag 路径（如 {@code "damage"}）；{@code null} = 不分类。
     *
     * <p>内置 26 张效果牌的取值见内部 {@code CardCategory}：{@code damage} / {@code food}
     * / {@code buff} / {@code utility}。附属模组可以直接复用这四个，
     * 也可以填自定义值（会自动多出一个 {@code cards/<值>} 物品标签）。</p>
     */
    public String categoryTagPath() {
        return categoryTagPath;
    }

    /** 是否进随机池（商店 / 抽奖 / 地块奖励）。默认 {@code false}，需显式开启。 */
    public boolean randomPool() {
        return randomPool;
    }

    // ------------------------------------------------------------------ Builder

    /** 卡牌规格构建器。 */
    public static final class Builder {

        private final ContentKey key;
        private String nameKey;
        private String descKey;
        private boolean literalText;
        private CardKind kind;
        private int cost;
        private int min;
        private int max;
        private CardEffect effect;
        private String categoryTagPath;
        private boolean randomPool;

        private Builder(ContentKey key) {
            this.key = Objects.requireNonNull(key, "key");
            // 默认 lang key：card.<namespace>.<path>.name / .desc
            this.nameKey = "card." + key.namespace() + "." + key.path() + ".name";
            this.descKey = "card." + key.namespace() + "." + key.path() + ".desc";
        }

        /** 名称的 lang key（推荐）。 */
        public Builder nameKey(String key) {
            this.nameKey = Objects.requireNonNull(key, "nameKey");
            this.literalText = false;
            return this;
        }

        /** 描述的 lang key（推荐）。 */
        public Builder descKey(String key) {
            this.descKey = Objects.requireNonNull(key, "descKey");
            this.literalText = false;
            return this;
        }

        /**
         * 名称用<b>字面文本</b>（不做翻译查找）。
         *
         * <p>方便附属模组不写 lang 文件也能用；代价是不支持多语言。</p>
         */
        public Builder name(String literal) {
            this.nameKey = Objects.requireNonNull(literal, "name");
            this.literalText = true;
            return this;
        }

        /** 描述用<b>字面文本</b>（不做翻译查找）。 */
        public Builder description(String literal) {
            this.descKey = literal == null ? "" : literal;
            this.literalText = true;
            return this;
        }

        /** 卡牌类型（必填）。 */
        public Builder kind(CardKind kind) {
            this.kind = Objects.requireNonNull(kind, "kind");
            return this;
        }

        /** 消耗点数（效果牌填 0）。 */
        public Builder cost(int cost) {
            if (cost < 0) {
                throw new IllegalArgumentException("消耗点数不能为负：" + cost);
            }
            this.cost = cost;
            return this;
        }

        /** 加成区间（战斗牌/防守牌用；效果牌不填）。 */
        public Builder range(int min, int max) {
            if (min > max) {
                throw new IllegalArgumentException("加成下限 " + min + " 大于上限 " + max);
            }
            this.min = min;
            this.max = max;
            return this;
        }

        /** 效果实现（效果牌必填，战斗/防守牌不要填）。 */
        public Builder effect(CardEffect effect) {
            this.effect = effect;
            return this;
        }

        /** 效果牌分类 tag 路径，如 {@code "damage"}；不填 = 不分类。 */
        public Builder category(String tagPath) {
            this.categoryTagPath = tagPath;
            return this;
        }

        /** 是否进随机池（商店 / 抽奖 / 地块奖励）。默认不进。 */
        public Builder addToRandomPool(boolean value) {
            this.randomPool = value;
            return this;
        }

        public CardSpec build() {
            if (kind == null) {
                throw new IllegalStateException(
                        "卡牌 " + key + " 未指定 kind（用 .kind(CardKind.EFFECT) 之类）");
            }
            if (kind == CardKind.EFFECT && effect == null) {
                throw new IllegalStateException(
                        "效果牌 " + key + " 必须提供 .effect(...)");
            }
            if (kind != CardKind.EFFECT && effect != null) {
                throw new IllegalStateException(
                        "非效果牌 " + key + " 不该有 effect（战斗/防守牌由星斗场按数值结算）");
            }
            return new CardSpec(this);
        }
    }
}
