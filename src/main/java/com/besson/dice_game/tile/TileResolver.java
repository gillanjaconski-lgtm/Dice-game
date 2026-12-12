package com.besson.dice_game.tile;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.minecraft.server.level.ServerPlayer;

/**
 * 地块判定引擎（纯逻辑，按 2026-11-01 定稿的骰点规则重写）。
 *
 * <p>规则：</p>
 * <ul>
 *   <li>骰点数字 = 点位数量；每一格都是**一个地块**（等概率，糖果格仅在玩家带「改造」时入池）</li>
 *   <li>点位先查记录表（定骰/指引/路障/强化拒止），有记录用记录，没有才现场随机</li>
 *   <li>岔路是**附着在地块上的特殊效果**：除最后一格外，每格 6% 判定；判中后该格之后的主线地块作废，
 *       改为 2 或 3 条支线，每条 {@code 骰点 - 岔路数字} 格随机地块</li>
 *   <li>保底：最终点数 &gt; 15 且前 15 格都没出现岔路时，第 16 格必定出现岔路（第 16 格本身不能是最后一格）</li>
 * </ul>
 */
public final class TileResolver {

    /** 每格的岔路判定概率 */
    public static final float CROSSROAD_CHANCE = 0.06f;
    /** 保底岔路所在点位 */
    public static final int GUARANTEE_POINT = 16;
    /** 触发保底所需的最小最终点数（必须 &gt; 15，且第 16 格之后还有格子） */
    public static final int GUARANTEE_MIN_DICE = 16;

    private TileResolver() {
    }

    /** 一格地块；{@code effect} 仅对随机地块有效 */
    public record Hit(TileType type, TileEffect effect, boolean fromCrossroad, int pass) {
    }

    public record Result(List<Hit> hits, boolean crossroad, int passes) {
    }

    /**
     * 一次岔路。
     *
     * @param at      岔路所在的点位（1 基）
     * @param options 2 或 3 条支线，每条 {@code 骰点 - at} 个地块
     */
    public record Fork(int at, List<List<TileEffect>> options) {
    }

    /** 除三个「特殊格」以外的普通地块池（特殊格概率单独配置，§135） */
    private static final java.util.List<TileEffect> COMMON = java.util.List.of(
            TileEffect.ASSAULT, TileEffect.TELEPORT, TileEffect.HASTE, TileEffect.COIN,
            TileEffect.QUESTION, TileEffect.LIGHTNING, TileEffect.CARD, TileEffect.HEAL,
            TileEffect.MONSTER);

