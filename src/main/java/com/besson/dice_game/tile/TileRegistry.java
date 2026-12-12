package com.besson.dice_game.tile;

import java.util.EnumMap;
import java.util.Map;

/**
 * 地块类型 → 效果实现的注册表（筹码 {@code ChipAbilities} 的同构设计）。
 *
 * <p>新增一种地块效果 = 加一行 {@code register(...)}，不动派发代码。派发只剩
 * {@link TileEffects#apply} 里的一次查表。</p>
 *
 * <p><b>性能约定</b>：用 {@link EnumMap}（枚举键，比 HashMap 快且无哈希开销），
 * 静态块一次性注册，热路径只做一次 {@code EnumMap.get}。{@code EnumMap} 内部就是
 * 一个按 {@code ordinal()} 索引的数组 —— 查表是一次数组下标 + 一次 {@code null} 判定，
 * 比 {@code HashMap} 的 hash + 链表/树查找短，也比原来 javac 生成的
 * {@code $SwitchMap$TileEffect}（一个额外的 {@code int[]} 映射 + 两级查表）更直接。</p>
 *
 * <p>线程：静态块在类初始化时跑完，之后 {@code TABLE} 只读；{@code EnumMap} 的读操作
 * 无锁安全，服务端线程与客户端（若将来复用）并发读没有问题。</p>
 *
 * <p>登记顺序与 {@link TileEffect} 的声明顺序无关，按功能分组以便阅读。</p>
 */
public final class TileRegistry {

    private static final Map<TileEffect, TileAction> TABLE = new EnumMap<>(TileEffect.class);

    private TileRegistry() {
    }

    public static void register(TileEffect effect, TileAction action) {
        TABLE.put(effect, action);
    }

    /** 查表；未注册返回 {@code null}（调用方按「无效果」处理）。 */
    public static TileAction get(TileEffect effect) {
        return TABLE.get(effect);
    }

    /** 已登记的地块数量（自检用） */
    public static int size() {
        return TABLE.size();
    }

    static {
        // ---------------- 位移类 ----------------

        // 传送格：50 格内随机安全位置（企划 176）
        register(TileEffect.TELEPORT, (player, ctx) -> TileEffects.teleport(player));

        // 突击格：选一个生物，传送到它脚边（企划 177）
        register(TileEffect.ASSAULT, (player, ctx) -> TileEffects.assault(player));

        // ---------------- 伤害类 ----------------

        // 雷电格
        register(TileEffect.LIGHTNING, (player, ctx) -> TileEffects.lightning(player));

        // 怪物格：生成 1 只小浣熊（企划 185）
        register(TileEffect.MONSTER, (player, ctx) -> TileEffects.spawnRaccoon(player));

        // ---------------- 收益类 ----------------

        // 治疗格：恢复 4 生命 + 生命恢复 2 持续 2 秒（企划 184）
        register(TileEffect.HEAL, (player, ctx) -> TileEffects.heal(player));

        // 星币格：从 5/6/7/10/15 中随机一项（企划 180），文案回带给调用方播报
        register(TileEffect.COIN, (player, ctx) -> ctx.note(TileEffects.windfall(player)));

        // 卡牌格：随机 2 张（战斗牌 或 效果牌）
        register(TileEffect.CARD, (player, ctx) -> TileEffects.giveCards(player));

        // 疾行格：结算完再掷一次（由调用方读 Outcome.reroll() 决定）
        register(TileEffect.HASTE, (player, ctx) -> ctx.requestReroll());

        // ---------------- 界面类 ----------------

        // 商店格
        register(TileEffect.SHOP, (player, ctx) -> {
            com.besson.dice_game.shop.ShopManager.open(player);
            // 企划 178：由项目 5 的随机地块触发时，额外立刻获得 1 张随机效果牌
            if (ctx.fromRandom) {
                TileEffects.giveEffectCard(player);
            }
        });

        // 筹码格
        register(TileEffect.CHIP, (player, ctx) ->
                com.besson.dice_game.shop.ChipShopManager.open(player));

        // 抽奖格：买卡包，详见 Lottery
        register(TileEffect.LOTTERY, (player, ctx) ->
                com.besson.dice_game.lottery.Lottery.open(player));

        // 问号格：事件名/描述由 TileEvents 统一播报（中央横幅 + 聊天栏），这里不回带文案，
        // 否则同一条事件会在聊天栏出现两次。
        register(TileEffect.QUESTION, (player, ctx) ->
                com.besson.dice_game.event.TileEvents.trigger(player));
    }
}
