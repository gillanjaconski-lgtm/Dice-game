package com.besson.dice_game.compat.create;

import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;

import net.minecraft.server.level.ServerPlayer;

/**
 * 「女仆装」应力档位的<b>唯一</b>换算处。
 *
 * <h2>档位表（按玩家当前方块值<b>上限</b>）</h2>
 * <table border="1">
 *   <caption>方块值上限 → 额外应力</caption>
 *   <tr><th>方块值上限</th><th>额外 SU</th><th>capacity 增量</th><th>总 SU</th></tr>
 *   <tr><td>0~4</td><td>3840</td><td>120.0</td><td>4096</td></tr>
 *   <tr><td>5~7</td><td>7936</td><td>248.0</td><td>8192</td></tr>
 *   <tr><td>8~10</td><td>12032</td><td>376.0</td><td>12288</td></tr>
 *   <tr><td>11~20</td><td>16128</td><td>504.0</td><td>16384</td></tr>
 * </table>
 *
 * <p><b>上限 20 是硬顶</b>（{@link LayerStore#BLOCK_CAP}），所以 ≥11 实际只到 11~20，
 * 表里最后一档写「11~20」而不是「≥11」就是为了不让读者误以为能无限涨。</p>
 *
 * <h2>★ 为什么每档都减 256：让总应力成为 4096 的整数倍</h2>
 * <p>手摇曲柄自身的基础 capacity 是 8.0（= 256 SU），本类返回的是<b>增量</b>，
 * 两者相加才是玩家实际得到的总应力。若增量取 4096 的整数倍（4096 / 8192 / 12288 / 16384），
 * 加上基础的 256 SU 之后总应力就变成 4352 / 8448 / 12544 / 16640 —— <b>每档都多出一个 256 的零头</b>，
 * 既不规整、也不便于心算和文档表述。</p>
 * <p>所以四档各减 256（→ 3840 / 7936 / 12032 / 16128），使
 * <b>总 SU = 4096 / 8192 / 12288 / 16384</b>，即 4096 的 1/2/3/4 倍；
 * 对应总 capacity = <b>128 / 256 / 384 / 512</b>，即 128 的 1/2/3/4 倍。
 * 两条数列同时规整，这是本次数值调整的唯一目的，<b>档位边界与基础 8.0 均未改动</b>。</p>
 *
 * <h2>★ 单位：这里返回的是 capacity，不是 SU</h2>
 * <p>Create 的应力公式（javap 实证 {@code GeneratingKineticBlockEntity#addToGoggleTooltip}）：</p>
 * <pre>
 *   实际 SU = calculateAddedStressCapacity() × |getGeneratedSpeed()|
 * </pre>
 * <p>手摇曲柄转速 32 RPM（{@code HandCrankBlock#getRotationSpeed()}，javap 确认
 * {@code return 32}），所以 {@code capacity = SU / 32}。
 * {@code calculateAddedStressCapacity()} 要的是 <b>capacity</b>，直接把 SU 填进去会
 * 放大 32 倍 —— 这是本需求最容易踩的数值坑。</p>
 *
 * <h2>★ 「额外」增量，不是总量</h2>
 * <p>Create 手摇曲柄自身的基础 capacity 是 {@code 8.0}（256 SU，跟随
 * {@code create-server.toml} 的 {@code stressValues.v2.capacity.hand_crank}）。
 * 本类返回的只是<b>增量</b>，由调用方叠在基础值上：</p>
 * <pre>
 *   总 capacity = 8.0 + 增量
 *   上限 0~4  → 128.0（4096 SU）
 *   上限 5~7  → 256.0（8192 SU）
 *   上限 8~10 → 384.0（12288 SU）
 *   上限 ≥11  → 512.0（16384 SU）
 * </pre>
 *
 * <h2>为什么单独抽一个类</h2>
 * <p>两条路径（{@code HandCrankUseMixin} 的 Create 原版手摇曲柄、
 * {@link CreateCrankBlockEntity} 的永动曲柄）必须给出<b>完全一致</b>的数值。
 * 档位表写两份，迟早有一份会漂移。所以两条路径都只调本类。</p>
 *
 * <p><b>本类不 import 任何 {@code com.simibubi.*}</b>：唯一的 Create 依赖是
 * {@link CreateCrankBlock#ROTATION_SPEED}，而它是 {@code static final int} 编译期常量，
 * javac 会内联成字面量 32，不会触发 Create 类的加载。</p>
 */
public final class CrankStressTiers {

    private CrankStressTiers() {
    }

    /**
     * 方块值上限 → 额外应力（SU）。
     *
     * <p>档位边界是「下限含、上限含」：0~4 / 5~7 / 8~10 / ≥11。
     * 用 {@code >=} 从高档往低档判，避免区间重叠。</p>
     *
     * <p>返回值都<b>比 4096 的整数倍少 256</b>（3840 / 7936 / 12032 / 16128），
     * 叠上 Create 手摇曲柄基础的 256 SU 之后，总应力正好是
     * <b>4096 / 8192 / 12288 / 16384</b> —— 4096 的整数倍。详见类注释。</p>
     *
     * @param blockCap 方块值上限（{@link LayerStore#cap} 的返回值，0~20）
     * @return 额外应力，单位 SU
     */
    public static int bonusSu(int blockCap) {
        if (blockCap >= 11) {
            return 16128;   // 16384 - 256
        }
        if (blockCap >= 8) {
            return 12032;   // 12288 - 256
        }
        if (blockCap >= 5) {
            return 7936;    // 8192 - 256
        }
        // 0~4：即使上限为 0 也给最低档。
        // 注意装了女仆装后上限至少是 4（女仆装自己 +4），所以这一档是常态而非边界。
        return 3840;        // 4096 - 256
    }

    /**
     * 方块值上限 → capacity 增量（{@code bonusSu / 32}）。
     *
     * @param blockCap 方块值上限
     * @return capacity 增量（叠在 Create 手摇曲柄的基础 8.0 之上）
     */
    public static float bonusCapacity(int blockCap) {
        return bonusSu(blockCap) / (float) CreateCrankBlock.ROTATION_SPEED;
    }

    /**
     * 玩家当前应得的 capacity 增量：<b>没装女仆装就是 0</b>。
     *
     * <p><b>判据（定稿）</b>：加成是否生效 = <b>是否装备女仆装</b>，
     * 与方块值余量无关 —— 方块值归零后加成仍然生效，方块值只是消耗源。</p>
     *
     * <p>所以这里只看「装没装」+「上限落哪档」，<b>不</b>看
     * {@link LayerStore#get}（当前值）。</p>
     *
     * @param player 服务端玩家（调用方保证非 null）
     * @return capacity 增量；未装备女仆装时为 {@code 0f}
     */
    public static float bonusCapacityFor(ServerPlayer player) {
        if (!ChipLoadout.equippedIds(player).contains(CreateDispatch.MAID_CHIP_ID)) {
            return 0f;
        }
        return bonusCapacity(LayerStore.cap(player, LayerKind.BLOCK));
    }
}
