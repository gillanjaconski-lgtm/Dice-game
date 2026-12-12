package com.besson.dice_game.compat;

import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.LoadingModList;

/**
 * 联动目标的 modId 与加载门控。
 *
 * <p><b>本类绝不引用任何可选模组的类型</b>——只出现 String 常量与
 * {@link ModList}/{@link LoadingModList} 调用。这样即使那些模组没装，
 * 加载本类也不会触发 {@code NoClassDefFoundError}。</p>
 *
 * <p><b>两个 API 的区别</b>：</p>
 * <ul>
 *   <li>{@link ModList#get()} 在 mod 构造期<b>不可用</b>（此时尚未构造完成）；</li>
 *   <li>{@link LoadingModList#get()} 在构造期可用，用 {@code getModFileById(id) != null} 判断。</li>
 * </ul>
 * <p>因此提供 {@link #loaded}（构造期安全）与 {@link #isLoaded}（构造后可用）两个入口。</p>
 */
public final class ModIds {

    /** 唯一被实际引用的 modId（{@code CompatManager} / {@code CreateCrankClient} / {@code CreateDispatch}）。 */
    public static final String CREATE = "create";

    /**
     * 以下为<b>预留常量，当前无引用</b>（2026-11-16 全项目检索确认 refs = 0）。
     *
     * <p>保留而不删除，是因为这些是将来可能接入的联动目标；但<b>看到这些常量不代表
     * 本项目碰过对应模组</b>——尤其 {@link #ARTIFACTS}：本项目只借鉴了 Artifacts
     * 「氦气火烈鸟」的 HUD 布局与「创造模式不消耗」语义，未使用其任何类型、代码或贴图
     * （见 {@code THIRD_PARTY_LICENSES.md}）。真正接上联动前，这些常量不会出现在任何
     * 分支条件里。</p>
     */
    public static final String CEI = "create_enchantment_industry";
    public static final String GOLEMS = "modulargolems";
    public static final String TWILIGHT = "twilightforest";
    public static final String IRONS = "irons_spellbooks";
    public static final String CURIOS = "curios";
    public static final String ARTIFACTS = "artifacts";

    private ModIds() {
    }

    /** 构造期安全判定（mod 构造器里用这个）。 */
    public static boolean loaded(String modId) {
        return LoadingModList.get().getModFileById(modId) != null;
    }

    /** 构造完成后的常规判定（事件回调里用这个）。 */
    public static boolean isLoaded(String modId) {
        return ModList.get().isLoaded(modId);
    }
}
