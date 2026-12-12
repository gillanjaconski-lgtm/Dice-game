package com.besson.dice_game.net;

import java.util.List;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 -&gt; 服务端：词条工坊操作请求（协议 v53；v56 起按书店 / 重铸台模式由服务端强制门控）。
 *
 * <p>所有扣费、物品消耗、模式校验与随机判定一律在服务端完成，结果经 {@link AffixWorkshopResultPayload} 回传。</p>
 *
 * @param op          操作类型常量（{@link #OP_ATTACH} ~ {@link #OP_REFINE_CHIP}）
 * @param targetSlot  目标物品在玩家背包中的槽位索引（筹码精炼时为核心主筹槽位）
 * @param materialId  可选倾向材料 ID（为空串表示不使用倾向材料）
 * @param entryIndex  目标词条槽索引（锁定切换 / 词条精炼用）
 * @param feederSlots 筹码精炼时的副筹垫槽背包索引列表（最多 3 枚）
 * @param insured     筹码精炼时是否启用保险金
 */
public record AffixWorkshopActionPayload(
        int op,
        int targetSlot,
        String materialId,
        int entryIndex,
        List<Integer> feederSlots,
        boolean insured) implements CustomPacketPayload {

    public static final int OP_ATTACH = 0;
    public static final int OP_REROLL = 1;
    public static final int OP_TOGGLE_LOCK = 2;
    public static final int OP_REFINE_AFFIX = 3;
    public static final int OP_UNLOCK_SLOT = 4;
    public static final int OP_REFINE_CHIP = 5;

    /** 伪造包防御：材料 ID 最大长度 */
    private static final int MAX_MATERIAL_ID_LEN = 64;
    /** 伪造包防御：副筹槽位列表最大长度 */
    private static final int MAX_FEEDER_SLOTS = 8;

    public AffixWorkshopActionPayload {
        materialId = materialId == null ? "" : materialId;
        feederSlots = feederSlots == null ? List.of() : List.copyOf(feederSlots);
    }

    public static final Type<AffixWorkshopActionPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "affix_workshop_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AffixWorkshopActionPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, AffixWorkshopActionPayload::op,
                    ByteBufCodecs.VAR_INT, AffixWorkshopActionPayload::targetSlot,
                    ByteBufCodecs.stringUtf8(MAX_MATERIAL_ID_LEN), AffixWorkshopActionPayload::materialId,
                    ByteBufCodecs.VAR_INT, AffixWorkshopActionPayload::entryIndex,
                    ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list(MAX_FEEDER_SLOTS)),
                    AffixWorkshopActionPayload::feederSlots,
                    ByteBufCodecs.BOOL, AffixWorkshopActionPayload::insured,
                    AffixWorkshopActionPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
