package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 -&gt; 客户端：筹码商店全量状态（§128 / §134 改版）。
 *
 * <p>完整货架使用手写编解码。只有 opening 快照允许打开界面。
 * <b>读写顺序必须严格一致</b>：§134 修过一个 bug —— 写的时候 offers、shields 两个字符串在最前，
 * 读的时候却把 shields 放在四个 int 之后，整条数据错位，界面价格显示成了 -96。</p>
 *
 * @param offers       货架上的筹码 id，{@code |} 分隔（未购买时为空串）
 * @param coins        当前星币
 * @param price        当前应付总价（基础价 + 已屏蔽体系的加价）
 * @param rerolls      已付费重抽次数
 * @param freeLeft     剩余免费重抽次数
 * @param shields      已屏蔽体系（枚举名，逗号分隔）
 * @param shieldCost   下一个屏蔽的价格（0 = 免费）
 * @param rerollCost   下一次重抽价格（0 = 用免费次数）
 * @param pointsTotal  筹码点数上限
 * @param pointsUsed   已用点数
 * @param noMoreShield 是否已屏蔽到上限
 * @param bought       是否已付款（决定界面处于「购买前」还是「刷新 / 选择」阶段）
 * @param expiresAt    服务端会话截止游戏刻，重新打开已付款货架不续期
 */
public record ChipShopPayload(String offers, int coins, int price, int rerolls, int freeLeft,
                              String shields, int shieldCost, int rerollCost,
                              int pointsTotal, int pointsUsed, boolean noMoreShield,
                              boolean bought, long sessionId, int revision, boolean opening, long expiresAt)
        implements CustomPacketPayload {

    public static final Type<ChipShopPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "chip_shop"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ChipShopPayload> STREAM_CODEC =
            StreamCodec.of((buf, p) -> {
                buf.writeUtf(p.offers() == null ? "" : p.offers(), 512);
                buf.writeUtf(p.shields() == null ? "" : p.shields(), 256);
                buf.writeVarInt(p.coins());
                buf.writeVarInt(p.price());
                buf.writeVarInt(p.rerolls());
                buf.writeVarInt(p.freeLeft());
                buf.writeVarInt(p.shieldCost());
                buf.writeVarInt(p.rerollCost());
                buf.writeVarInt(p.pointsTotal());
                buf.writeVarInt(p.pointsUsed());
                buf.writeBoolean(p.noMoreShield());
                buf.writeBoolean(p.bought());
                buf.writeVarLong(p.sessionId());
                buf.writeVarInt(p.revision());
                buf.writeBoolean(p.opening());
                buf.writeVarLong(p.expiresAt());
            }, buf -> {
                String offers = buf.readUtf(512);
                String shields = buf.readUtf(256);
                int coins = buf.readVarInt();
                int price = buf.readVarInt();
                int rerolls = buf.readVarInt();
                int freeLeft = buf.readVarInt();
                int shieldCost = buf.readVarInt();
                int rerollCost = buf.readVarInt();
                int pointsTotal = buf.readVarInt();
                int pointsUsed = buf.readVarInt();
                boolean noMoreShield = buf.readBoolean();
                boolean bought = buf.readBoolean();
                return new ChipShopPayload(offers, coins, price, rerolls, freeLeft, shields,
                        shieldCost, rerollCost, pointsTotal, pointsUsed, noMoreShield, bought,
                        buf.readVarLong(), buf.readVarInt(), buf.readBoolean(), buf.readVarLong());
            });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
