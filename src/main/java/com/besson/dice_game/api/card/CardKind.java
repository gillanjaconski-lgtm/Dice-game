package com.besson.dice_game.api.card;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 卡牌类型（取代内部包 {@code CardDef.Type} enum）。
 *
 * <p><b>为什么从 enum 改成类</b>：enum 无法在运行时新增值。附属模组想加
 * 「陷阱牌」「装备牌」这类新类型，用 enum 就永远做不到——只能回来改主模组。</p>
 *
 * <p><b>内置类型</b>：{@link #ATTACK} / {@link #DEFENSE} / {@link #EFFECT} / {@link #UNKNOWN}，
 * 与旧 enum 一一对应，{@link #name()} 保持不变（{@code "ATTACK"} 等）以兼容现有数据。</p>
 *
 * <h2>自定义类型</h2>
 * <pre>
 * public static final CardKind TRAP = CardKind.of("TRAP");
 * </pre>
 * <p>{@link #of(String)} 内部做<b>驻留</b>（intern）：同名返回同一个实例，
 * 所以主模组内部一律可以用 {@code ==} 比较，不必担心附属传进来的实例不同。</p>
 *
 * <p><b>铁律 3</b>：本类只依赖 JDK，不 import 任何内部包。</p>
 */
public final class CardKind {

    /** 名字 → 实例的驻留表。必须在下面的常量之前声明（静态初始化顺序）。 */
    private static final ConcurrentMap<String, CardKind> INTERN = new ConcurrentHashMap<>();

    /** 攻击牌：星斗场里作为攻击方打出，按 {@code cost} 消耗攻击点数。 */
    public static final CardKind ATTACK = of("ATTACK");

    /** 防守牌：星斗场里作为防守方打出，按 {@code cost} 消耗防守点数。 */
    public static final CardKind DEFENSE = of("DEFENSE");

    /** 效果牌：右键即用，走 {@code CardEffect} 结算，共用冷却。 */
    public static final CardKind EFFECT = of("EFFECT");

    /** 未分类：兜底值。旧 enum 里也有，语义不变。 */
    public static final CardKind UNKNOWN = of("UNKNOWN");

    private final String name;

    private CardKind(String name) {
        this.name = name;
    }

    /**
     * 取得（必要时创建）一个类型实例。同名返回同一实例。
     *
     * @param name 类型名，建议全大写、只含 {@code A-Z0-9_}（会进日志与 NBT，不要塞空格）
     * @throws IllegalArgumentException 名字为空或不合法
     */
    public static CardKind of(String name) {
        Objects.requireNonNull(name, "name");
        if (name.isEmpty() || name.length() > 64) {
            throw new IllegalArgumentException("卡牌类型名长度必须 1~64：" + name);
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
            if (!ok) {
                throw new IllegalArgumentException(
                        "卡牌类型名只能含大写字母/数字/_：" + name + "（非法字符 '" + c + "'）");
            }
        }
        return INTERN.computeIfAbsent(name, CardKind::new);
    }

    /**
     * 按名字查找<b>内置</b>类型；找不到返回 {@code null}（= 附属模组自定义类型）。
     *
     * <p>用 switch 而不是查 {@link #INTERN}：这个方法要回答的是「这是不是四个内置之一」，
     * 而 {@link #INTERN} 里也有自定义类型。要按名字取任意类型请用 {@link #of(String)}。</p>
     */
    public static CardKind byName(String name) {
        if (name == null) {
            return null;
        }
        return switch (name) {
            case "ATTACK" -> ATTACK;
            case "DEFENSE" -> DEFENSE;
            case "EFFECT" -> EFFECT;
            case "UNKNOWN" -> UNKNOWN;
            default -> null;
        };
    }

    /** 类型名（与旧 enum 的 {@code name()} 取值一致）。 */
    public String name() {
        return name;
    }

    /** 是否为四个内置类型之一。 */
    public boolean isBuiltin() {
        return byName(name) != null;
    }

    @Override
    public boolean equals(Object o) {
        // 驻留保证单例，但保留值比较：万一有人反射绕过 of()，语义仍然正确
        return this == o || (o instanceof CardKind other && name.equals(other.name));
    }

    @Override
    public int hashCode() {
        return name.hashCode();
    }

    @Override
    public String toString() {
        return name;
    }
}
