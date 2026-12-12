package com.besson.dice_game.compat.touhoulittlemaid;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;

/**
 * 车万女仆（Touhou Little Maid）软联动判定——<b>零硬依赖</b>。
 *
 * <p><b>类加载安全（关键）</b>：本类绝不 import 任何
 * {@code com.github.tartaricacid.touhoulittlemaid.*} 类型，只做两件事：</p>
 * <ol>
 *   <li>读<b>实体类型 registry id</b>（{@link BuiltInRegistries#ENTITY_TYPE}）——
 *       这是纯数据查询，双端都可用，未装该模组时表里根本不会有这个命名空间；</li>
 *   <li>沿<b>继承链比类名</b>（{@link Class#getName()} / {@link Class#getSimpleName()}）——
 *       只取字符串，不解析目标类，模组没装也不会触发 {@code NoClassDefFoundError}。</li>
 * </ol>
 *
 * <p>两条判据<b>同时</b>保留的理由：registry id 是「官方身份」（模组换了包名也认得出），
 * 类名是「兜底身份」（模组把实体类型 id 改成别的路径时仍然认得出）。任一命中即视为女仆。</p>
 *
 * <h2>本判定当前的服务对象</h2>
 * <ul>
 *   <li>{@code combat.ArenaTargets#isEngageBlocked} —— 正常交战（HUD 左/右键发起）一律拦截女仆；</li>
 *   <li>{@code CombatServerHandler} —— 服务端兜底拒绝 + 灰态同步；</li>
 *   <li>网络骇客（role_18）主动技能<b>不查本方法</b>：它走的是
 *       {@code ArenaBattles#start} 这条「技能强制入口」，属于设计上的豁免路径。</li>
 * </ul>
 *
 * <p>{@code entity/YouthMountEntity} 与 {@code entity/MaidPassengerDamageImmunity} 里的
 * 「后座女仆」判定与这里同源同口径（类名 {@code EntityMaid}），可以互相印证。</p>
 */
public final class TouhouLittleMaidCompat {

    /** 车万女仆的 modId（同时是实体类型的命名空间）。 */
    public static final String MOD_ID = "touhou_little_maid";

    /** 女仆实体的 registry id 全名：{@code touhou_little_maid:maid}。 */
    public static final String MAID_ENTITY_ID = MOD_ID + ":maid";

    /** 女仆实体的类全名（反射/字符串比对，不 import）。 */
    private static final String MAID_CLASS_FQN =
            "com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid";

    /** 类名兜底：包名变了也能靠简单类名认出来。 */
    private static final String MAID_CLASS_SIMPLE_NAME = "EntityMaid";

    /**
     * 「这是不是女仆类」的结果缓存（键：运行时类）。
     *
     * <p>HUD 是<b>每帧</b>判定的（{@code CombatHud#onRender}），走一次继承链要循环好几个
     * {@code getName()}；同一实体类型的类固定不变，缓存后稳态只剩一次 {@code get}。</p>
     */
    private static final Map<Class<?>, Boolean> CLASS_CACHE = new ConcurrentHashMap<>();

    private TouhouLittleMaidCompat() {
    }

    /**
     * 该实体是不是车万女仆。
     *
     * <p>未装车万女仆时恒返回 {@code false}（registry 里没有这个命名空间，类名也对不上），
     * 本模组的行为与联动前完全一致。</p>
     */
    public static boolean isMaid(Entity entity) {
        if (entity == null) {
            return false;
        }
        return isMaidType(entity.getType()) || hasMaidClass(entity.getClass());
    }

    /** 实体类型层判定：{@code touhou_little_maid:maid} 精确命中，或命名空间 + 路径含 maid。 */
    public static boolean isMaidType(EntityType<?> type) {
        if (type == null) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(type);
        if (id == null) {
            return false;
        }
        if (MAID_ENTITY_ID.equals(id.toString())) {
            return true;
        }
        return MOD_ID.equals(id.getNamespace()) && id.getPath().contains("maid");
    }

    /** 类层兜底判定：沿继承链比「类全名 / 简单类名」，结果按类缓存。 */
    private static boolean hasMaidClass(Class<?> runtimeClass) {
        if (runtimeClass == null) {
            return false;
        }
        Boolean cached = CLASS_CACHE.get(runtimeClass);
        if (cached != null) {
            return cached;
        }
        boolean found = false;
        for (Class<?> c = runtimeClass; c != null; c = c.getSuperclass()) {
            if (MAID_CLASS_FQN.equals(c.getName())
                    || MAID_CLASS_SIMPLE_NAME.equals(c.getSimpleName())) {
                found = true;
                break;
            }
        }
        CLASS_CACHE.put(runtimeClass, found);
        return found;
    }
}
