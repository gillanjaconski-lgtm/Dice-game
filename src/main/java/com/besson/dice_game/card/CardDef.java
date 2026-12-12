package com.besson.dice_game.card;

import com.besson.dice_game.api.card.CardKind;
import com.besson.dice_game.chip.ChipText;

/**
 * 卡牌定义（不可变数据）。
 *
 * <p>名称不写死在 Java 里：{@code cnKey} 是 lang key（{@code card.dice_game.<id>.name}），
 * {@link #cn()} 现取现译，改文案只改 lang 文件。</p>
 *
 * <p><b>P1 起 {@code type} 的类型是 {@link CardKind}</b>（api 包，不再是内部 enum）：
 * 附属模组可以定义「陷阱牌」这类新类型。内置四个（{@code ATTACK} / {@code DEFENSE}
 * / {@code EFFECT} / {@code UNKNOWN}）的 {@code name()} 与旧 enum 完全一致，
 * 所以现有数据与文案零迁移。</p>
 *
 * <h2>P1-A：{@code id} 是<b>完整命名空间字符串</b></h2>
 * <p>以前 {@code id} 是裸 {@code path}（{@code "attack_mid"}），丢了命名空间信息，
 * 于是 {@code mymod:attack_mid} 和 {@code dice_game:attack_mid} 会被判成同一张牌
 * （内部查表都只取 {@code path}）。现在 {@code id} 存 {@code "namespace:path"}
 * （内置 36 张 = {@code "dice_game:attack_mid"}），<b>内部所有查表键都是这个完整串</b>，
 * 不同命名空间的同名 path 可以共存。</p>
 *
 * <p><b>为什么仍是 {@code String} 而不是 {@code ResourceLocation}</b>：
 * <ul>
 *   <li>{@code id} 要进 NBT（卡包 {@code dice_game_pack}、筹码 {@code dice_game_chip_last_card}）
 *       与网络包（{@code ArenaPlayCardPayload#cardId}、{@code CardFxPayload#cardId}、
 *       {@code ShopOpenPayload#data}），{@code ResourceLocation} 是对象、每次都要序列化；</li>
 *   <li>{@code String} 直接可序列化，协议字段类型<b>一个都没变</b>，只改了值的格式；</li>
 *   <li>解析需求由 {@link #namespace()} / {@link #path()} 两个便捷方法覆盖，
 *       调用点读语义、不自己切字符串。</li>
 * </ul>
 * </p>
 *
 * <p><b>构造期的兜底</b>：compact constructor 会把裸 id 自动补成
 * {@code dice_game:<path>}（见 {@link #qualify(String)}），所以「忘了写命名空间」
 * 不会静默产生一张查不到的牌 —— 但它也不会变成附属的命名空间，附属<b>必须显式</b>写
 * {@code mymod:fireball}。</p>
 *
 * @param id          卡牌 id，<b>完整命名空间字符串</b>（{@code "dice_game:attack_mid"}）
 * @param cnKey       名称的 lang key
 * @param type        类型（{@link CardKind}，可扩展）
 * @param cost        消耗点数（效果牌为 0）
 * @param min         加成下限
 * @param max         加成上限
 * @param descKey     效果描述的 lang key（{@code card.<ns>.<path>.desc}）；
 *                    空串表示无描述（战斗牌走数值展示，不需要描述）
 * @param literalText {@code true} = {@code cnKey} / {@code descKey} 是<b>字面文本</b>
 *                    而非 lang key，{@link #cn()} / {@link #desc()} 直接返回原文。
 *                    附属模组用 {@code CardSpec.name("火球术")} 时置 true，可以不写 lang 文件
 */
