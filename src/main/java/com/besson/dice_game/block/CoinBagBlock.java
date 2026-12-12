package com.besson.dice_game.block;

import java.util.List;

import javax.annotation.Nullable;

import com.mojang.serialization.MapCodec;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 小钱袋方块：支持水平朝向摆放，挖掉带回完整保留等级与经验，放置后按当前放置者绑定归属。
 */
public class CoinBagBlock extends HorizontalDirectionalBlock implements EntityBlock {

    public static final MapCodec<CoinBagBlock> CODEC = simpleCodec(CoinBagBlock::new);

    private static final VoxelShape SHAPE = Block.box(2.0, 0.0, 2.0, 14.0, 14.0, 14.0);

    public CoinBagBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new CoinBagBlockEntity(pos, state);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                            @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide) {
            return;
        }
        if (level.getBlockEntity(pos) instanceof CoinBagBlockEntity be) {
            if (placer != null) {
                be.setOwnerUuid(placer.getUUID());
            }
            CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
            if (customData != null) {
                CompoundTag tag = customData.copyTag();
                if (tag.contains(CoinBagBlockEntity.KEY_LEVEL) || tag.contains(CoinBagBlockEntity.KEY_EXP)) {
                    int savedLevel = tag.contains(CoinBagBlockEntity.KEY_LEVEL)
                            ? tag.getInt(CoinBagBlockEntity.KEY_LEVEL)
                            : CoinBagBlockEntity.MIN_LEVEL;
                    int savedExp = tag.contains(CoinBagBlockEntity.KEY_EXP)
                            ? tag.getInt(CoinBagBlockEntity.KEY_EXP)
                            : 0;
                    be.restoreProgress(savedLevel, savedExp);
                }
            }
        }
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hitResult) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (player instanceof ServerPlayer sp && level.getBlockEntity(pos) instanceof CoinBagBlockEntity be) {
            int lv = be.getBagLevel();
            int coins = be.coinsPerRoll();
            int needed = be.requiredExpForNextLevel();
            Component base = needed > 0
                    ? Component.translatable("notice.dice_game.coin_bag.status", lv, coins, be.getExp(), needed)
                    : Component.translatable("notice.dice_game.coin_bag.status_max", lv, coins);
            sp.displayClientMessage(base.copy().withStyle(ChatFormatting.GOLD), true);
        }
        return InteractionResult.CONSUME;
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        ItemStack drop = new ItemStack(this);
        BlockEntity be = params.getOptionalParameter(LootContextParams.BLOCK_ENTITY);
        if (be instanceof CoinBagBlockEntity coinBag) {
            coinBag.writeProgressToItem(drop);
        }
        return List.of(drop);
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context,
                                List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.dice_game.coin_bag.desc").withStyle(ChatFormatting.GRAY));
        int lv = CoinBagBlockEntity.MIN_LEVEL;
        int exp = 0;
        CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
        if (customData != null) {
            CompoundTag tag = customData.copyTag();
            if (tag.contains(CoinBagBlockEntity.KEY_LEVEL)) {
                lv = Math.max(CoinBagBlockEntity.MIN_LEVEL,
                        Math.min(CoinBagBlockEntity.MAX_LEVEL, tag.getInt(CoinBagBlockEntity.KEY_LEVEL)));
            }
            if (tag.contains(CoinBagBlockEntity.KEY_EXP)) {
                exp = Math.max(0, tag.getInt(CoinBagBlockEntity.KEY_EXP));
            }
        }
        int needed = CoinBagBlockEntity.requiredExpForNextLevel(lv);
        if (needed > 0) {
            tooltip.add(Component.translatable("tooltip.dice_game.coin_bag.progress",
                    lv, Math.min(exp, needed - 1), needed).withStyle(ChatFormatting.GOLD));
        } else {
            tooltip.add(Component.translatable("tooltip.dice_game.coin_bag.max", lv)
                    .withStyle(ChatFormatting.GOLD));
        }
    }
}
