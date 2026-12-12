package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 -&gt; 客户端：打开星斗场界面。
 *
 * <p>v2：带会话号 sid 与服务端血量。客户端不再用 {@code getHealth()} 猜血量
 * （实测出现过 1e-6 残血导致的「演判死、服务端判活」）。</p>
 *
 * <p>atk 系 / def 系 是「第 1 轮」的攻守：攻方 = 发起者，守方 = 目标。PvP 两端拿到的是同一组数。</p>
 *
 * <p><b>v24 新增 panelAtk / panelAtkDef / panelDefAtk / panelDefDef</b>：服务端算好的
 * 「含筹码加成的面板攻防」。旧实现让客户端自己读实体属性，结果遗物在进场时挂的临时攻击
 * （破损金币袋、九全大补丸）与伤害阶段才结算的攻击（危险刀刃）全都不显示 ——
 * 属性同步比界面打开晚一个 tick，而面板只在 init 读一次。现在面板一律以服务端下发的为准。</p>
 *
 * <p><b>v30 新增 baseAtk / baseAtkDef / baseDefAtk / baseDefDef</b>：不带筹码加成的
 * 「局外面板」。界面刚打开时先显示这组数，入场动画放完再把筹码/技能给的额外攻击叠上去，
 * 让玩家看清「基础值 → 临时提升」两段。</p>
 *
 * <p><b>v34 新增 confirmDeadlineTick / idlePenaltyStacks</b>（A3 决斗计时重构）：
 * 前者是「攻方确认」的绝对截止时间戳（epoch 毫秒，0 = 没有窗口 / 已确认），
 * 客户端据此画倒计时；后者是当前挂机惩罚层数（0..3），客户端可显示「-20%/-40%/-60%」。</p>
 */
public record ArenaOpenPayload(int sid, int targetId, int pointsMax, int role,
                               int atkHp, int atkMax, int defHp, int defMax,
                               int panelAtk, int panelAtkDef, int panelDefAtk, int panelDefDef,
                               int baseAtk, int baseAtkDef, int baseDefAtk, int baseDefDef,
                               long confirmDeadlineTick, int idlePenaltyStacks,
                               String opponentName, String opponentEntityTypeId,
                               boolean crossDimension, int round, long actionId, int rawBaseAttack, int rawDefenderAttack,
                               java.util.UUID originalAttackerId, java.util.UUID originalDefenderId,
                               byte atkChipAnimMode, byte defChipAnimMode)
        implements CustomPacketPayload {

    /**
     * v35：跨维度对手显示所需的三要素。
     *
     * <ul>
     *   <li>{@code opponentName} —— 本端玩家的<b>对手</b>显示名（攻方 role=0 时是 target，守方 role=1 时是发起者 player）；</li>
     *   <li>{@code opponentEntityTypeId} —— 对手实体类型 ID（如 {@code minecraft:spider}），跨维度时供客户端构造渲染预览；
     *       玩家对手固定为 {@code minecraft:player}；</li>
     *   <li>{@code crossDimension} —— {@code true} 表示对手与持有本包的玩家不在同一维度：客户端
     *       {@code mc.level.getEntity(targetId)} 一定取不到实体，<b>绝不能再回退到附近最近的敌对生物</b>。</li>
     * </ul>
     *
     * <p>血量 {@code atkHp/atkDef...} 语义不变：攻方（发起者）= atk 系、守方（目标）= def 系，两端拿到同一组数。</p>
     */
    public ArenaOpenPayload {
        opponentName = opponentName == null ? "" : opponentName;
        opponentEntityTypeId = opponentEntityTypeId == null ? "" : opponentEntityTypeId;
    }

    public static final Type<ArenaOpenPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "arena_open"));

    /** 名称/类型 ID 的线上长度上限（含 § 格式化码的长名字也足够，超长一律截断防伪造包）。 */
    private static final int MAX_OPPONENT_STR_LEN = 512;

    public static final StreamCodec<RegistryFriendlyByteBuf, ArenaOpenPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buf, v) -> {
                        buf.writeVarInt(v.sid());
                        buf.writeVarInt(v.targetId());
                        buf.writeVarInt(v.pointsMax());
                        buf.writeVarInt(v.role());
                        buf.writeVarInt(v.atkHp());
                        buf.writeVarInt(v.atkMax());
                        buf.writeVarInt(v.defHp());
                        buf.writeVarInt(v.defMax());
                        buf.writeVarInt(v.panelAtk());
                        buf.writeVarInt(v.panelAtkDef());
                        buf.writeVarInt(v.panelDefAtk());
                        buf.writeVarInt(v.panelDefDef());
                        buf.writeVarInt(v.baseAtk());
                        buf.writeVarInt(v.baseAtkDef());
                        buf.writeVarInt(v.baseDefAtk());
                        buf.writeVarInt(v.baseDefDef());
                        // v34：确认截止时间戳用 VAR_LONG（纪元毫秒，超出 int 范围）
                        buf.writeVarLong(v.confirmDeadlineTick());
                        buf.writeVarInt(v.idlePenaltyStacks());
                        // v35：跨维度对手名称 / 实体类型 ID / 跨维度标记
                        buf.writeUtf(v.opponentName(), MAX_OPPONENT_STR_LEN);
                        buf.writeUtf(v.opponentEntityTypeId(), MAX_OPPONENT_STR_LEN);
                        buf.writeBoolean(v.crossDimension());
                        buf.writeVarInt(v.round()); buf.writeVarLong(v.actionId());
                        buf.writeVarInt(v.rawBaseAttack()); buf.writeVarInt(v.rawDefenderAttack());
                        buf.writeUUID(v.originalAttackerId()); buf.writeUUID(v.originalDefenderId());
                        buf.writeByte(v.atkChipAnimMode()); buf.writeByte(v.defChipAnimMode());
                    },
                    buf -> new ArenaOpenPayload(buf.readVarInt(), buf.readVarInt(),
                            buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                            buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                            buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                            buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                            buf.readVarLong(), buf.readVarInt(),
                            buf.readUtf(MAX_OPPONENT_STR_LEN), buf.readUtf(MAX_OPPONENT_STR_LEN),
                            buf.readBoolean(), buf.readVarInt(), buf.readVarLong(), buf.readVarInt(), buf.readVarInt(), buf.readUUID(), buf.readUUID(),
                            buf.readByte(), buf.readByte()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
