package com.besson.dice_game.compat;

import java.util.ArrayList;
import java.util.List;

/**
 * 联动接入点的登记表（Modular Golems {@code CompatManager} 的简化版）。
 *
 * <p><b>调用时机（关键）</b>：{@link #register()} 必须在 <b>mod 构造器内</b>调用，
 * 且早于 {@code RegisterEvent} 派发——否则条件物品来不及登记。
 * 不能放在 {@code FMLCommonSetupEvent}（那时注册已冻结）。</p>
 */
public final class CompatManager {

    private static final List<ModDispatch> LIST = new ArrayList<>();
    private static boolean registered;

    private CompatManager() {
    }

    /** 构造期调用：按 {@code LoadingModList} 判定，逐个实例化已加载模组的 dispatch。 */
    public static void register() {
        if (registered) {
            return;
        }
        registered = true;
        // 联动目标的实例化：用反射按类名加载，而不是直接 new CreateDispatch()。
        //
        // 为什么必须用反射：本类（CompatManager）是「未装 Create 时也会加载」的类。
        // 如果这里写 `new CreateDispatch()`，本类的常量池就会带上 CreateDispatch 的
        // 符号引用。CreateDispatch 的类初始化会解析 com.simibubi.* —— 虽然
        // `if (ModIds.loaded(...))` 让运行期不会真的执行到，但字节码校验/链接阶段
        // 仍可能提前解析，构成 NoClassDefFoundError 的隐患。
        // 用 Class.forName 把符号引用彻底推迟到「确认已加载」之后，是干净的隔离。
        addIfLoaded(ModIds.CREATE,
                "com.besson.dice_game.compat.create.CreateDispatch");
        for (ModDispatch d : LIST) {
            d.registerContent();
        }
    }

    /**
     * 若目标模组已加载，则反射实例化对应的 dispatch 并登记。
     *
     * @param modId   目标模组 id
     * @param clsName dispatch 类的全限定名
     */
    private static void addIfLoaded(String modId, String clsName) {
        if (!ModIds.loaded(modId)) {
            return;
        }
        try {
            Class<?> cls = Class.forName(clsName);
            Object instance = cls.getDeclaredConstructor().newInstance();
            if (instance instanceof ModDispatch d) {
                LIST.add(d);
            }
        } catch (ReflectiveOperationException | LinkageError e) {
            // LinkageError 兜住「模组声称加载但类不完整」的极端情况：
            // 联动失败不应该让整个模组起不来，记日志后跳过。
            com.besson.dice_game.DiceGameMod.LOGGER.warn(
                    "[联动] 无法初始化 {}（{}），本次跳过该联动", clsName, e.toString());
        }
    }

    /** FMLCommonSetupEvent 调用。 */
    public static void commonSetup() {
        for (ModDispatch d : LIST) {
            d.commonSetup();
        }
    }

    /** 已启用的联动目标 modId（调试/日志用）。 */
    public static List<String> enabled() {
        List<String> out = new ArrayList<>(LIST.size());
        for (ModDispatch d : LIST) {
            out.add(d.modId());
        }
        return out;
    }

    /**
     * 把联动方块的<b>物品形态</b>塞进「骰子与其它」创造页签。
     *
     * <p><b>为什么放在这里而不是主类</b>：主类不能引用 Create 类型（未装 Create 时
     * 会 {@code NoClassDefFoundError}）。联动方块的 {@code DeferredItem} 字段类型
     * 本身也带 Create 泛型，所以主类只能通过这个「无类型」的入口间接取值。</p>
     *
     * <p><b>为什么这里也不出现 CreateDispatch</b>：{@code CompatManager} 位于
     * {@code compat/}（不含 Create 引用的安全区）。若在这里写
     * {@code instanceof CreateDispatch}，本类的常量池就会带上 CreateDispatch 的符号，
     * 未装 Create 时加载 CompatManager 就可能触发解析失败。所以只调
     * {@link ModDispatch} 上的多态方法 —— 具体实现在各 dispatch 子类里。</p>
     *
     * <p>未装对应模组时 {@code LIST} 为空，本方法什么也不做。</p>
     */
    public static void acceptExtraBlockItems(
            net.minecraft.world.item.CreativeModeTab.Output output) {
        for (ModDispatch d : LIST) {
            d.acceptCreativeItems(output);
        }
    }
}
