package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 -&gt; 服务端：按技能键释放技能（§135）。
 *
 * <p>v40：新增 {@code sub} 字段，用于区分「主动技能」与「副技能」。
 * {@code sub=false} 走 {@code RoleSkills.use()}（原逻辑：主动就绪则主动、冷却中则副技能）；
 * {@code sub=true} 走 {@code RoleSkills.useSub()}（只尝试副技能，绝不触发主动、不因主动未就绪而沉默）。</p>
 */
public record RoleSkillPayload(boolean sub) implements CustomPacketPayload {

    public static final Type<RoleSkillPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "role_skill"));

    public static final StreamCodec<RegistryFriendlyByteBuf, RoleSkillPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buf, payload) -> buf.writeBoolean(payload.sub()),
                    buf -> new RoleSkillPayload(buf.readBoolean()));

    /** 主动技能入口（旧行为） */
    public static RoleSkillPayload activeReq() {
        return new RoleSkillPayload(false);
    }

    /** 副技能独立键入口 */
    public static RoleSkillPayload subReq() {
        return new RoleSkillPayload(true);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