    /**
     * 抽一个随机地块。
     *
     * <p>用户 m13863：路径上「筹码格 / 卡牌商店 / 抽奖格」各 {@code 2%}，
     * 其余地块等分剩下的概率；<b>最后一格不适用</b>（所有地块等概率）。</p>
     *
     * <p>§135 接线（2026-11-17）：技能卡的「筹码格概率 +x%」「卡牌商店概率 +x%」
     * 现在真正生效。语义与 {@code ChipShopManager#rollCost} 对「n 槽筹码概率+x%」一致：
     * <b>在基础概率上直接加 x 个百分点</b>，然后重新归一化（保证总和 100%）。</p>
     *
     * <p>归一化为什么必须做：三个特殊格的权重是「百分点」量纲（2 / 2 / 2），
     * 而普通池是「等分剩余」。加上 12 / 30 个百分点后特殊格权重总和可能逼近甚至超过 100
     * （钱辅 6 级：2+30 + 2 + 2 = 36，仍 &lt; 100，但极端配置下会越界），
     * 所以这里把四类权重当成同一个池子做一次归一化，而不是「特殊格先判、剩下给普通池」——
     * 后者在特殊格总和 &gt;= 100 时会让普通池永远抽不到。</p>
     *
     * @param player 掷骰的玩家；{@code null} 时按纯全局基础概率（无技能卡加成）
     *
     * <p>2026-11-28 实机反馈①（只在随机路径生效，定骰 / 优惠券 / 黑市强制商店不受影响）：</p>
     * <ul>
     *   <li><b>软保底</b>：筹码格 / 商店 / 抽奖格各自记「连续未出现次数」，每多 1 次权重 +15%，
     *       封顶 +150%（{@link #PITY_MAX_STACKS} 层 × {@link #PITY_STEP}）；</li>
     *   <li><b>重复抑制</b>：上次刚抽到的同类型地块权重 ×0.45，避免连续两格同一事件；</li>
     *   <li>两项倍率都乘在<b>归一化之前</b>的权重上，所以「普通池至少留 1 个百分点」等既有保底
     *       逻辑一字未改。</li>
     * </ul>
     */
    private static TileEffect pickTile(ServerPlayer player, Random rng, boolean last) {
        if (last) {
            // 用户 2026-11-17：role_06 售货员「优惠券」——骰点的最后随机地块必定为筹码格。
            // 印记存在技能卡（RoleSeals），无卡 / 无印记时 get 返回 0，天然只在持有优惠券时生效。
            if (player != null
                    && com.besson.dice_game.data.RoleSeals.get(player,
                            com.besson.dice_game.data.RoleSeals.KEY_COUPON) > 0) {
                return TileEffect.CHIP;
            }
            // role_16 黑市掌权人主动：被选中玩家「下次骰点的最终随机地块必定为商店」。
            // 标记写在其持久化 NBT（KEY_FORCE_SHOP），掷完由 TileProgress 消费一次（清零）。
            if (player != null
                    && player.getPersistentData().getInt(
                            com.besson.dice_game.data.role.BlackMarketBossAdapter.KEY_FORCE_SHOP) > 0) {
                return TileEffect.SHOP;
            }
            return TileEffect.random(rng);
        }
        com.besson.dice_game.config.Skills.ensureLoaded();
        // 基础权重（百分点）
        double chipW = Math.max(0.0D, com.besson.dice_game.config.Skills.tileChanceChip);
        double shopW = Math.max(0.0D, com.besson.dice_game.config.Skills.tileChanceCardShop);
        double lotteryW = Math.max(0.0D, com.besson.dice_game.config.Skills.tileChanceLottery);
        // 玩家技能卡加成（百分点）：chipTile / cardShop 在 Skills.totals 里是 += 累加
        chipW += com.besson.dice_game.config.Skills.chipTileBonusOf(player);
        shopW += com.besson.dice_game.config.Skills.cardShopBonusOf(player);
        // 筹码「对讲机」gen_radio：商店格出现概率 +6 个百分点（文案「+6%」）。
        // ⚠ 这是**筹码**加成，与上面两行**技能卡等级**加成是叠加关系（都写进同一个 shopW），
        // 不是互相覆盖 —— 钱辅 6 级的 cardShop 30 + 对讲机 6 = 36 个百分点（基础 2% → 38%）。
        // 取数走 ChipStats 门面而不是直接 import ChipLoadout：tile 包对 chip 包零引用，
        // 反向 import 会与 chip → tile（ChipLoadout:198）形成包级循环。
        shopW += com.besson.dice_game.chip.ChipStats.shopChanceBonus(player);

        // ★ 2026-11-28 实机反馈①：特殊地块「软保底 + 重复抑制」
        //   权重语义仍是「百分点」，在归一化之前乘倍率即可，不破坏下面的归一化与
        //   「普通池至少留 1 个百分点」的保底逻辑；定骰 / 优惠券 / 黑市强制商店
        //   都在这段之前就 return 了，优先级完全不受影响。
        chipW *= specialWeightMultiplier(player, TileEffect.CHIP);
        shopW *= specialWeightMultiplier(player, TileEffect.SHOP);
        lotteryW *= specialWeightMultiplier(player, TileEffect.LOTTERY);

        // 普通池总量 = 100 - 特殊格总和（负数截到 0，交给下面的归一化兜底）
        double commonW = Math.max(0.0D, 100.0D - chipW - shopW - lotteryW);
        double total = chipW + shopW + lotteryW + commonW;
        if (total <= 0.0D) {
            // 全部权重为 0（配置写坏）：退回纯等概率
            return TileEffect.random(rng);
        }
        // 归一化：把 4 类权重压回 [0, 100) 的一个池子
        double chipP = chipW / total * 100.0D;
        double shopP = shopW / total * 100.0D;
        double lotteryP = lotteryW / total * 100.0D;
        double commonP = 100.0D - chipP - shopP - lotteryP;
        // 普通池保底：特殊格总和 ≥100 时上面算出的 commonP 会是 0，与注释承诺的「各权重归一化」相反。
        // 把特殊格按比例压到 99，强制给普通池留 1 个百分点，保证普通地块永远抽得到。
        if (commonP < 1.0D) {
            double specialSum = chipP + shopP + lotteryP;
            double k = 99.0D / Math.max(0.0001D, specialSum);
            chipP *= k;
            shopP *= k;
            lotteryP *= k;
            commonP = 100.0D - chipP - shopP - lotteryP;
        }

        double r = rng.nextDouble() * 100.0D;
        TileEffect picked;
        if (r < chipP) {
            picked = TileEffect.CHIP;
        } else {
            r -= chipP;
            if (r < shopP) {
                picked = TileEffect.SHOP;
            } else {
                r -= shopP;
                if (r < lotteryP) {
                    picked = TileEffect.LOTTERY;
                } else {
                    // 普通池也吃重复抑制：上次刚抽到的那个类型权重 ×0.45
                    picked = pickCommon(player, rng);
                }
            }
        }
        // 记录本次抽到了什么：下一次掷骰的软保底 / 重复抑制读的就是这里
        recordPick(player, picked);
        return picked;
    }

