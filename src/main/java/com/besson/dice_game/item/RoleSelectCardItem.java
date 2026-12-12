package com.besson.dice_game.item;

import com.besson.dice_game.data.RoleSelectCards;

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

import java.util.List;

/**
 * 自选卡：抽奖格给玩家的<b>第一张技能卡</b>的替代品（每玩家只生效一次）。
 *
 * <p>右键 → 服务端校验持有后让客户端打开「自选技能卡」界面（复用定向骰点的选择器布局）；
 * 玩家点选确认后客户端发包，服务端再校验持有 → 消耗 1 张自选卡 → 发放对应的技能卡
 * （见 {@link RoleSelectCards#redeem}）。</p>
 *
 * <p>贴图只复用技能卡的卡底（{@code textures/item/role/base/role_01}），不带物品图标层。</p>
 */
public class RoleSelectCardItem extends Item {

    public RoleSelectCardItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide || !(player instanceof ServerPlayer sp)) {
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }
        // 界面由服务端下发打开（客户端不能自己凭空开这个界面）
        RoleSelectCards.open(sp);
        return InteractionResultHolder.success(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context,
                                List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.dice_game.role_select_card")
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.dice_game.role_select_card.use")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}
