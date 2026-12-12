package com.besson.dice_game.net;

import java.util.List;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ChipDef;
import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.data.RoleCurve;
import com.besson.dice_game.data.RoleState;

import net.minecraft.core.Holder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * 服务端 -&gt; 客户端：筹码装配 / 角色属性界面的全部状态（§113）。
 *
 * <p>界面完全由这份数据驱动，不走容器菜单：筹码列表可以跨多页，容器格数固定 7 格装不下，
 * 而且界面里所有物品本来就不可移动，没必要为它开一个 {@code AbstractContainerMenu}。</p>
 */
public record ChipStatePayload(
        List<String> equipped,
        int coins,
        int pointsTotal,
        int pointsUsed,
        int roleId,
        int roleLevel,
        int roleExp,
        int rolePotential,
        int needExp,
        int needCoins,
        boolean open,
        boolean cardEquipped,
        int playerAtk,
        int playerDef,
        int playerHp) implements CustomPacketPayload {

    public static final Type<ChipStatePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "chip_state"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ChipStatePayload> STREAM_CODEC =
            StreamCodec.of(
                    (buf, p) -> {
                        java.util.List<String> ids = p.equipped();
                        buf.writeVarInt(ids.size());
                        for (String id : ids) {
                            buf.writeUtf(id, 48);
                        }
                        buf.writeVarInt(p.coins());
                        buf.writeVarInt(p.pointsTotal());
                        buf.writeVarInt(p.pointsUsed());
                        buf.writeVarInt(p.roleId());
                        buf.writeVarInt(p.roleLevel());
                        buf.writeVarInt(p.roleExp());
                        buf.writeVarInt(p.rolePotential());
                        buf.writeVarInt(p.needExp());
                        buf.writeVarInt(p.needCoins());
                        buf.writeBoolean(p.open());
                        buf.writeBoolean(p.cardEquipped());
                        buf.writeVarInt(Math.max(1, p.playerAtk()));
                        buf.writeVarInt(Math.max(0, p.playerDef()));
                        buf.writeVarInt(Math.max(1, p.playerHp()));
                    },
                    buf -> {
                        int n = buf.readVarInt();
                        // 上限防御：脏包/恶意包声称有 1e9 个筹码条目时不要真的 new 一个大 ArrayList
                        if (n < 0 || n > 64) {
                            throw new IllegalArgumentException("非法筹码条目数: " + n);
                        }
                        java.util.List<String> ids = new java.util.ArrayList<>(n);
                        for (int i = 0; i < n; i++) {
                            ids.add(buf.readUtf(48));
                        }
                        return new ChipStatePayload(ids,
                                buf.readVarInt(),
                                buf.readVarInt(),
                                buf.readVarInt(),
                                buf.readVarInt(),
                                buf.readVarInt(),
                                buf.readVarInt(),
                                buf.readVarInt(),
                                buf.readVarInt(),
                                buf.readVarInt(),
                                buf.readBoolean(),
                                buf.readBoolean(),
                                buf.readVarInt(),
                                buf.readVarInt(),
                                buf.readVarInt());
                    });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** 从服务端玩家身上采集当前状态。 */
    public static ChipStatePayload of(ServerPlayer player, boolean open) {
        List<ChipDef> defs = ChipLoadout.equipped(player);
        List<String> ids = new java.util.ArrayList<>(defs.size());
        for (ChipDef def : defs) {
            ids.add(def.id());
        }
        int level = RoleState.level(player);
        int needExp = RoleCurve.expToNext(level);
        // 充能条显示「玩家身上已有多少原版经验 / 本级需要多少」，够了就是满条
        int roleExp = Math.min(RoleState.exp(player), needExp);
        int playerAtk = Math.max(1, (int) Math.ceil(readAttr(player, Attributes.ATTACK_DAMAGE, 1.0D)));
        int playerDef = Math.max(0, (int) Math.ceil(readAttr(player, Attributes.ARMOR, 0.0D)));
        int playerHp = Math.max(1, (int) Math.ceil(readAttr(player, Attributes.MAX_HEALTH, 20.0D)));
        return new ChipStatePayload(
                List.copyOf(ids),
                Coins.get(player),
                ChipLoadout.pointsTotal(player),
                ChipLoadout.pointsUsed(player),
                RoleState.roleIndex(player),
                level,
                roleExp,
                RoleState.potential(player) ? 1 : 0,
                needExp,
                RoleCurve.coinsToNext(level),
                open,
                com.besson.dice_game.data.RoleEquip.isEquipped(player),
                playerAtk,
                playerDef,
                playerHp);
    }

    private static double readAttr(ServerPlayer player, Holder<Attribute> attr, double fallback) {
        if (player == null || attr == null) {
            return fallback;
        }
        AttributeInstance inst = player.getAttribute(attr);
        return inst != null ? inst.getValue() : fallback;
    }
}
