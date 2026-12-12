package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.data.RoleEquip;
import com.besson.dice_game.data.RoleState;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/**
 * 客户端 -&gt; 服务端：筹码界面里的动作。
 *
 * <p>{@code action} 取值：{@code equip} / {@code unequip} / {@code upgrade} / {@code break}；
 * 只有装备与卸下会用到 {@code id}（筹码 id）。所有结果都以服务端为准，客户端只负责发请求。</p>
 */
public record ChipActionPayload(String action, String id) implements CustomPacketPayload {

    public static final Type<ChipActionPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "chip_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ChipActionPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.stringUtf8(16), ChipActionPayload::action,
                    ByteBufCodecs.stringUtf8(48), ChipActionPayload::id,
                    ChipActionPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    private static int parseInt(String s) {
        try {
            return Integer.parseInt(s);
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** 服务端处理；任何非法输入或非法状态都静默忽略。 */
    public static void handle(ServerPlayer player, ChipActionPayload payload) {
        if (player == null || player.isRemoved() || !player.isAlive()
                || player.isSpectator()
                || com.besson.dice_game.combat.duel.DuelTag.isDueling(player)) {
            return;
        }
        switch (payload.action()) {
            case "equip" -> ChipLoadout.equipFromInventory(player, payload.id());
            case "unequip" -> ChipLoadout.unequip(player, payload.id());
            case "upgrade" -> {
                // §140：id 非空 = 预览状态下升级背包里那张卡（还没装备）
                int pending = parseInt(payload.id());
                if (pending > 0 && RoleEquip.equipped(player) <= 0) {
                    if (RoleState.tryUpgradeHeld(player, pending)) {
                        com.besson.dice_game.data.RoleEquip.refreshRoleScreen(player, pending);
                    }
                } else {
                    RoleState.tryUpgrade(player);
                }
            }
            case "break" -> {
                int pendingBreak = parseInt(payload.id());
                if (pendingBreak > 0 && RoleEquip.equipped(player) <= 0) {
                    if (RoleState.tryBreakthroughHeld(player, pendingBreak)) {
                        com.besson.dice_game.data.RoleEquip.refreshRoleScreen(player, pendingBreak);
                    }
                } else {
                    RoleState.tryBreakthrough(player);
                }
            }
            default -> {
                return;
            }
        }
        ChipLoadout.sync(player);
    }
}
