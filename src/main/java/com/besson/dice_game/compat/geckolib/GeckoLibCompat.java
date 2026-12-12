package com.besson.dice_game.compat.geckolib;

import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.LoadingModList;

/**
 * GeckoLib 4 可选软依赖检测门控（双端安全）。
 *
 * <p><b>类加载安全（关键）</b>：本类绝不 import 或引用任何
 * {@code software.bernie.geckolib.*} 类型，仅通过 {@link ModList} /
 * {@link LoadingModList} 查询 modId {@code "geckolib"} 是否已加载。</p>
 */
public final class GeckoLibCompat {

    /** GeckoLib 4 的 modId。 */
    public static final String MOD_ID = "geckolib";

    private static volatile Boolean cachedLoaded;

    private GeckoLibCompat() {
    }

    /**
     * 判断当前运行环境是否已加载 GeckoLib 4。
     *
     * <p>{@link ModList#get()} 就绪后缓存结果；构造期早期调用时安全回退到
     * {@link LoadingModList} 而不提前写死缓存。</p>
     */
    public static boolean isLoaded() {
        Boolean cached = cachedLoaded;
        if (cached != null) {
            return cached;
        }
        ModList modList = ModList.get();
        if (modList != null) {
            boolean loaded = modList.isLoaded(MOD_ID);
            cachedLoaded = loaded;
            return loaded;
        }
        LoadingModList loading = LoadingModList.get();
        return loading != null && loading.getModFileById(MOD_ID) != null;
    }
}
