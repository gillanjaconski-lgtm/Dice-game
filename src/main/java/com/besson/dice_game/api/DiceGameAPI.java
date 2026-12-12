package com.besson.dice_game.api;

import com.besson.dice_game.api.card.CardRegistry;

/**
 * 骰子游戏对外 API 的<b>唯一入口</b>。
 *
 * <p><b>附属模组只 import 这一个类</b>，不要直接碰 {@code com.besson.dice_game.card}
 * 等内部包——那些随时可能重构，而本包承诺向后兼容。</p>
 *
 * <h2>时序契约（必须遵守）</h2>
 * <pre>
 * ① 附属 mod 构造器      →  DiceGameAPI.cards().register(spec)   （进 pending 队列）
 * ② 本模组 RegisterEvent →  遍历 pending，注册 Item
 * ③ 运行时               →  所有查询走 HashMap.get，无锁
 * </pre>
 *
 * <p>换句话说：<b>注册必须在 mod 构造器里做</b>，不能放在 {@code FMLCommonSetupEvent}
 * 或更晚（那时物品注册表已经冻结，注册进去也不会生效）。</p>
 *
 * <h2>最小示例</h2>
 * <pre>
 * public class MyMod {
 *     public MyMod(IEventBus bus) {
 *         DiceGameAPI.cards().register(
 *             CardSpec.builder(ResourceLocation.fromNamespaceAndPath("mymod", "fireball"))
 *                 .name("火球术")
 *                 .description("对 16 格内最近的生物造成 4 点星斗伤害。")
 *                 .kind(CardKind.EFFECT)
 *                 .category("damage")
 *                 .addToRandomPool(true)
 *                 .effect((player, stack, ctx) -&gt; {
 *                     var target = player.level().getNearestPlayer(player, 16.0);
 *                     if (target == null) {
 *                         return false;
 *                     }
 *                     target.hurt(player.damageSources().magic(), 4f);
 *                     return true;
 *                 })
 *                 .build());
 *     }
 * }
 * </pre>
 *
 * <p><b>铁律 1/2/3</b>：本类只有一行转发，不含实现、不 import 内部包。</p>
 */
public final class DiceGameAPI {

    /** API 版本：不兼容变更时 +1，附属模组可据此做版本判断。 */
    public static final int API_VERSION = 1;

    private DiceGameAPI() {
    }

    /** 卡牌注册入口。 */
    public static CardRegistry cards() {
        return CardRegistry.INSTANCE;
    }
}
