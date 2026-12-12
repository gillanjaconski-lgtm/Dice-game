package com.besson.dice_game.client.target;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.CardItem;

import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

/**
 * 选择器开着的时候，给手里那张效果牌加附魔光效；选择器一关就撤掉。
 *
 * <p><b>纯事件驱动</b>：没有周期任务。开的那一下由 {@link GazeMode#begin} 和三个
 * 选择器界面的 {@code init()} 调 {@link #on()}，关的那一下由 {@code onClose()} /
 * {@code removed()} 和 {@link GazeMode#confirm}/{@link GazeMode#cancel} 调 {@link #off()}；
 * 退出世界（{@link ClientPlayerNetworkEvent.LoggingOut}）兜底再撤一次。</p>
 *
 * <p>只动本地客户端手上的那一份 {@link ItemStack}，服务端下一次同步会覆盖它，
 * 所以不会污染存档、也不会让别的玩家看到。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class SelectorGlint {

    /** 上一次加过光效的那份堆叠（换手 / 关界面时要把它撤干净） */
    private static ItemStack touched;

    private SelectorGlint() {
    }

    /** 选择器开启：给主手的这张效果牌加光效（重复调用无副作用） */
    public static void on() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        ItemStack held = mc.player.getMainHandItem();
        if (held.isEmpty() || !(held.getItem() instanceof CardItem card)
                || !card.def().isEffect()) {
            off();
            return;
        }
        if (touched != null && touched != held) {
            off();      // 途中有换手，旧的先撤
        }
        held.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        touched = held;
    }

    /** 选择器关闭：把光效撤掉（重复调用无副作用） */
    public static void off() {
        if (touched != null && touched.has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE)) {
            touched.remove(DataComponents.ENCHANTMENT_GLINT_OVERRIDE);
        }
        touched = null;
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        // 退出世界时界面可能来不及关，兜底撤一次
        off();
    }
}
