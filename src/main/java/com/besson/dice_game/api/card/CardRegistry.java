package com.besson.dice_game.api.card;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.besson.dice_game.api.ContentKey;

import net.minecraft.resources.ResourceLocation;

/**
 * 卡牌注册表（附属模组往这里塞卡，主模组在 RegisterEvent 里消费）。
 *
 * <h2>时序契约（必须遵守，否则卡不会出现在游戏里）</h2>
 * <pre>
 * ① 附属 mod 构造器      →  DiceGameAPI.cards().register(spec)   （进 pending 队列）
 * ② 本模组 RegisterEvent →  遍历 pending，注册 Item
 * ③ 运行时               →  所有查询走 HashMap.get，无锁
 * </pre>
 *
 * <p><b>为什么必须这样</b>：NeoForge 的 mod 构造是<b>并行</b>的。用静态块做跨模组注册
 * 就是竞态——附属的静态块可能在本模组之后才跑完，那时物品注册表已经冻结了。
 * 用「构造期进队列、RegisterEvent 统一消费」把这个顺序钉死。</p>
 *
 * <p><b>铁律 1</b>：本类是注册表骨架（数据容器 + 时序状态机），不含任何卡牌效果实现。</p>
 * <p><b>铁律 2</b>：不 import 任何内部包。</p>
 */
public final class CardRegistry {

    /** 单例。用静态常量持有，避免双重检查锁的可见性问题。 */
    public static final CardRegistry INSTANCE = new CardRegistry();

    /** 注册顺序 = 插入顺序，保证创造模式页签与抽奖池的顺序稳定可复现。 */
    private final Map<ContentKey, CardSpec> PENDING = new LinkedHashMap<>();

    private CardRegistry() {
    }

    // ------------------------------------------------------------------ 注册

    /**
     * 注册一张卡牌（<b>只能在 mod 构造器里调</b>）。
     *
     * @throws IllegalArgumentException id 重复
     */
    public synchronized void register(CardSpec spec) {
        Objects.requireNonNull(spec, "spec");
        CardSpec prev = PENDING.putIfAbsent(spec.key(), spec);
        if (prev != null) {
            throw new IllegalArgumentException(
                    "卡牌 id 重复：" + spec.key() + "（已由 " + prev.nameKey() + " 占用）");
        }
    }

    /**
     * 批量注册。
     *
     * <p>中途某个失败时已经成功的<b>不会</b>回滚——与 NeoForge 注册表语义一致，
     * 报错信息里带 id，便于定位是哪一个。</p>
     */
    public synchronized void registerAll(Collection<CardSpec> specs) {
        Objects.requireNonNull(specs, "specs");
        for (CardSpec spec : specs) {
            register(spec);
        }
    }

    // ------------------------------------------------------------------ 查询

    /**
     * 已注册（含内置 + 附属）的全部卡牌，按注册顺序。
     *
     * <p>返回的是<b>快照</b>：任意时刻都能安全遍历，不会被并发注册撕裂。</p>
     */
    public synchronized List<CardSpec> all() {
        return List.copyOf(PENDING.values());
    }

    public synchronized CardSpec byKey(ContentKey key) {
        return key == null ? null : PENDING.get(key);
    }

    /** 按 {@code namespace:path} 查。 */
    public synchronized CardSpec byId(ResourceLocation id) {
        return id == null ? null : PENDING.get(new ContentKey(id));
    }

    /**
     * 按<b>裸 id</b>（path）查，跨命名空间唯一时返回它。
     *
     * <p><b>P1-A 起不再推荐使用</b>：内部查表已全部改用完整 {@code namespace:path}
     * （见 {@link #byId(ResourceLocation)} 与 {@link #byKey(ContentKey)}）。
     * 本方法保留给「只知道 path」的旧入口，且在<b>多个命名空间共用同一 path</b> 时
     * 返回 {@code null}（不猜）—— 猜错会让附属的同名卡被内置卡顶替。</p>
     */
    public synchronized CardSpec byPath(String path) {
        if (path == null) {
            return null;
        }
        CardSpec found = null;
        for (Map.Entry<ContentKey, CardSpec> e : PENDING.entrySet()) {
            if (!e.getKey().path().equals(path)) {
                continue;
            }
            if (found != null) {
                return null;      // 不唯一
            }
            found = e.getValue();
        }
        return found;
    }

    /** 进随机池的卡牌（按注册顺序）。 */
    public synchronized List<CardSpec> randomPool() {
        List<CardSpec> out = new ArrayList<>();
        for (CardSpec spec : PENDING.values()) {
            if (spec.randomPool()) {
                out.add(spec);
            }
        }
        return Collections.unmodifiableList(out);
    }

    /** 已注册张数（调试 / 启动自检用）。 */
    public synchronized int size() {
        return PENDING.size();
    }

    /**
     * 清空待注册队列。
     *
     * <p><b>仅供测试</b>（单元测试或热重载工具）。正常运行期不要调——
     * 已经注册进 NeoForge 的物品是撤不回来的。</p>
     */
    public synchronized void clearForTesting() {
        PENDING.clear();
    }
}
