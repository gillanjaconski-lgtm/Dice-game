package com.besson.dice_game.client.chip;

import java.util.Map;

import com.besson.dice_game.net.ChipLayerPayload;

import net.minecraft.client.Minecraft;

/**
 * 客户端持有的层数 / 方块值 / 印记（由 {@link ChipLayerPayload} 刷新，协议 v23 起，v38 加印记）。
 */
public final class LayerClientState {

    public static int heal;
    public static int bounty;
    /** 已累计的地块骰点余数，未装测重压力板时为 -1。 */
    public static int plateProgress = -1;
    public static int charge;
    public static int block;
    public static int blockCap;

    /** 反击层数（{@code Counters}）。★ 2026-12-04：HUD 用 stat_counter.png 显示。 */
    public static int counter;

    /** 是否处于「疾行」状态（双骰 / 迅捷挂起）。 */
    public static boolean hurry;

    /** 服务端下发的真实三围快照（随层数/Buff/装备变更实时刷新）。 */
    public static boolean hasServerStats;
    public static int playerAtk;
    public static int playerDef;
    public static int playerHp;

    /**
     * 印记层数（语义名 → 层数）。只含层数 &gt; 0 的键，服务端已经滤过一遍。
     *
     * <p>用 {@code Map} 而不是按 {@code SealDef.ALL} 展开成几个字段：印记种类会增长，
     * 展开成字段的话每加一个印记都要改本类、改包、改 HUD 三处；
     * 存 Map 则「加印记只改 {@code SealDef.ALL}」。</p>
     *
     * <p><b>不可变</b>：{@link #apply} 直接替换引用，不原地改。
     * 这样 HUD 每帧遍历时不必担心被网络线程并发修改。</p>
     */
    public static Map<String, Integer> seals = Map.of();

    private LayerClientState() {
    }

    public static void apply(ChipLayerPayload p) {
        heal = p.heal();
        bounty = p.bounty();
        plateProgress = p.plateProgress();
        charge = p.charge();
        block = p.block();
        blockCap = p.blockCap();
        counter = p.counter();
        seals = p.seals() == null ? Map.of() : p.seals();
        hurry = p.hurry();
        hasServerStats = true;
        playerAtk = Math.max(1, p.playerAtk());
        playerDef = Math.max(0, p.playerDef());
        playerHp = Math.max(1, p.playerHp());
        ChipClientState.applyServerStats(playerAtk, playerDef, playerHp);
    }

    public static void clear() {
        heal = 0;
        bounty = 0;
        plateProgress = -1;
        charge = 0;
        block = 0;
        blockCap = 0;
        counter = 0;
        seals = Map.of();
        hurry = false;
        hasServerStats = false;
        playerAtk = 0;
        playerDef = 0;
        playerHp = 0;
    }

    /** 某个语义印记的客户端层数；没有 → 0。 */
    public static int seal(String key) {
        if (key == null) {
            return 0;
        }
        Integer v = seals.get(key);
        return v == null ? 0 : Math.max(0, v);
    }

    /**
     * 方块值条是否该显示：有上限、且（未满 或 允许满时也显示）。
     *
     * <p><b>创造模式整条隐藏</b>（2026-11-16 需求）：创造模式下方块值不消耗
     * （见 {@code LayerStore#isFreeInCreative}），一个不消耗的资源没有显示意义，
     * 留着反而让玩家以为它在涨落。判定放在这里而不是 {@code LayerHud}，
     * 是为了让「显示条件」只有一个出口，将来加别的 HUD 也不会漏判。</p>
     */
    public static boolean blockBarVisible(boolean hideWhenFull) {
        if (blockCap <= 0) {
            return false;
        }
        if (isCreativePlayer()) {
            return false;
        }
        return !(hideWhenFull && block >= blockCap);
    }

    /** 当前玩家是否创造模式（取不到玩家时按「非创造」处理，保持 HUD 可见） */
    public static boolean isCreativePlayer() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.player.isCreative();
    }

    /**
     * 客户端侧的「方块值够不够」判定，语义与服务端
     * {@code LayerStore#canAfford} 一致。
     *
     * <p>创造模式下方块值不消耗，但服务端仍要求「装了方块系筹码」才放行
     * （{@code blockCap > 0}）。客户端必须用同一套判定，否则会出现
     * 「服务端允许、客户端却因为本地值是 0 而不发包」——玩家在创造模式下
     * 装了两底鞋/鞘翅却完全按不出来。</p>
     */
    public static boolean canAffordBlock(int amount) {
        if (amount <= 0) {
            return true;
        }
        if (isCreativePlayer()) {
            return blockCap > 0;
        }
        return block >= amount;
    }

    /** 退出世界时清空，避免下次进服先闪一帧旧数据 */
    public static void onLevelUnload() {
        clear();
    }

    /** 供将来做「本地预测」用；目前只返回服务端下发的值。 */
    public static int displayedBlock() {
        return Math.max(0, block);
    }

    public static Minecraft mc() {
        return Minecraft.getInstance();
    }
}
