package com.besson.dice_game.compat.create;

/**
 * 「女仆装应力加成」的 BE 侧接口：让<b>方块</b>的 Mixin 能写<b>方块实体</b>的加成，
 * 而不必在编译期依赖 Mixin 生成的成员。
 *
 * <h2>为什么需要这个接口</h2>
 * <p>路径 A 分两个 Mixin：</p>
 * <ul>
 *   <li>{@code HandCrankUseMixin} 挂在 {@code HandCrankBlock} 上 —— 只有那里能拿到
 *       {@code Player}（要查方块值上限、要扣方块值、要判延长手柄）；</li>
 *   <li>{@code HandCrankStressMixin} 挂在 {@code HandCrankBlockEntity} 上 ——
 *       只有那里能新增 {@code calculateAddedStressCapacity()} 覆写。</li>
 * </ul>
 * <p>两者之间要传一个 {@code float}。**不能**直接 {@code (HandCrankStressMixin) be}：
 * Mixin 类在运行时<b>不是</b>目标的父类型（它只是被「合并」进目标），
 * 那个 cast 会 {@code ClassCastException}。</p>
 *
 * <p>正确做法是让 {@code HandCrankStressMixin} 给目标<b>新增一个接口实现</b>
 * （Mixin 支持在目标上 {@code implements} 新接口），方块侧按接口 cast。
 * 这就是本接口存在的唯一理由，与 muhc（MaidUseHandCrank）的
 * {@code IMaidHandCrank} 是同一个套路。</p>
 *
 * <p><b>方法名带 {@code dice_game$} 前缀</b>：避免与 Create 或别的 Mixin 撞名。</p>
 *
 * <p><b>本接口不引用任何 {@code com.simibubi.*} 类型</b>，所以即使被误加载也不会
 * {@code NoClassDefFoundError}。但它仍然只由「装了 Create 才加载」的 mixin 配置引用。</p>
 */
public interface CrankStressBonus {

    /**
     * 写入应力容量增量。
     *
     * @param capacity capacity 增量（不是 SU；{@code <= 0} 表示清除加成）
     */
    void dice_game$setMaidBonusCapacity(float capacity);

    /** 读取当前应力容量增量（capacity，不是 SU）。 */
    float dice_game$getMaidBonusCapacity();
}
