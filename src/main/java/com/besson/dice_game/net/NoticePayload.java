package com.besson.dice_game.net;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 → 客户端：在角色界面左上角弹提示（协议 v41：文本从 {@code String} 改为 {@link Component}）。
 *
 * <p><b>为什么改成 Component</b>：以前服务端先拼好中文串再发过去，客户端原样显示——
 * 语言文件完全没机会参与，英文客户端也只能看中文。现在服务端只发
 * {@code Component.translatable(key, args)}，由<b>客户端</b>按自己的语言解析。</p>
 *
 * <p>调用点请用两个工厂，别手写构造：</p>
 * <ul>
 *   <li>{@link #key(String, int, Object...)} —— 有 lang 键的（默认走这条）；</li>
 *   <li>{@link #literal(String, int)} —— 尚未 i18n 化的中文原文（过渡用）。</li>
 * </ul>
 */
public record NoticePayload(Component text, int color) implements CustomPacketPayload {

    public static final Type<NoticePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "role_msg"));

    /**
     * 协议 v41：第一个字段改用 {@link ComponentSerialization#STREAM_CODEC}
     * （{@code StreamCodec<RegistryFriendlyByteBuf, Component>}，与本包泛型一致）。
     */
    public static final StreamCodec<RegistryFriendlyByteBuf, NoticePayload> STREAM_CODEC =
            StreamCodec.composite(
                    ComponentSerialization.STREAM_CODEC, NoticePayload::text,
                    ByteBufCodecs.VAR_INT, NoticePayload::color,
                    NoticePayload::new);

    /** 字面量工厂：文本原样显示（不含 lang 解析）。 */
    public static NoticePayload literal(String text, int color) {
        return new NoticePayload(Component.literal(text), color);
    }

    /** lang 键工厂：客户端按当前语言解析，{@code args} 对应文案里的 {@code %s}。 */
    public static NoticePayload key(String key, int color, Object... args) {
        return new NoticePayload(Component.translatable(key, args), color);
    }

    /**
     * 兼容旧写法 {@code new NoticePayload("中文", color)}（等同 {@link #literal}）。
     *
     * <p>留它是为了让「归别人改的调用点」不必在本轮改动里被牵连：只要那边还传中文串，
     * 编译与显示行为都保持原样；等那边自行迁到 {@code NoticePayload.key} 即可删掉。</p>
     */
    public NoticePayload(String text, int color) {
        this(Component.literal(text), color);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}