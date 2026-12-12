package com.besson.dice_game.card;

import java.util.List;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.api.DiceGameAPI;
import com.besson.dice_game.api.card.CardEffect;
import com.besson.dice_game.api.card.CardEffectContext;
import com.besson.dice_game.api.card.CardRegistry;
import com.besson.dice_game.api.card.CardSpec;
import com.besson.dice_game.card.effect.CardEffects;

import net.minecraft.world.item.Item;
import net.neoforged.neoforge.registries.DeferredItem;

/**
 * {@code api.CardRegistry} 的<b>桥接层</b>：把附属模组登记的 {@link CardSpec}
 * 翻译成内部的 {@link CardDef} + 物品 + 效果实现。
 *
 * <h2>为什么需要这个类（而不是让 api 包自己干）</h2>
 * <p>铁律 2 规定 {@code api} 包不能 import 内部包。但「把 spec 变成物品」这件事
 * 必然要碰 {@code DiceGameMod.ITEMS} / {@code CardEffects} 这些内部类型。
 * 所以桥接放在<b>内部包</b>（本类），由主模组单向调用 api——依赖方向永远是
 * {@code 内部 → api}，api 不知道内部存在。</p>
 *
 * <h2>时序（两步，与 api 的 javadoc 对应）</h2>
 * <pre>
 * ① {@link #collect()}           RegisterEvent（物品注册表）：把 pending 队列翻译成 CardDef，追加进 CardDefs.ALL
 *                                （必须在 DiceGameMod.CARDS 的注册循环之前，否则卡不注册物品）
 * ② {@link #registerEffects()}   效果实现桥接到 CardEffects（同上，必须在首次用牌之前）
 * </pre>
 *
 * <h2>命名空间（P1-A：完整支持）</h2>
 * <p>本类<b>接受任意命名空间</b>的 {@link CardSpec}：附属模组用 {@code mymod:fireball} 登记后，
 * 内部 {@link CardDef#id()} 存的就是完整串 {@code "mymod:fireball"}，
 * 所有查表（商店 / 抽奖 / 存档 / 网络包）都以这个完整串为键。
 * 因此 <b>{@code mymod:attack_mid} 与 {@code dice_game:attack_mid} 可以共存</b>，
 * 不再被判成冲突。</p>
 *
 * <p>去重键是 {@link CardSpec#key()}（{@code namespace:path}），不是裸 path：
 * 只有<b>完整 id 完全相同</b>才算重复。这与农夫乐事「id 跟内容所有者走」的结论一致
 * （见 {@code 开发日志/农夫乐事源码调研.md} §6.4）。</p>
 *
 * <p><b>物品 id 与卡牌 id 的不一致</b>：物品永远注册在 {@code dice_game:} 下
 * （{@code DeferredRegister} 绑定主模组命名空间），附属卡的物品 id 是
 * {@code dice_game:<namespace>_<path>}（见 {@code DiceGameMod.itemPathOf}），
 * 而卡牌数据 id 是 {@code <namespace>:<path>}。这个取舍的理由见
 * {@code DiceGameMod#itemPathOf} 的 javadoc。</p>
 *
 * <p><b>注意</b>：本类自身<b>不持有状态</b>——所有状态都在 {@link CardRegistry} 和
 * {@link CardDefs} 里，所以重复调用是安全的（幂等）。唯一例外是记录「已接收 key」的
 * {@code ACCEPTED} 集合，它只增不减，语义上等价于幂等。</p>
 */
public final class CardBootstrap {

    /** 已桥接的效果 id，防止重复 register（CardEffects 是 HashMap.put，重复会覆盖）。 */
    private static boolean effectsBridged;

    /**
     * {@link #collect()} 真正接收的 {@link CardSpec} 的 {@code key}（{@code namespace:path}）。
     *
     * <p>为什么要记这个集合：{@link #registerEffects()} 必须<b>只</b>桥接被 collect 接收的规格。
     * 光靠 {@code CardDefs.byId(spec.key()) != null} 判断是不够的 —— 若同名规格在别处
     * 已被占用，{@code byId} 命中的是<b>别人那张</b>，判断会误通过，
     * 结果附属的效果实现覆盖掉已有卡的效果。用「key 是否被接收」才是准确判据。</p>
     */
    private static final java.util.Set<String> ACCEPTED = new java.util.LinkedHashSet<>();

    private CardBootstrap() {
    }