public record CardDef(String id, String cnKey, CardKind type, int cost, int min, int max, String descKey,
        boolean literalText) {

    /**
     * 主模组命名空间。与 {@code DiceGameMod.MOD_ID} 是<b>同一个编译期常量</b>
     * （{@code static final String} 字面量会被 javac 内联，不存在类初始化顺序问题）。
     */
    public static final String MOD_NAMESPACE = com.besson.dice_game.DiceGameMod.MOD_ID;

    /**
     * 规范化 id：没有 {@code ':'} 的裸 id 补上主模组命名空间。
     *
     * <p>为什么不抛异常而是补全：{@code CardDefs} 里 36 处构造、附属的
     * {@code CardSpec} 都可能传裸 id，补全比崩溃更稳；而「附属误用了主模组命名空间」
     * 这件事由 {@code CardBootstrap} 的日志暴露，不靠这里拦。</p>
     */
    public static String qualify(String id) {
        if (id == null || id.isEmpty()) {
            return MOD_NAMESPACE + ":";
        }
        return id.indexOf(':') < 0 ? MOD_NAMESPACE + ":" + id : id;
    }

    /** 把 {@code id} 的命名空间换成 {@code namespace}（{@code path} 不变）。 */
    public static String withNamespace(String id, String namespace) {
        return namespace + ":" + pathOf(id);
    }

    /** 取 {@code id} 的 path 部分（不含命名空间）；没有 {@code ':'} 时原样返回。 */
    public static String pathOf(String id) {
        if (id == null) {
            return "";
        }
        int i = id.indexOf(':');
        return i < 0 ? id : id.substring(i + 1);
    }

    /** 取 {@code id} 的命名空间部分；没有 {@code ':'} 时返回主模组命名空间。 */
    public static String namespaceOf(String id) {
        if (id == null) {
            return MOD_NAMESPACE;
        }
        int i = id.indexOf(':');
        return i < 0 ? MOD_NAMESPACE : id.substring(0, i);
    }

    /** 把裸 id 规范成完整 id 后作为 {@code id} 存储。 */
    public CardDef {
        id = qualify(id);
    }

    /**
     * 兼容旧构造（7 参，lang key 模式）：内部 36 张卡全走这条。
     *
     * <p>B3 加 descKey 时 {@link CardDefs#ALL} 里已有 36 处 {@code new CardDef(...)}，
     * 保留这条构造可以一行都不改。</p>
     */
    public CardDef(String id, String cnKey, CardKind type, int cost, int min, int max, String descKey) {
        this(id, cnKey, type, cost, min, max, descKey, false);
    }

    /**
     * 兼容旧构造（6 参）：{@code descKey} 自动按 id 推导。
     *
     * <p>P1-A：推导必须用 <b>{@code path()}</b>，不能用完整 id ——
     * 否则会得到 {@code card.dice_game.dice_game:attack_mid.desc} 这种带冒号的 key。</p>
     */
    public CardDef(String id, String cnKey, CardKind type, int cost, int min, int max) {
        this(id, cnKey, type, cost, min, max, defaultDescKey(id), false);
    }

    /** 6 参构造的 descKey 推导：{@code card.<namespace>.<path>.desc}。 */
    private static String defaultDescKey(String id) {
        return "card." + namespaceOf(id) + "." + pathOf(id) + ".desc";
    }

    // ------------------------------------------------------------------ 命名空间

    /** 命名空间部分（{@code "dice_game"}）。 */
    public String namespace() {
        return namespaceOf(id);
    }

    /** path 部分（不含命名空间，{@code "attack_mid"}）。 */
    public String path() {
        return pathOf(id);
    }

    /**
     * 是否是<b>主模组命名空间下</b>、path 为 {@code p} 的那张内置卡。
     *
     * <p>用来替换旧代码里的 {@code "blast".equals(def.id())}：
     * 那种写法在 id 改成完整串后永远为 false，且无法区分
     * {@code mymod:blast}（附属的同名卡，不该吃内置特判）。</p>
     */
    public boolean isBuiltin(String p) {
        return p != null && p.equals(path()) && MOD_NAMESPACE.equals(namespace());
    }

    /**
     * 是否是<b>本模组物品</b>（物品永远注册在 {@code dice_game:} 下，见
     * {@link #itemPath()}）。
     *
     * <p>附属卡的<b>数据</b> id 是 {@code mymod:fireball}，但<b>物品</b> id 是
     * {@code dice_game:mymod_fireball} —— 这个不一致是本批次的既定取舍。</p>
     */
    public boolean isOwnItemNamespace() {
        return MOD_NAMESPACE.equals(namespace());
    }

    /**
     * 卡牌<b>物品注册 id 的 path</b>（不含命名空间）。
     *
     * <p>内置卡 → {@link #path()}（{@code "attack_mid"}，与历史物品 id 完全一致）；
     * 附属卡 → {@code "<namespace>_<path>"}（{@code "mymod_fireball"}，
     * 把命名空间编码进 path 以避开与内置 path 撞车）。</p>
     *
     * <p>为什么要编码：{@code DeferredRegister} 绑定主模组命名空间，且
     * {@code ResourceLocation} 的 path 不允许 {@code ':'}，所以附属卡的物品
     * <b>不可能</b>注册到 {@code mymod:} 下。详细取舍见
     * {@code DiceGameMod#itemPathOf(CardDef)}。</p>
     */
    public String itemPath() {
        return isOwnItemNamespace() ? path() : namespace() + "_" + path();
    }

    /**
     * 卡面贴图的路径（相对 {@code assets/dice_game/}）。
     *
     * <p>内置卡：{@code "textures/item/card/attack_mid.png"}（36 张素材原样可用）。</p>
     * <p>附属卡：{@code "textures/item/card/mymod_fireball.png"} —— 与物品 id 同源，
     * 附属把图放进主模组的贴图目录即可，不必自己开 assets 命名空间。</p>
     *
     * <p>P1-A 之前这里是直接拼 {@code def.id()}，id 变成完整串后会得到
     * {@code textures/item/card/dice_game:attack_mid.png}（含冒号、必然 404）。</p>
     */
    public String texturePath() {
        return "textures/item/card/" + itemPath() + ".png";
    }

    // ------------------------------------------------------------------ 文案

    /** 已翻译的卡牌名（客户端语言）。 */
    public String cn() {
        if (literalText) {
            return cnKey == null ? "" : cnKey;
        }
        return ChipText.resolve(cnKey);
    }

    /**
     * 已翻译的效果描述（客户端语言）；空 key 返回空串。
     *
     * <p>缺 key 时 {@link ChipText#resolve(String)} 会原样返回 key，
     * 这里把它当成「没有描述」吃掉——否则界面上会直接露出
     * {@code card.dice_game.xxx.desc} 这种原始 key（Bug 3 的观感就是这么来的）。</p>
     */
    public String desc() {
        if (descKey == null || descKey.isEmpty()) {
            return "";
        }
        if (literalText) {
            return descKey;
        }
        String text = ChipText.resolve(descKey);
        return text.equals(descKey) ? "" : text;
    }

    // ------------------------------------------------------------------ 类型判定
    //
    // P1：CardDef.Type 是 enum 时可以写 switch(def.type()) { case ATTACK -> ... }。
    // 改成可扩展的 CardKind 之后 switch 不再成立（Java 的 switch 要求 enum 或常量），
    // 所以把「是不是某类」收敛成这几个判定方法，调用点只读语义、不重复写比较。
    // 附属模组自定义的类型一律走「都不是」，落到调用点自己的兜底分支。

    /** 是否攻击牌。 */
    public boolean isAttack() {
        return type == CardKind.ATTACK;
    }

    /** 是否防守牌。 */
    public boolean isDefense() {
        return type == CardKind.DEFENSE;
    }

    /** 是否效果牌。 */
    public boolean isEffect() {
        return type == CardKind.EFFECT;
    }

    /** 是否战斗牌（攻击 或 防守）——星斗场里能打出去的那一类。 */
    public boolean isBattle() {
        return isAttack() || isDefense();
    }
}
