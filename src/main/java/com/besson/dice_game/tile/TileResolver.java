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
     * 中途特殊格按配置的基础概率与技能/筹码加成抽取；末格默认等概率（强指定结果优先）。
     * 全部地块统一仅对「与上次触发相同的同一种地块」按 {@link #REPEAT_FACTOR} 降权，无未命中累加保底。
     */
    private static TileEffect pickTile(ServerPlayer player, Random rng, boolean last, History history) {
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
            TileEffect rolled = TileEffect.random(rng);
            if (rolled == history.last && rng.nextDouble() >= REPEAT_FACTOR) {
                return pickOtherThan(history.last, rng);
            }
            return rolled;
        }
        com.besson.dice_game.config.Skills.ensureLoaded();
        // 基础权重（百分点）+ 角色/筹码固定百分点加成
        double chipW = Math.max(0.0D, com.besson.dice_game.config.Skills.tileChanceChip);
        double shopW = Math.max(0.0D, com.besson.dice_game.config.Skills.tileChanceCardShop);
        double lotteryW = Math.max(0.0D, com.besson.dice_game.config.Skills.tileChanceLottery);
        chipW += com.besson.dice_game.config.Skills.chipTileBonusOf(player);
        shopW += com.besson.dice_game.config.Skills.cardShopBonusOf(player);
        shopW += com.besson.dice_game.chip.ChipStats.shopChanceBonus(player);

        if (history.last == TileEffect.CHIP) {
            chipW *= REPEAT_FACTOR;
        } else if (history.last == TileEffect.SHOP) {
            shopW *= REPEAT_FACTOR;
        } else if (history.last == TileEffect.LOTTERY) {
            lotteryW *= REPEAT_FACTOR;
        }

        // 极端配置也为普通池保留至少 1 个百分点。
        double scale = Math.max(1.0D, (chipW + shopW + lotteryW) / 99.0D);
        double r = rng.nextDouble() * 100.0D * scale;
        if (r < chipW) return TileEffect.CHIP;
        if (r < chipW + shopW) return TileEffect.SHOP;
        if (r < chipW + shopW + lotteryW) return TileEffect.LOTTERY;
        return pickCommon(history.last, rng);
    }

    /** 从除 {@code excluded} 以外的全部地块中等概率重抽一格。 */
    private static TileEffect pickOtherThan(TileEffect excluded, Random rng) {
        TileEffect[] all = TileEffect.all();
        if (excluded == null || all.length <= 1) {
            return TileEffect.random(rng);
        }
        int pick = rng.nextInt(all.length - 1);
        for (TileEffect candidate : all) {
            if (candidate == excluded) {
                continue;
            }
            if (pick-- == 0) {
                return candidate;
            }
        }
        return all[0] == excluded ? all[1] : all[0];
    }

    // ------------------------------------------------------------------
    // 地块重复抑制：全部地块统一仅同种地块下次触发概率降低
    // ------------------------------------------------------------------

    /** persistentData 里「上次抽到的地块类型」（存稳定 id，不存 ordinal）。 */
    public static final String KEY_LAST_TILE = "dice_game_tile_last";

    /** 连续触发同一种地块时的权重倍率。 */
    public static final double REPEAT_FACTOR = 0.45D;

    /** 上次抽到的地块类型；没有记录返回 {@code null}。 */
    public static TileEffect lastTile(ServerPlayer player) {
        if (player == null) {
            return null;
        }
        String id = player.getPersistentData().getString(KEY_LAST_TILE);
        return id == null || id.isEmpty() ? null : TileEffect.byId(id);
    }

    /** 每条候选路线独立推演。预览、未选择的支线、路障截掉的部分都不写入存档。 */
    private static final class History {
        private TileEffect last;

        History(ServerPlayer player) {
            last = lastTile(player);
        }

        void advance(TileEffect picked) {
            if (picked != null) {
                last = picked;
            }
        }
    }

    /** 当前指定地块的同地块重复抑制倍率（同上次地块返回 {@link #REPEAT_FACTOR}，否则返回 {@code 1.0D}）。 */
    public static double specialWeightMultiplier(ServerPlayer player, TileEffect effect) {
        if (player != null && effect != null && lastTile(player) == effect) {
            return REPEAT_FACTOR;
        }
        return 1.0D;
    }

    /** 普通池的加权抽取：只有「上次刚抽到的那个类型」被压到 {@link #REPEAT_FACTOR} 权重。 */
    private static TileEffect pickCommon(TileEffect last, Random rng) {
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

    /** 仅提交最终走过的路线，记录最后一个地块。 */
    static void recordPath(ServerPlayer player, List<TileEffect> route) {
        if (player == null || route == null || route.isEmpty()) return;
        History history = new History(player);
        route.forEach(history::advance);
        if (history.last != null) {
            player.getPersistentData().putString(KEY_LAST_TILE, history.last.id());
        }
    }

    public static void recordPick(ServerPlayer player, TileEffect picked) {
        if (picked != null) recordPath(player, List.of(picked));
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
        History history = new History(player);
        for (int i = 1; i <= points; i++) {
            TileEffect effect = DiceMods.tableEffect(player, i);
            if (effect == null) {
                effect = pickTile(player, rng, i >= points, history);
            }
            history.advance(effect);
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
                    History branch = new History(player);
                    List<TileEffect> tiles = new ArrayList<>(width);
                    for (int k = 0; k < width; k++) {
                        int point = i + 1 + k;
                        boolean branchLast = k == width - 1;
                        TileEffect branchEffect = DiceMods.tableEffect(player, point);
                        if (branchEffect == null) {
                            branchEffect = pickTile(player, rng, branchLast, branch);
                        }
                        branch.advance(branchEffect);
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
