package com.besson.dice_game.dice;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/**
 * 服务端 → 客户端：本次骰子的结果与掷骰使用的骰子物品外观。
 *
 * <p>{@code second == 0} 表示单骰；否则为「急行」的双骰（两颗骰子的原始点数）。
 * {@code diceStack} 携带单枚掷骰物品（含头骰 {@code PROFILE} 组件），供客户端旋转演出匹配对应材质。</p>
 * {@code skillBonus} 仅为技能卡升级的额外 +N（定骰为 0），{@code total} 是所有来源结算后的地块点数。
 */
public record DiceRollPayload(int value, int second, ItemStack diceStack, int skillBonus, int total)
        implements CustomPacketPayload {

    public static final Type<DiceRollPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "dice_roll"));

    public static final StreamCodec<RegistryFriendlyByteBuf, DiceRollPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, DiceRollPayload::value,
                    ByteBufCodecs.VAR_INT, DiceRollPayload::second,
                    ItemStack.OPTIONAL_STREAM_CODEC, DiceRollPayload::diceStack,
                    ByteBufCodecs.VAR_INT, DiceRollPayload::skillBonus,
                    ByteBufCodecs.VAR_INT, DiceRollPayload::total,
                    DiceRollPayload::new);

    public DiceRollPayload(int value, int second, ItemStack diceStack) {
        this(value, second, diceStack, 0, value + second);
    }

    public DiceRollPayload(int value, int second) {
        this(value, second, ItemStack.EMPTY);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
