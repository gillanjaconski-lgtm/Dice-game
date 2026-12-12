package com.besson.dice_game.tile;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * 地块效果（随机地块的具体内容）。
 *
 * <p>目前只有部分实装，未实装的仅参与显示与判定。</p>
 *
 * <h2>★ 稳定 id（2026-11-17 · P0-1）</h2>
 *
 * <p>每个地块带一个<b>与声明顺序无关</b>的字符串 id（{@link #id()}），网络协议与客户端反解
 * 一律走 id，<b>禁止再用 {@link Enum#ordinal()}</b>。</p>
 *
 * <p><b>为什么</b>：改造前协议里传的是 {@code ordinal()}，也就是枚举的<b>声明下标</b>。
 * 只要有人往中间插一个值、或者调换两行的顺序，同一个数字就指向另一个地块 ——
 * 服务端说「商店」、客户端画成「雷电格」，而且<b>编译期毫无警告</b>。这是全项目唯一
 * 「改一行枚举声明就能把线上客户端搞坏」的地方（见
 * {@code 开发日志/扩展性审查与重构方案.md} §2.5）。</p>
 *
 * <p><b>id 的取值</b>：直接取枚举名的 {@code toLowerCase(Locale.ROOT)}，
 * 例如 {@code ASSAULT → "assault"}。这样做的好处是<b>零迁移</b>：
 * 客户端贴图路径本来就叫 {@code textures/gui/tile/assault.png}，
 * 既有的 NBT（{@code DiceMods} / {@code TileProgress} 都存
 * {@code name()}）也全部继续有效。</p>
 *
 * <p><b>纪律</b>：{@code id} 一经发布<b>永不修改</b>，即使将来重命名枚举常量，
 * 也必须显式把旧 id 传进构造器保留下来。声明顺序可以随便调整。</p>
 */
public enum TileEffect {

    ASSAULT("突袭格", true, "assault"),
    TELEPORT("传送格", true, "teleport"),
    SHOP("商店", true, "shop"),
    HASTE("疾行", true, "haste"),
    COIN("星币格", true, "coin"),
    QUESTION("问号格", true, "question"),
    LIGHTNING("雷电格", true, "lightning"),
    CARD("卡牌格", true, "card"),
    LOTTERY("抽奖格", true, "lottery"),
    HEAL("治疗格", true, "heal"),
    MONSTER("怪物格", true, "monster"),
    CHIP("筹码格", true, "chip");

    private final String label;
    private final boolean implemented;

    /** 协议 / 存档 / 贴图共用的稳定 id，见类注释。 */
    private final String id;

    TileEffect(String label, boolean implemented, String id) {
        this.label = label;
        this.implemented = implemented;
        this.id = id;
    }

    public String label() {
        return label;
    }

    public boolean implemented() {
        return implemented;
    }

    /**
     * 稳定 id（小写，如 {@code "assault"}）。
     *
     * <p>网络协议、NBT、贴图路径都认它。<b>不要</b>用 {@code ordinal()} 代替。</p>
     */
    public String id() {
        return id;
    }

    /** 图标贴图路径（相对 {@code textures/} 的完整路径）。 */
    public String iconPath() {
        return "gui/tile/" + id + ".png";
    }

    // ------------------------------------------------------------------
    // 查表
    // ------------------------------------------------------------------

    /**
     * 缓存的 {@link #values()} 结果。
     *
     * <p>{@code values()} 每次调用都会 {@code clone()} 一个新数组（实测 5.13 ns/次），
     * 而 {@link #random(Random)} 一次骰点要调 20–60 次。缓存之后省掉全部数组分配。</p>
     */
    private static final TileEffect[] ALL = values();

    /** {@code id → 地块}。协议反序列化、{@link #byId(String)} 走这张表。 */
    private static final Map<String, TileEffect> BY_ID = new HashMap<>(32);

    static {
        for (TileEffect e : ALL) {
            BY_ID.put(e.id, e);
        }
    }

    /**
     * 按稳定 id 查找地块（<b>协议反序列化的唯一入口</b>）。
     *
     * <p>容错：{@code null} / 空串 / 未知 id 一律返回 {@code null}，<b>不抛异常</b>——
     * 网络数据永远可能来自版本不一致的对端，让一个坏字段炸掉整包处理是更糟的选择。</p>
     *
     * @param id 稳定 id，大小写不敏感（内部按小写匹配）
     * @return 地块；找不到返回 {@code null}
     */
    public static TileEffect byId(String id) {
        if (id == null) {
            return null;
        }
        String key = id.trim().toLowerCase(Locale.ROOT);
        if (key.isEmpty()) {
            return null;
        }
        TileEffect direct = BY_ID.get(key);
        if (direct != null) {
            return direct;
        }
        // 兼容层：旧数据可能写的是枚举名（如 "SHOP"）。小写化之后仍然查不到才放弃。
        for (TileEffect e : ALL) {
            if (e.name().equalsIgnoreCase(key)) {
                return e;
            }
        }
        return null;
    }

    /** 全部地块（缓存数组，<b>不要修改</b>）。替代热路径上的 {@link #values()}。 */
    public static TileEffect[] all() {
        return ALL;
    }

    /** 等概率抽取一个地块 */
    public static TileEffect random(Random rng) {
        return ALL[rng.nextInt(ALL.length)];
    }
}
