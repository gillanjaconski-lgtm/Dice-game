package com.besson.dice_game.card;

import java.util.Map;

/**
 * 效果牌的四分类（用户 2026-11-15 定稿）。
 *
 * <p>为什么不加进 {@link CardDef}：CardDef 有 36 处构造调用，
 * 加第 8 个字段要全改；而且这层分类目前只服务 tag 派生，Java 侧无逻辑依赖。</p>
 *
 * <p>分类定义：</p>
 * <ul>
 *   <li><b>伤害</b>：能对<b>非玩家生物</b>造成伤害的牌</li>
 *   <li><b>美食</b>：<b>卡牌名字与食物相关</b>的牌</li>
 *   <li><b>增益</b>：能<b>施加新的效果 buff</b> 的牌，不论好坏</li>
 *   <li><b>功能</b>：前三类都不适合时放这里（兜底）</li>
 * </ul>
 *
 * <p><b>为什么用 {@link Map#ofEntries} 而不是 {@link Map#of}：</b>
 * {@code Map.of} 最多 10 对键值，26 对会直接编译失败。</p>
 */
public enum CardCategory {
    DAMAGE("damage"),
    FOOD("food"),
    BUFF("buff"),
    UTILITY("utility"),
    VEHICLE("vehicle");

    private final String tagPath;

    CardCategory(String tagPath) {
        this.tagPath = tagPath;
    }

    /** tag 路径后缀，如 {@code "damage"} → {@code cards/damage} */
    public String tagPath() {
        return tagPath;
    }

    /**
     * 效果牌 id → 分类。内置 26 张在静态块里登记。
     *
     * <p><b>P1</b>：从 {@code Map.ofEntries}（不可变）改为 {@link HashMap} +
     * {@link #register(String, CardCategory)}，附属模组的效果牌也能有分类。</p>
     *
     * <p><b>P1-A</b>：键是<b>完整 id</b>（{@code "dice_game:damage"}）。
     * {@link #of(String)} 的入参若是不带命名空间的裸 path，会先补成
     * {@code dice_game:<path>}，所以旧的 {@code of("damage")} 调用仍然有效。</p>
     */
    private static final Map<String, CardCategory> BY_ID = new java.util.HashMap<>(64);

    static {
        BY_ID.put(CardDefs.NS + "damage", DAMAGE);
        BY_ID.put(CardDefs.NS + "destroy", DAMAGE);
        BY_ID.put(CardDefs.NS + "laser", DAMAGE);
        BY_ID.put(CardDefs.NS + "railgun", DAMAGE);
        BY_ID.put(CardDefs.NS + "demolition", DAMAGE);
        BY_ID.put(CardDefs.NS + "tome", DAMAGE);

        BY_ID.put(CardDefs.NS + "feast", FOOD);
        BY_ID.put(CardDefs.NS + "burger", FOOD);
        BY_ID.put(CardDefs.NS + "donut", FOOD);
        BY_ID.put(CardDefs.NS + "soda", FOOD);
        BY_ID.put(CardDefs.NS + "icecream", FOOD);
        BY_ID.put(CardDefs.NS + "energy_combo", FOOD);
        // role_30 锦鲤「酒」：恢复饱食度（同 soda/icecream，归美食类）
        BY_ID.put(CardDefs.NS + "wine", FOOD);
        BY_ID.put(CardDefs.NS + "suspicious_stew", FOOD);

        BY_ID.put(CardDefs.NS + "immovable", BUFF);
        BY_ID.put(CardDefs.NS + "rage", BUFF);
        BY_ID.put(CardDefs.NS + "kings_power", BUFF);
        BY_ID.put(CardDefs.NS + "poison_heal", BUFF);
        BY_ID.put(CardDefs.NS + "free_choice", BUFF);
        BY_ID.put(CardDefs.NS + "framed", BUFF);
        BY_ID.put(CardDefs.NS + "splash_strength", BUFF);

        BY_ID.put(CardDefs.NS + "heal", UTILITY);
        BY_ID.put(CardDefs.NS + "roadblock", UTILITY);
        BY_ID.put(CardDefs.NS + "deterrence", UTILITY);
        BY_ID.put(CardDefs.NS + "dice_point", UTILITY);
        BY_ID.put(CardDefs.NS + "wish", UTILITY);
        BY_ID.put(CardDefs.NS + "extra_dice", UTILITY);
        BY_ID.put(CardDefs.NS + "share_card", UTILITY);
        BY_ID.put(CardDefs.NS + "warp", UTILITY);
        BY_ID.put(CardDefs.NS + "targeted_assault", UTILITY);

        // 呼啸摩托：坐骑类效果牌（vehicle 分类，用户 2026-11-18 定稿）
        BY_ID.put(CardDefs.NS + "howling_moto", VEHICLE);
    }

    /**
     * 按完整 id 查分类；裸 path 会先补成 {@code dice_game:<path>}。
     *
     * <p>P1-A：内置卡查表不受影响（旧调用传的都是裸 path）；附属卡查自己的
     * {@code mymod:fireball} 也能命中（由 {@code CardBootstrap} 在登记时写入）。</p>
     */
    public static CardCategory of(String cardId) {
        return cardId == null || cardId.isEmpty() ? null : BY_ID.get(CardDef.qualify(cardId));
    }

    /**
     * 给一张效果牌登记分类（附属模组用）。
     *
     * <p>在 {@code CardSpec.category("damage")} 里填的路径会经 {@code CardBootstrap}
     * 转成本方法调用。填了未知路径时调用方应回退到 {@code utility}。</p>
     *
     * <p>P1-A：入参应当是<b>完整 id</b>（{@code CardBootstrap} 传的就是 {@code spec.key()}）；
     * 裸 path 会被补成 {@code dice_game:<path>}。</p>
     *
     * @return {@code true} = 新登记的；{@code false} = 该 id 已有分类（不覆盖）
     */
    public static boolean register(String cardId, CardCategory category) {
        return cardId != null && !cardId.isEmpty() && category != null
                && BY_ID.putIfAbsent(CardDef.qualify(cardId), category) == null;
    }

    /** 按 tag 路径查枚举（{@code "damage"} → {@link #DAMAGE}）；未知路径返回 {@code null}。 */
    public static CardCategory byTagPath(String tagPath) {
        if (tagPath == null) {
            return null;
        }
        for (CardCategory c : values()) {
            if (c.tagPath.equals(tagPath)) {
                return c;
            }
        }
        return null;
    }
}
