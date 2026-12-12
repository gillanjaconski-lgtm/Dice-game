package com.besson.dice_game.event;

import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

/**
 * 事件物品：右键触发对应随机事件（全局作用于所有玩家）。
 *
 * <p>未实装的事件只播报描述文本。</p>
 */
public class EventItem extends Item {

    private final TileEvents.Type type;

    public EventItem(TileEvents.Type type, Properties properties) {
        super(properties);
        this.type = type;
    }

    public TileEvents.Type eventType() {
        return type;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) {
            return InteractionResultHolder.sidedSuccess(stack, true);
        }
        if (player instanceof ServerPlayer sp) {
            // fromEventItem=true：玩家已主动右键事件物品，就是要它立即生效 → 跳过潜能“物品化”拦截，
            // 否则麻烦侦探潜能下右键事件物品会「物品 → 又变物品」死循环。
            TileEvents.triggerType(sp, type, true);
        }
        return InteractionResultHolder.success(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal(type.desc()).withStyle(ChatFormatting.GRAY));
        if (!type.implemented()) {
            tooltip.add(Component.translatable("item.dice_game.event.unimplemented")
                    .withStyle(ChatFormatting.DARK_GRAY));
        }
    }
}
