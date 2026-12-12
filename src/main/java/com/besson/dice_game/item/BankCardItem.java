package com.besson.dice_game.item;

import java.util.List;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.util.Notify;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;

/**
 * 银行卡物品（注册 ID：{@code bank_card}，不可堆叠）。
 *
 * <p>由装备通用筹码「银行卡（{@code gen_bank_card}）」的玩家在转账界面点击「存储」生成，
 * 使用 {@link DataComponents#CUSTOM_DATA} 存入整型金币数（{@link #KEY_STORED_COINS}）。
 * 右键使用时将卡内金币直接入账（不吃赏金加成，正常触发金币 HUD 变动弹窗与音效）并消耗本物品；
 * 不可堆叠，可被不灭图腾（{@code block_undying}）按普通不可堆叠物品规则消耗。</p>
 */
public class BankCardItem extends Item {

    /** 物品自定义 NBT 中记录已存金币额的键名。 */
    public static final String KEY_STORED_COINS = "dice_game_bank_coins";

    public BankCardItem(Properties properties) {
        super(properties);
    }

    /** 创建一张携带指定金额的银行卡物品（金额 &lt;= 0 时为空卡）。 */
    public static ItemStack create(int amount) {
        ItemStack stack = new ItemStack(DiceGameMod.BANK_CARD.get());
        if (amount > 0) {
            CompoundTag tag = new CompoundTag();
            tag.putInt(KEY_STORED_COINS, amount);
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        }
        return stack;
    }

    /** 读取银行卡物品上已存储的金币数（空栈或未写入时返回 0）。 */
    public static int getStoredCoins(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return 0;
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return 0;
        }
        return Math.max(0, data.copyTag().getInt(KEY_STORED_COINS));
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        int stored = getStoredCoins(stack);
        if (level.isClientSide || !(player instanceof ServerPlayer sp)) {
            return stored > 0
                    ? InteractionResultHolder.sidedSuccess(stack, level.isClientSide)
                    : InteractionResultHolder.pass(stack);
        }
        if (stored <= 0) {
            Notify.to(sp, "notice.dice_game.bank_card_empty", 0xFFFF5555);
            return InteractionResultHolder.fail(stack);
        }
        // 先消耗物品再加币，避免重入刷币（创造模式同样消耗）
        stack.shrink(1);
        sp.getInventory().setChanged();
        // 直接入账：不走 BountyFormula（不吃赏金加成），正常触发 HUD 变动弹窗与音效
        Coins.add(sp, stored);
        ChipLoadout.sync(sp);
        Notify.to(sp, "notice.dice_game.bank_card_redeemed", 0xFF7FE3A0, stored);
        return InteractionResultHolder.consume(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context,
                                List<Component> tooltip, TooltipFlag flag) {
        int stored = getStoredCoins(stack);
        tooltip.add(Component.translatable("tooltip.dice_game.bank_card.stored", stored)
                .withStyle(ChatFormatting.GOLD));
        tooltip.add(Component.translatable("tooltip.dice_game.bank_card.use")
                .withStyle(ChatFormatting.GRAY));
    }
}
