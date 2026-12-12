package com.besson.dice_game.compat;

/**
 * 一个联动目标的接入点（Modular Golems {@code ModDispatch} 的简化版）。
 *
 * <p><b>类隔离约定</b>：子类可以在构造器/方法体里引用目标模组的类型，
 * 但<b>只能在门控通过后被触碰</b>——{@link CompatManager#register()} 里的
 * {@code if (ModIds.loaded(...))} 是唯一入口。</p>
 */
public abstract class ModDispatch {

    /** 目标模组的 modId。 */
    public abstract String modId();

    /** 条件内容注册（物品/方块/筹码等）。在 mod 构造期调用，必须在 RegisterEvent 派发前。 */
    public void registerContent() {
    }

    /** 通用初始化（事件监听注册等）。在 FMLCommonSetupEvent 调用。 */
    public void commonSetup() {
    }

    /** 数据生成（recipe/lang/model）。可选。 */
    public void gatherData(Object event) {
    }

    /**
     * 把本联动目标新增的方块/物品塞进创造模式页签。
     *
     * <p>由 {@link CompatManager#acceptExtraBlockItems} 逐个调用。放在这里而不是让
     * {@code CompatManager} 直接判断子类，是为了让 {@code CompatManager} 的常量池
     * <b>不出现任何 Create 类型</b> —— 它是未装 Create 时也会加载的类。</p>
     *
     * <p>默认空实现：没有新增物品的联动目标不需要覆写。</p>
     *
     * @param output 创造页签的输出口
     */
    public void acceptCreativeItems(net.minecraft.world.item.CreativeModeTab.Output output) {
    }
}
