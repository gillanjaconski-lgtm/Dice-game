package com.besson.dice_game.item;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.data.RoleCards;
import com.besson.dice_game.data.RoleEquip;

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

import java.util.Locale;

/**
 * 技能卡物品（§113，§138 改版）。
 *
 * <p>养成数据（等级 / 潜能突破）现在<b>存在卡自己的 {@link DiceGameMod#ROLE_DATA} 组件上</b>，
 * 卡在背包里、箱子里、地上都带着数据；右键只打开角色属性页，装备要点界面里的「装备」按钮。</p>
 */
public class RoleCardItem extends Item {
    /** 角色编号（1~30；对应 {@link RoleCards#id(int)} 的零基索引加1）。 */
    private final int index;

    public RoleCardItem(int index, Properties properties) {
        super(properties);
        this.index = index;
    }

    public int index() {
        return index;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide || !(player instanceof ServerPlayer sp)) {
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }
        // §136：右键只打开角色属性页，装备要点界面里的「装备」按钮
        ChipLoadout.sync(sp);
        RoleEquip.openRoleScreen(sp, index);
        return InteractionResultHolder.success(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context,
                                java.util.List<Component> tooltip, TooltipFlag flag) {
        com.besson.dice_game.data.RoleCardData data =
                stack.getOrDefault(DiceGameMod.ROLE_DATA.get(),
                        com.besson.dice_game.data.RoleCardData.DEFAULT);
        tooltip.add(Component.literal("Lv." + data.level()
                        + (data.potential() ? " · 潜能已突破" : ""))
                .withStyle(ChatFormatting.GOLD));
        tooltip.add(Component.translatable(String.format(Locale.ROOT,
                        "role.dice_game.role_%02d.summary", index))
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.dice_game.rolecard.view").withStyle(ChatFormatting.GRAY));
    }

    /** 供注册时取模组 id 用（避免每个调用点重复 import）。 */
    public static String modId() {
        return DiceGameMod.MOD_ID;
    }
}