    // ------------------------------------------------------------------
    // ★ 2026-11-28 实机反馈①：地块软保底 + 重复抑制
    // ------------------------------------------------------------------

    /** persistentData 里「某特殊地块连续未出现次数」的键前缀。 */
    private static final String KEY_MISS_PREFIX = "dice_game_tile_miss_";
    /** persistentData 里「上次抽到的地块类型」（存稳定 id，不存 ordinal）。 */
    public static final String KEY_LAST_TILE = "dice_game_tile_last";

    /** 软保底步长：每连续未出现 1 次，权重 +15%。 */
    public static final double PITY_STEP = 0.15D;
    /** 软保底封顶层数：10 层 = +150%，即最多 2.5 倍权重。 */
    public static final int PITY_MAX_STACKS = 10;
    /** 重复抑制：上次刚抽到的同类型地块权重 ×0.45。 */
    public static final double REPEAT_FACTOR = 0.45D;

    /** 参与软保底 / 重复抑制的三类「特殊地块」。 */
    private static final java.util.List<TileEffect> PITY_TYPES =
            java.util.List.of(TileEffect.CHIP, TileEffect.SHOP, TileEffect.LOTTERY);

    /** 某特殊地块已经连续多少次没出现（没有记录 = 0）。 */
    public static int missCount(ServerPlayer player, TileEffect effect) {
        if (player == null || effect == null) {
            return 0;
        }
        return Math.max(0, player.getPersistentData().getInt(KEY_MISS_PREFIX + effect.id()));
    }

    /** 上次抽到的地块类型；没有记录返回 {@code null}。 */
    public static TileEffect lastTile(ServerPlayer player) {
        if (player == null) {
            return null;
        }
        String id = player.getPersistentData().getString(KEY_LAST_TILE);
        return id == null || id.isEmpty() ? null : TileEffect.byId(id);
    }

    /**
     * 特殊地块的权重倍率 = 软保底 × 重复抑制。
     *
     * <p>无玩家（{@code player == null}，纯全局概率路径）时恒为 1.0，行为与改造前完全一致。</p>
     */
    public static double specialWeightMultiplier(ServerPlayer player, TileEffect effect) {
        if (player == null || effect == null) {
            return 1.0D;
        }
        int misses = Math.min(PITY_MAX_STACKS, missCount(player, effect));
        double pity = 1.0D + PITY_STEP * misses;
        double repeat = lastTile(player) == effect ? REPEAT_FACTOR : 1.0D;
        return pity * repeat;
    }

