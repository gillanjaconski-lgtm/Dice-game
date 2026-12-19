package com.besson.dice_game.block;

import java.util.List;
import java.util.Locale;

import com.besson.dice_game.card.CardCraftSessions;
import com.besson.dice_game.combat.duel.DuelTag;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.net.AffixWorkshopOpenPayload;
import com.besson.dice_game.net.ModPayloads;
import com.besson.dice_game.util.Notify;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 城镇功能设施方块（支持水平朝向摆放，非满立方体模型配合 {@code noOcclusion()} 渲染）：
 * <ul>
 *   <li>{@link Kind#BOOKSTORE}（书店）：打开词条附加界面（服务端锁定 {@code MODE_BOOKSTORE}）；</li>
 *   <li>{@link Kind#SYNTHESIS_HOUSE}（合成屋）：打开 21 张卡牌制作界面；</li>
 *   <li>{@link Kind#REFORGE_TABLE}（重铸台）：打开词条刷新与锁定界面（服务端锁定 {@code MODE_REFORGE}）。</li>
 * </ul>
 */
public class TownStationBlock extends HorizontalDirectionalBlock {

    /** 设施类型 */
    public enum Kind {
        BOOKSTORE("tooltip.dice_game.bookstore"),
        SYNTHESIS_HOUSE("tooltip.dice_game.synthesis_house"),
        REFORGE_TABLE("tooltip.dice_game.reforge_table");

        private final String tooltipKey;

        Kind(String tooltipKey) {
            this.tooltipKey = tooltipKey;
        }

        public String tooltipKey() {
            return tooltipKey;
        }

        public static Kind fromName(String raw) {
            if (raw == null) {
                return BOOKSTORE;
            }
            return switch (raw.toUpperCase(Locale.ROOT)) {
                case "SYNTHESIS_HOUSE" -> SYNTHESIS_HOUSE;
                case "REFORGE_TABLE" -> REFORGE_TABLE;
                default -> BOOKSTORE;
            };
        }
    }

    public static final MapCodec<TownStationBlock> CODEC = RecordCodecBuilder.mapCodec(instance ->
            instance.group(
                    Codec.STRING.fieldOf("kind").forGetter(b -> b.kind.name()),
                    propertiesCodec()
            ).apply(instance, (rawKind, props) -> new TownStationBlock(Kind.fromName(rawKind), props)));

    private final Kind kind;

    public TownStationBlock(Kind kind, Properties properties) {
        super(properties);
        this.kind = kind == null ? Kind.BOOKSTORE : kind;
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    public Kind kind() {
        return kind;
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
        Direction facing = kind == Kind.REFORGE_TABLE
                ? context.getHorizontalDirection().getClockWise()
                : context.getHorizontalDirection().getOpposite();
        return defaultBlockState().setValue(FACING, facing);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hitResult) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (!(player instanceof ServerPlayer sp)) {
            return InteractionResult.CONSUME;
        }
        CardCraftSessions.clear(sp);
        if (DuelTag.isDueling(sp)) {
            Notify.to(sp, "notice.dice_game.station_blocked_duel", 0xFFFF6666);
            return InteractionResult.CONSUME;
        }
        switch (kind) {
            case BOOKSTORE -> {
                ModPayloads.setWorkshopMode(sp, AffixWorkshopOpenPayload.MODE_BOOKSTORE);
                PacketDistributor.sendToPlayer(sp, new AffixWorkshopOpenPayload(
                        Coins.get(sp),
                        AffixWorkshopOpenPayload.TAB_FORGE,
                        AffixWorkshopOpenPayload.MODE_BOOKSTORE));
            }
            case REFORGE_TABLE -> {
                ModPayloads.setWorkshopMode(sp, AffixWorkshopOpenPayload.MODE_REFORGE);
                PacketDistributor.sendToPlayer(sp, new AffixWorkshopOpenPayload(
                        Coins.get(sp),
                        AffixWorkshopOpenPayload.TAB_FORGE,
                        AffixWorkshopOpenPayload.MODE_REFORGE));
            }
            case SYNTHESIS_HOUSE -> CardCraftSessions.open(sp, pos);
        }
        return InteractionResult.CONSUME;
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved) {
        if (!level.isClientSide && kind == Kind.SYNTHESIS_HOUSE && !newState.is(this)) {
            CardCraftSessions.removeHouse(level, pos);
        }
        super.onRemove(state, level, pos, newState, moved);
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        List<ItemStack> drops = super.getDrops(state, params);
        if (!drops.isEmpty()) {
            return drops;
        }
        return List.of(new ItemStack(this));
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context,
                                List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable(kind.tooltipKey()).withStyle(ChatFormatting.GRAY));
    }
}
