package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/**
 * 图腾触发演出：让客户端播放「原版不死图腾」的整套表现，但**飘出来的物品由服务端指定**。
 *
 * <p>原版是怎么做的（`ClientPacketListener#handleEntityEvent` case 35）：
 * <pre>
 * particleEngine.createTrackingEmitter(entity, ParticleTypes.TOTEM_OF_UNDYING, 30);
 * level.playLocalSound(..., SoundEvents.TOTEM_USE, ...);
 * gameRenderer.displayItemActivation(findTotem(player));   // 40 tick 的浮动物品动画
 * </pre>
 * 而 `findTotem(player)` 只会去两只手里找 `Items.TOTEM_OF_UNDYING`，找不到就**回退成原版图腾**。
 * 也就是说：只发实体事件 35，飘出来的永远是原版不死图腾，做不到「用被消耗物品的模型」。
 *
 * <p>所以这里绕开 35，自己把「实体 + 要展示的物品」发给客户端，客户端直接调
 * `GameRenderer#displayItemActivation(ItemStack)`（该方法是 public 的），
 * 曲线、时长（40 tick）、粒子、音效全部与原版一致，只有物品换成我们指定的那个。
 */
public record TotemFxPayload(int entityId, ItemStack stack) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<TotemFxPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(
                    DiceGameMod.MOD_ID, "totem_fx"));

    public static final StreamCodec<RegistryFriendlyByteBuf, TotemFxPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, TotemFxPayload::entityId,
                    ItemStack.OPTIONAL_STREAM_CODEC, TotemFxPayload::stack,
                    TotemFxPayload::new);

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
