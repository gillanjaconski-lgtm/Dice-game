package com.besson.dice_game.tile;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 → 客户端：本次骰点触发的地块结果。
 *
 * <h2>★ 协议语义（2026-11-17 · P0-1 变更）</h2>
 *
 * <p>{@code effects} 字段的类型仍然是 {@code String}（<b>包结构、字段顺序、codec 全部未变</b>），
 * 但<b>内容语义变了</b>：</p>
 *
 * <table border="1">
 *   <caption>effects 字段旧 vs 新</caption>
 *   <tr><th>版本</th><th>格式</th><th>示例</th><th>风险</th></tr>
 *   <tr><td>旧（≤ 45d1e2c）</td><td>{@code TileEffect.ordinal()} 序号，逗号分隔</td>
 *       <td>{@code "2,6,8"}</td>
 *       <td>🔴 枚举加值/调顺序 → 客户端图标全错，且编译期无警告</td></tr>
 *   <tr><td>新</td><td>{@link TileEffect#id()} 稳定字符串，逗号分隔</td>
 *       <td>{@code "shop,lightning,chip"}</td>
 *       <td>✅ 枚举顺序与协议彻底解耦</td></tr>
 * </table>
 *
 * <p><b>为什么不用改包结构</b>：字段本来就是 {@code String}，所以这是一次
 * <b>纯传值方式的变更</b>，{@code STREAM_CODEC} 一行都不用动。
 * 代价只有包体变大：{@code "8"} → {@code "chip"}，约 +5~20 字节/格；
 * 而本包本来就带中文 {@code text} 字段，增量占比 &lt; 0.3%。</p>
 *
 * <p><b>兼容性</b>：客户端 {@code TileResultOverlay.show()} 对纯数字段保留了
 * 旧 {@code ordinal} 反解，所以热更新期间「新客户端 + 旧服务端」不会整屏空白。
 * 反之「旧客户端 + 新服务端」不兼容（旧客户端只认数字），
 * 但本模组客户端与服务端<b>永远同版本发布</b>，无实际影响。</p>
 *
 * @param text       展示用文本（每行一条）
 * @param effects    地块的<b>稳定 id</b> 列表（逗号分隔），用于画图标。见上方表格
 * @param sequential 是否逐个播放（岔路）而不是同时播放（骰点）
 * @param stepId     步号：客户端回执必须原样带回；0 表示这一步不需要回执
 */
public record TileResultPayload(String text, String effects, boolean sequential, long stepId)
        implements CustomPacketPayload {

    public static final Type<TileResultPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "tile_result"));

    public static final StreamCodec<RegistryFriendlyByteBuf, TileResultPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.STRING_UTF8, TileResultPayload::text,
                    ByteBufCodecs.STRING_UTF8, TileResultPayload::effects,
                    ByteBufCodecs.BOOL, TileResultPayload::sequential,
                    ByteBufCodecs.VAR_LONG, TileResultPayload::stepId,
                    TileResultPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