    /** 普通池的加权抽取：只有「上次刚抽到的那个类型」被压到 {@link #REPEAT_FACTOR} 权重。 */
    private static TileEffect pickCommon(ServerPlayer player, Random rng) {
        TileEffect last = lastTile(player);
        double total = 0.0D;
        double[] weights = new double[COMMON.size()];
        for (int i = 0; i < weights.length; i++) {
            weights[i] = COMMON.get(i) == last ? REPEAT_FACTOR : 1.0D;
            total += weights[i];
        }
        if (total <= 0.0D) {
            return COMMON.get(rng.nextInt(COMMON.size()));
        }
        double r = rng.nextDouble() * total;
        for (int i = 0; i < weights.length; i++) {
            r -= weights[i];
            if (r <= 0.0D) {
                return COMMON.get(i);
            }
        }
        return COMMON.get(COMMON.size() - 1);
    }

    /** 记录本次抽取：特殊地块出现的清零、没出现的 +1（封顶），并写下「上次类型」。 */
    public static void recordPick(ServerPlayer player, TileEffect picked) {
        if (player == null || picked == null) {
            return;
        }
        net.minecraft.nbt.CompoundTag tag = player.getPersistentData();
        for (TileEffect e : PITY_TYPES) {
            if (e == picked) {
                tag.putInt(KEY_MISS_PREFIX + e.id(), 0);
            } else {
                int cur = Math.max(0, tag.getInt(KEY_MISS_PREFIX + e.id()));
                tag.putInt(KEY_MISS_PREFIX + e.id(), Math.min(PITY_MAX_STACKS, cur + 1));
            }
        }
        tag.putString(KEY_LAST_TILE, picked.id());
    }

    /** 一次骰点的完整路径：主线地块 + 可能的岔路 */
    public record Path(Result result, Fork fork) {
    }

    /**
     * 按骰点数字生成一条路径。
     *
     * @param player     掷骰的玩家（用于读取记录表）
     * @param dice       最终点数（已含加急加快、技能等加成）
     * @param rng        随机源
     */
    public static Path build(ServerPlayer player, int dice, Random rng) {
        int points = Math.max(1, Math.min(DiceMods.TABLE_MAX_POINT, dice));
        List<Hit> hits = new ArrayList<>(points);
        Fork fork = null;
        for (int i = 1; i <= points; i++) {
            TileEffect effect = DiceMods.tableEffect(player, i);
            if (effect == null) {
                effect = pickTile(player, rng, i >= points);
            }
            hits.add(new Hit(TileType.RANDOM, effect, false, 0));
            if (i >= points) {
                // 最后一格不判岔路
                break;
            }
            boolean guarantee = points > GUARANTEE_POINT && i == GUARANTEE_POINT;
            boolean rolled = rng.nextFloat() < CROSSROAD_CHANCE;
            if (guarantee || rolled) {
                int count = rng.nextBoolean() ? 2 : 3;
                int width = Math.max(1, points - i);
                // 支线第 k 格对应主线点位 (i + 1 + k)。
                // ⚠ 必须和主线一样先查记录表（定骰 = 遥控骰子 / 命运的指引 / 路障写进去的
                // 「点位 → 地块」），否则定骰确定的地块会被支线的现场随机生成整条覆盖掉：
                // 岔路发生时主线一格都不执行（TileProgress 把执行权全部交给支线），玩家看到的
                // 落点就是支线最后一格 —— 于是「每个岔路口的终点都不是定骰确定的地块」。
                // 记录表按点位索引，所以每条支线在同一位置会给出同一个记录地块（正确：
                // 「第 N 点 = 该地块」与走哪条支线无关）。
                // 最后一格用 last=true 走主线同一套「最终随机地块」规则（优惠券→筹码格、
                // 黑市掌权人→商店格），否则这两条规则在出岔路时永远不会生效。
                List<List<TileEffect>> options = new ArrayList<>(count);
                for (int o = 0; o < count; o++) {
                    List<TileEffect> tiles = new ArrayList<>(width);
                    for (int k = 0; k < width; k++) {
                        int point = i + 1 + k;
                        boolean branchLast = k == width - 1;
                        TileEffect branchEffect = DiceMods.tableEffect(player, point);
                        if (branchEffect == null) {
                            branchEffect = pickTile(player, rng, branchLast);
                        }
                        tiles.add(branchEffect);
                    }
                    options.add(tiles);
                }
                fork = new Fork(i, options);
                break;
            }
        }
        int passes = fork == null ? 0 : fork.options().size();
        return new Path(new Result(hits, fork != null, passes), fork);
    }
}
