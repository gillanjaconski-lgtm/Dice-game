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
        if (stack.isEmpty() || !stack.is(this)) {
            return InteractionResultHolder.fail(stack);
        }
        if (level.isClientSide) {
            return InteractionResultHolder.sidedSuccess(stack, true);
        }
        if (player instanceof ServerPlayer sp) {
            // 事件凭证为一次性消耗品：先扣除再触发，避免事件改动背包或造成死亡后仍保留凭证。
            stack.shrink(1);
            sp.getInventory().setChanged();
            // fromEventItem=true：玩家已主动右键事件物品，就是要它立即生效 → 跳过潜能“物品化”拦截，
            // 否则麻烦侦探潜能下右键事件物品会「物品 → 又变物品」死循环。
            TileEvents.triggerType(sp, type, true);
            // 事件可能把奖励放进刚空出的手持槽，返回实际手持物，避免原版回写旧空栈吞掉奖励。
            return InteractionResultHolder.consume(sp.getItemInHand(hand));
        }
        return InteractionResultHolder.fail(stack);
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
