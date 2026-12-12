package com.besson.dice_game.chip;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;

/**
 * 筹码相关数值（疗愈层数 / 金币）。
 *
 * <p>疗愈层数暂存玩家 {@code persistentData}，等对应筹码效果实装后再迁移到统一的数据组件。
 */
public final class ChipStats {

    public static final String KEY_HEAL_LAYERS = "dice_game_heal_layers";
    // 赏金层数已迁到会话级存储（chip.layer.BountySessionStore）：旧的 KEY_BOUNTY_LAYERS 与
    // bountyLayers / setBountyLayers / addBountyLayers 写的是和 LayerStore 同一个 NBT 键、
    // 语义却不同（绝对值 vs 增量段），零调用方，已整套删除以免再被误用。
    public static final int MAX_LAYERS = 999;

    private ChipStats() {
    }

    private static CompoundTag data(ServerPlayer player) {
        return player.getPersistentData();
    }

    public static int healLayers(ServerPlayer player) {
        return Math.max(0, data(player).getInt(KEY_HEAL_LAYERS));
    }

    public static void setHealLayers(ServerPlayer player, int value) {
        data(player).putInt(KEY_HEAL_LAYERS, Math.max(0, Math.min(MAX_LAYERS, value)));
    }

    public static void addHealLayers(ServerPlayer player, int delta) {
        setHealLayers(player, healLayers(player) + delta);
    }

    /** 当前金币数（仓库在 data.Coins）。 */
    public static int coins(ServerPlayer player) {
        return com.besson.dice_game.data.Coins.get(player);
    }

    /**
     * 「对讲机」{@code gen_radio} 的商店格概率加成（<b>百分点</b>，不是倍数）。
     *
     * <p>文案（素材\遗物对应效果.txt:48 / 筹码核对清单 #22）：
     * 「使用效果牌后获得1随机卡牌，<b>商店格出现概率+6%</b>」。</p>
     *
     * <p><b>语义与消费方</b>：与 {@code Skills.chipTileBonusOf} / {@code Skills.cardShopBonusOf}
     * 完全同构 —— 在基础概率（{@code Skills.tileChanceCardShop}，默认 2%）之上
     * <b>直接加 6 个百分点</b>，由 {@code tile.TileResolver#pickTile} 统一归一化。
     * 所以技能卡的 cardShop 加成与筹码的 gen_radio 加成是<b>叠加</b>关系
     * （两者都写进同一个 {@code shopW}），不是互相覆盖。</p>
     *
     * <p><b>为什么放在这里而不是让 {@code TileResolver} 直接读 {@code ChipLoadout}</b>：
     * {@code tile} 包目前对 {@code chip} 包零引用，而 {@code chip} 包已经引用 {@code tile}
     * （{@code ChipLoadout:198} → {@code TileEffects.give}）。让 {@code tile} 反向 import
     * {@code chip} 会形成包级循环依赖。本项目既有做法就是「{@code tile} 通过
     * {@code config.Skills} 这类无反向依赖的门面取数」，本方法沿用同一套写法。</p>
     *
     * @param player 掷骰的玩家；{@code null} 或未装该筹码时返回 0
     */
    public static double shopChanceBonus(ServerPlayer player) {
        if (player == null) {
            return 0.0D;
        }
        return ChipLoadout.equippedIds(player).contains("gen_radio") ? RADIO_SHOP_BONUS : 0.0D;
    }

    /** 对讲机的商店格概率加成（百分点）。文案「+6%」= 加 6 个百分点。 */
    public static final double RADIO_SHOP_BONUS = 6.0D;
}
