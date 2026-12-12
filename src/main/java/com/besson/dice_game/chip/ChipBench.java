package com.besson.dice_game.chip;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.duel.DuelTag;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.CraftingMenu;

/**
 * 工作台（{@code block_bench}）：背包内右键工作台物品 → 直接打开工作台界面。
 *
 * <p>原版没这条路径：{@code AbstractContainerScreen} 里的右键只会走「分堆 / 拾取半组」，
 * 不会调用物品的 {@code use}。L2 Library 的做法是客户端在
 * {@code ScreenEvent.MouseButtonPressed.Pre} 里拦右键、发 C2S、服务端
 * {@code NetworkHooks.openScreen} 开对应 Menu（证据见
 * {@code 2026.11.11-两底鞋与鞘翅-参考模组代码证据.md}）。我们只借机制不抄代码：
 * 拦点击在 {@code client/chip/ChipBenchClient}，判定与开界面都在服务端这里。</p>
 *
 * <p>用 {@link ServerPlayer#openMenu} 而不是 {@code NetworkHooks}：前者是原版路径，
 * 会把当前容器按原版规则换成新的 {@code CraftingMenu}，不需要额外依赖。
 * {@code CraftingMenu(int, Inventory)} 的 {@code ContainerLevelAccess} 是
 * {@code ContainerLevelAccess.NULL}，{@code stillValid} 恒为 true —— 背包里开的工作台
 * 本来就没有坐标，这个语义正好。</p>
 */
public final class ChipBench {

    public static final String CHIP = "block_bench";

    private ChipBench() {
    }

    /** 服务端判定并开界面；返回是否真的开了 */
    public static boolean open(ServerPlayer player) {
        if (player == null || player.isRemoved()) {
            return false;
        }
        if (!ChipLoadout.equippedIds(player).contains(CHIP)) {
            // 正常不会走到这里（客户端会先按自己的列表过滤）；能到这里说明两边不同步，
            // 打一条 info 方便对着日志查「卸下了却还能开」这类问题
            DiceGameMod.LOGGER.info("[筹码] 工作台：{} 请求开台但装配列表里没有 {}，当前装配 {}",
                    player.getGameProfile().getName(), CHIP, ChipLoadout.equippedIds(player));
            return false;
        }
        if (DuelTag.isDueling(player)) {
            return false;
        }
        player.openMenu(new SimpleMenuProvider(
                (wid, inv, p) -> new CraftingMenu(wid, inv),
                Component.translatable("container.crafting")));
        DiceGameMod.LOGGER.debug("[筹码] 工作台：{} 直接在界面内打开工作台", player.getGameProfile().getName());
        return true;
    }
}
