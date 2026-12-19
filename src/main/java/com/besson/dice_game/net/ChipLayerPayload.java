package com.besson.dice_game.net;

import java.util.LinkedHashMap;
import java.util.Map;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 -&gt; 客户端：筹码层数 / 方块值 / 印记（协议 v23 新增，v38 加印记）。
 *
 * <p>为什么单独开一个包而不塞进 {@link ChipStatePayload}：那个包是「打开装配界面时才发」的
 * 全量状态，而层数变化发生在战斗、吃东西、被偷赏金这些<b>随时</b>的时刻，需要一条
 * 只有几个 varint 的轻量通道。开发期协议不做兼容。</p>
 *
 * <h2>v38：为什么印记要塞进这个包而不是新开一个</h2>
 *
 * <p>印记（{@code ChipSeals}，语义名 → 层数）与层数在语义上是同一类东西：
 * 「玩家身上的一种可消耗计数」，HUD 也画在同一个网格里（{@link com.besson.dice_game.client.chip.LayerHud}
 * 的体系条目与印记条目共用 index 序列）。两者的变化时机也重合 —— 潮涌引擎在
 * {@code S2_SKILL_CAST} 发印记、在 {@code EffectCards.commitUse} 消耗印记，
 * 都是「玩家做了一件事」的瞬间。合成一个包，客户端每帧拿到的就是<b>同一时刻的完整快照</b>，
 * 不会出现「层数更新了、印记还是上一帧的」这种撕裂。</p>
 *
 * <h2>印记的线格式</h2>
 *
 * <pre>
 *   varint  count
 *   count × { utf key, varint layers }
 * </pre>
 *
 * <p>用 {@code Map} 而不是「按 {@code SealDef.ALL} 顺序发一串 int」：后者省几个字节，
 * 但会让线格式与<b>定义表顺序</b>强耦合 —— 以后在表中间插一个印记，新旧客户端就会
 * 整体错位（层数画到别的图标上）。用 key 自描述，多花十几个字节换来「加印记不用改协议」。</p>
 *
 * @param heal     疗愈层数
 * @param bounty   赏金层数
 * @param charge   科技（电量）
 * @param block    方块值当前值
 * @param blockCap 方块值当前上限（0 = 没装方块系筹码，HUD 整条不显示）
 * @param counter  反击层数（{@code Counters}），HUD 用 {@code stat_counter.png} 显示
 * @param seals     印记层数（语义名 → 层数），只含 &gt; 0 的键
 * @param hurry     是否处于「疾行」状态（双骰 / 迅捷挂起）
 * @param playerAtk 服务端权威攻击力
 * @param playerDef 服务端权威护甲防御
 * @param playerHp  服务端权威最大生命值
 * @param plateProgress 测重压力板累计骰点余数（0..7），-1 表示未装备
 */
public record ChipLayerPayload(int heal, int bounty, int charge, int block, int blockCap,
                               int counter, Map<String, Integer> seals, boolean hurry,
                               int playerAtk, int playerDef, int playerHp, int plateProgress)
        implements CustomPacketPayload {

    public static final Type<ChipLayerPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "chip_layers"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ChipLayerPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buf, p) -> {
                        buf.writeVarInt(p.heal());
                        buf.writeVarInt(p.bounty());
                        buf.writeVarInt(p.charge());
                        buf.writeVarInt(p.block());
                        buf.writeVarInt(Math.max(0, p.blockCap()));
                        buf.writeVarInt(Math.max(0, p.counter()));
                        Map<String, Integer> seals = p.seals() == null ? Map.of() : p.seals();
                        buf.writeVarInt(seals.size());
                        for (Map.Entry<String, Integer> e : seals.entrySet()) {
                            buf.writeUtf(e.getKey(), 64);
                            buf.writeVarInt(Math.max(0, e.getValue() == null ? 0 : e.getValue()));
                        }
                        buf.writeBoolean(p.hurry());
                        buf.writeVarInt(Math.max(1, p.playerAtk()));
                        buf.writeVarInt(Math.max(0, p.playerDef()));
                        buf.writeVarInt(Math.max(1, p.playerHp()));
                        buf.writeByte(p.plateProgress());
                    },
                    buf -> {
                        int heal = buf.readVarInt();
                        int bounty = buf.readVarInt();
                        int charge = buf.readVarInt();
                        int block = buf.readVarInt();
                        int blockCap = buf.readVarInt();
                        int counter = buf.readVarInt();
                        int count = buf.readVarInt();
                        // 上限防御：脏包/恶意包声称有 1e9 个印记时不要真的去 new 一个大 Map。
                        // 印记种类目前 1 个，给到 64 已经远超任何合理规模。
                        if (count < 0 || count > 64) {
                            throw new IllegalArgumentException("非法印记条目数: " + count);
                        }
                        Map<String, Integer> seals = new LinkedHashMap<>(Math.max(4, count));
                        for (int i = 0; i < count; i++) {
                            String key = buf.readUtf(64);
                            seals.put(key, buf.readVarInt());
                        }
                        boolean hurry = buf.readBoolean();
                        int playerAtk = buf.readVarInt();
                        int playerDef = buf.readVarInt();
                        int playerHp = buf.readVarInt();
                        int plateProgress = buf.readByte();
                        return new ChipLayerPayload(heal, bounty, charge, block, blockCap, counter,
                                Map.copyOf(seals), hurry, playerAtk, playerDef, playerHp, plateProgress);
                    });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