    /**
     * ① 把 api 的 pending 队列翻译成内部 {@link CardDef}，追加进 {@link CardDefs#ALL}。
     *
     * <p><b>必须在 {@code DiceGameMod.registerContent} 的注册循环之前调用</b>——
     * 那个循环遍历 {@code CardDefs.ALL} 逐个注册物品，晚于它就注册不进
     * {@code DeferredRegister}（注册表已经派发过了）。</p>
     *
     * <p>P1-A：去重键是<b>完整 id</b>（{@code namespace:path}）。所以附属的
     * {@code mymod:attack_mid} 与内置的 {@code dice_game:attack_mid} <b>不冲突</b>，
     * 两者都会登记成功。只有「同一个完整 id 被登记两次」才会被跳过并打 {@code ERROR}。</p>
     *
     * @return 实际追加的张数
     */
    public static int collect() {
        CardRegistry registry = DiceGameAPI.cards();
        List<CardSpec> pending = registry.all();
        int added = 0;
        for (CardSpec spec : pending) {
            // P1-A：用完整 id 判重。spec.id() 是裸 path，不能作为键 ——
            // 那会把「不同命名空间的同名 path」误判成冲突。
            String fullId = spec.key().toString();
            if (CardDefs.byId(fullId) != null) {
                DiceGameMod.LOGGER.error(
                        "[卡牌API] 跳过 {}：完整 id '{}' 已被占用（请换一个 path，或确认没有重复登记）",
                        spec.key(), fullId);
                continue;
            }
            if (CardDefs.addFromSpec(spec)) {
                added++;
                ACCEPTED.add(fullId);
                // 分类：附属在 CardSpec.category("damage") 里填的路径转成枚举。
                // 未知路径回退到 UTILITY（与内置「前三类都不适合时兜底」的规则一致）。
                if (spec.categoryTagPath() != null && !spec.categoryTagPath().isEmpty()) {
                    CardCategory cat = CardCategory.byTagPath(spec.categoryTagPath());
                    if (cat == null) {
                        DiceGameMod.LOGGER.warn(
                                "[卡牌API] {} 的分类 '{}' 不是内置分类（damage/food/buff/utility），按 utility 处理",
                                fullId, spec.categoryTagPath());
                        cat = CardCategory.UTILITY;
                    }
                    CardCategory.register(fullId, cat);
                }
                DiceGameMod.LOGGER.info("[卡牌API] 已登记附属卡牌 {}（{}）",
                        fullId, spec.kind().name());
            }
        }
        return added;
    }

    /**
     * ② 把 {@link CardSpec#effect()} 桥接到 {@link CardEffects}。
     *
     * <p>桥接方式是<b>适配器</b>：把内部的 {@code EffectCards.Defer} 包成
     * {@link CardEffectContext} 交给附属的效果实现。这样附属写的 lambda 与
     * 26 张内置效果牌走完全同一条结算链路（共用冷却、选目标会话、筹码派发都一致）。</p>
     *
     * <p>幂等：重复调用只桥接一次。</p>
     */
    public static void registerEffects() {
        if (effectsBridged) {
            return;
        }
        effectsBridged = true;
        for (CardSpec spec : DiceGameAPI.cards().all()) {
            CardEffect effect = spec.effect();
            if (effect == null) {
                continue;      // 战斗牌 / 防守牌没有效果实现
            }
            String fullId = spec.key().toString();
            if (!ACCEPTED.contains(fullId)) {
                continue;      // collect() 已经跳过并报过错（完整 id 冲突 / 其他原因）
            }
            CardEffects.register(fullId, new ApiEffectAdapter(effect));
        }
    }

    /**
     * 把 api 的 {@link CardEffect} 适配成内部的 {@code card.effect.CardEffect}。
     *
     * <p>两者的差别只有第三个参数：内部传 {@code EffectCards.Defer}（包可见字段），
     * api 传 {@link CardEffectContext}（只暴露 {@code defer()} 方法）。</p>
     */
    private static final class ApiEffectAdapter
            implements com.besson.dice_game.card.effect.CardEffect {

        private final CardEffect delegate;

        private ApiEffectAdapter(CardEffect delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean apply(net.minecraft.server.level.ServerPlayer player,
                net.minecraft.world.item.ItemStack stack, EffectCards.Defer defer) {
            return delegate.apply(player, stack, new DeferContext(player, stack, defer));
        }
    }

    /** {@link CardEffectContext} 的实现：所有写操作都转发到内部 {@code Defer}。 */
    private static final class DeferContext implements CardEffectContext {

        private final net.minecraft.server.level.ServerPlayer player;
        private final net.minecraft.world.item.ItemStack stack;
        private final EffectCards.Defer defer;

        private DeferContext(net.minecraft.server.level.ServerPlayer player,
                net.minecraft.world.item.ItemStack stack, EffectCards.Defer defer) {
            this.player = player;
            this.stack = stack;
            this.defer = defer;
        }

        @Override
        public void defer() {
            defer.value = true;
        }

        @Override
        public boolean isDeferred() {
            return defer.value;
        }

        @Override
        public net.minecraft.server.level.ServerPlayer player() {
            return player;
        }

        @Override
        public net.minecraft.world.item.ItemStack stack() {
            return stack;
        }
    }

    /**
     * 注册一张卡的物品（等价于 {@code DiceGameMod.registerContent} 循环里那一行）。
     *
     * <p><b>只能在 {@code RegisterEvent} 派发期间、且早于 {@code DeferredRegister}
     * 自己的 {@code addEntries} 处理器时调用</b>——否则会抛
     * {@code IllegalStateException}（注册表已派发过）。当前主流程未使用本方法
     * （{@code DiceGameMod.registerContent} 内联了同样的逻辑），保留它是给
     * 后续「按需补注册单张卡」的场景留的入口。</p>
     *
     * <p>P1-A：物品 id 走 {@code DiceGameMod.itemPathOf}（只用 path，且附属卡带
     * 命名空间前缀），不能用 {@link CardDef#id()} 的完整串 —— {@code ':'} 会被
     * {@code DeferredRegister} 当成非法字符。</p>
     */
    public static DeferredItem<Item> registerItem(CardDef def) {
        return DiceGameMod.ITEMS.register(DiceGameMod.itemPathOf(def),
                () -> new CardItem(def, new Item.Properties().stacksTo(1)));
    }
}
