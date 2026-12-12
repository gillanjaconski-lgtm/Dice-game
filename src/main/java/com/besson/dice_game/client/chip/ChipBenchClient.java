package com.besson.dice_game.client.chip;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.net.QuickBenchPayload;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 工作台（{@code block_bench}）：在任意容器界面里右键「工作台」物品，直接开工作台。
 *
 * <p>拦截点：{@link ScreenEvent.MouseButtonPressed.Pre}，{@code AbstractContainerScreen}
 * 的右键在 {@code slotClicked} 之前就被取消，所以不会触发原版的「分堆 / 拿半组」。</p>
 *
 * <p>「鼠标下的槽」用 NeoForge 在 {@code AbstractContainerScreen} 上补的公开方法
 * {@code getSlotUnderMouse()}（原版 1.21.1 没有这个方法，是 NeoForge 的补丁 API）。
 * 工程没有 accesstransformer，也不需要为一条筹码引入 mixin/AT。</p>
 *
 * <p><b>为什么要 {@code HIGHEST} 并且「没装筹码也要取消」</b>：右键工作台物品开台是
 * 很多前置库（L2 Library 的 quick access、部分整合包 mod）默认就有的功能，它们挂的是
 * 同一个事件。我们这条筹码的语义是「装了才能开」，所以必须在<b>它之前</b>把事件掐掉，
 * 否则没装筹码时别的 mod 会照开，看起来就像我们的判定失效。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class ChipBenchClient {

    private static final int RIGHT_BUTTON = 1;
    private static final String CHIP = "block_bench";

    private ChipBenchClient() {
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onMousePressed(ScreenEvent.MouseButtonPressed.Pre event) {
        if (event.getButton() != RIGHT_BUTTON) {
            return;
        }
        if (!(event.getScreen() instanceof AbstractContainerScreen<?> screen)) {
            return;
        }
        Slot slot = screen.getSlotUnderMouse();
        if (slot == null) {
            return;
        }
        ItemStack stack = slot.getItem();
        // 只对「没堆叠的工作台」生效（堆叠起来时右键是原版的“放一个下来”）
        if (!stack.is(Items.CRAFTING_TABLE) || stack.getCount() != 1) {
            return;
        }
        boolean has = ChipClientState.equipped.contains(CHIP);
        // 已经开着一个工作台就别再开第二个：服务端会重新下发 openScreen，
        // 客户端重建界面时鼠标会被拉回屏幕中央（看起来像「又开了一次」）
        boolean alreadyOpen = screen.getMenu() instanceof CraftingMenu;
        boolean send = has && !alreadyOpen;
        DiceGameMod.LOGGER.info("[筹码] 工作台右键：装备={} 已开={} → {}",
                has, alreadyOpen, send ? "发包请求" : "拦截（不开）");
        if (send) {
            PacketDistributor.sendToServer(QuickBenchPayload.INSTANCE);
        }
        // 无论装没装都吃下这次右键：装了是我们开，没装是谁都别开
        event.setCanceled(true);
    }
}
