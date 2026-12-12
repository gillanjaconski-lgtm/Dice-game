package com.besson.dice_game.tile;

import net.minecraft.world.entity.player.Player;

/**
 * 骰点判定链上的临时状态：路障 / 强化拒止 / 遥控骰子 / 命运的指引。
 *
 * <p>规则（企划 134-139、157、163 行）：</p>
 * <ul>
 *   <li><b>路障</b>：使用者选一个地块效果，被放置者获得 1~30 的「剩余点数」；
 *       之后每次投骰按骰点等量扣减，归零那一次该地块效果必定出现在判定结果里；</li>
 *   <li><b>遥控骰子</b>：押一个 1~6 的点数，下次骰点固定为该点数，并必定触发对应地块
 *       （那一次跳过 1~5 项目判定）；</li>
 *   <li>两者同时存在且路障会在这次归零时，<b>路障优先</b>，遥控骰子的地块被路障地块替换；</li>
 *   <li><b>强化拒止</b>：同路障，额外「触发后下一次骰点点数 +2」。</li>
 * </ul>
 *
 * <p>全部存在玩家的 {@code persistentData} 里：跨维度、下线重连都还在，也不需要额外清扫。</p>
 */
public final class DiceMods {

    private static final String KEY_BARRIER_LEFT = "dice_game_barrier_left";
    private static final String KEY_BARRIER_EFFECT = "dice_game_barrier_effect";
    private static final String KEY_BARRIER_BOOST = "dice_game_barrier_boost";
    private static final String KEY_REMOTE_VALUE = "dice_game_remote_value";
    private static final String KEY_REMOTE_EFFECT = "dice_game_remote_effect";
    private static final String KEY_ROLL_BONUS = "dice_game_roll_bonus";
    private static final String KEY_POINT_TABLE = "dice_game_point_table";

    /** 记录表「只服务于下一次骰点」的标记（见 {@link #markTablePending}） */
    private static final String KEY_TABLE_PENDING = "dice_game_point_table_pending";

    /** 点数→地块 记录表支持的编号上限（路障是 1~30） */
    public static final int TABLE_MAX_POINT = 30;

    /** 路障剩余点数范围（企划：1~30 随机抽一个数字） */
    public static final int BARRIER_MIN = 1;
    public static final int BARRIER_MAX = 30;

    /** 遥控骰子可选点数（企划：1~6） */
    public static final int REMOTE_MIN = 1;
    public static final int REMOTE_MAX = 6;
    /** 扩展定骰上限（巨力怪神主动技能 1~7 点定骰兼容） */
    public static final int REMOTE_MAX_EXTENDED = 7;

    /**
     * 玩家使用「定向骰点 / 星愿之力」时的点数上限，统一固定为 {@link #REMOTE_MAX}（6）。
     */
    public static int remoteMaxFor(Player p) {
        return REMOTE_MAX;
    }

    /** 强化拒止触发后给下一次骰点的加成 */
    public static final int BOOST_BONUS = 2;

    private DiceMods() {
    }

    // ------------------------------------------------------------------ 路障 / 强化拒止

    /** 一个路障点：{@code left} 是「还有几步到达」，{@code effect} 是到达时要触发的地块 */
    public record Spot(int left, TileEffect effect, boolean boost) {
    }

    private static final String KEY_BARRIERS = "dice_game_barriers";

    /** 全部路障点（按 left 升序；多个路障可以并存，先归零者生效） */
    public static java.util.List<Spot> barriers(Player p) {
        String raw = p.getPersistentData().getString(KEY_BARRIERS);
        if (raw.isEmpty()) {
            return java.util.List.of();
        }
        java.util.List<Spot> list = new java.util.ArrayList<>();
        for (String part : raw.split(";")) {
            if (part.isEmpty()) {
                continue;
            }
            String[] f = part.split(",");
            if (f.length < 3) {
                continue;
            }
            try {
                int left = Integer.parseInt(f[0]);
                TileEffect effect = TileEffect.valueOf(f[1]);
                list.add(new Spot(left, effect, "1".equals(f[2])));
            } catch (IllegalArgumentException ignored) {
                // 旧数据 / 改名后的失效项，直接跳过
            }
        }
        list.sort(java.util.Comparator.comparingInt(Spot::left));
        return list;
    }

    public static void storeBarriers(Player p, java.util.List<Spot> list) {
        var data = p.getPersistentData();
        if (list.isEmpty()) {
            data.remove(KEY_BARRIERS);
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (Spot s : list) {
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(s.left()).append(',').append(s.effect().name()).append(',').append(s.boost() ? '1' : '0');
        }
        data.putString(KEY_BARRIERS, sb.toString());
    }

    /**
     * 放一个路障点（玩家已选好地块、牌已消耗）。
     *
     * <p>同一数字点位只认第一张路障：这个点位已经被别的路障或别的不同地块记录占用时返回 false，
     * 调用方按「这张牌白用」处理。</p>
     */
    public static boolean addBarrier(Player p, TileEffect effect, int left, boolean boost) {
        if (left < BARRIER_MIN || left > BARRIER_MAX) {
            return false;
        }
        for (Spot s : barriers(p)) {
            if (s.left() == left) {
                return false;
            }
        }
        TileEffect recorded = tableEffect(p, left);
        if (recorded != null && recorded != effect) {
            return false;
        }
        java.util.List<Spot> list = new java.util.ArrayList<>(barriers(p));
        list.add(new Spot(left, effect, boost));
        storeBarriers(p, list);
        recordPoint(p, left, effect);
        return true;
    }

    /** 路障随机数字里可用的点位：排除「已被记录成别的地块」的数字 */
    public static java.util.List<Integer> freeBarrierPoints(Player p, TileEffect effect) {
        java.util.List<Integer> ok = new java.util.ArrayList<>();
        for (int i = BARRIER_MIN; i <= BARRIER_MAX; i++) {
            TileEffect recorded = tableEffect(p, i);
            if (recorded == null || recorded == effect) {
                ok.add(i);
            }
        }
        return ok;
    }

    public static void clearBarriers(Player p) {
        p.getPersistentData().remove(KEY_BARRIERS);
    }

    /** 旧接口保留：设置单个路障（等于先清空再放一个） */
    public static void setBarrier(Player p, TileEffect effect, int left, boolean boost) {
        clearBarriers(p);
        addBarrier(p, effect, left, boost);
    }

    /** 最近的那个路障点（没有则 null） */
    public static Spot nearestBarrier(Player p) {
        java.util.List<Spot> list = barriers(p);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 只摘掉某一个路障点（其余保留） */
    public static void removeBarrier(Player p, Spot spot) {
        if (spot == null) {
            return;
        }
        java.util.List<Spot> list = new java.util.ArrayList<>(barriers(p));
        list.removeIf(s -> s.left() == spot.left() && s.effect() == spot.effect());
        storeBarriers(p, list);
    }

    public static void clearBarrier(Player p) {
        clearBarriers(p);
    }

    // ------------------------------------------------------------------ 遥控骰子

    public static void setRemote(Player p, int value, TileEffect effect) {
        var data = p.getPersistentData();
        data.putInt(KEY_REMOTE_VALUE, value);
        data.putString(KEY_REMOTE_EFFECT, effect == null ? "" : effect.name());
    }

    public static boolean hasRemote(Player p) {
        return p.getPersistentData().getInt(KEY_REMOTE_VALUE) > 0;
    }

    public static int remoteValue(Player p) {
        int v = p.getPersistentData().getInt(KEY_REMOTE_VALUE);
        // 兼容巨力怪神主动技能写入的 1~7 点定骰（普通定向骰点/星愿之力入口仍由 remoteMaxFor 限制为 6）。
        return v < REMOTE_MIN || v > REMOTE_MAX_EXTENDED ? 0 : v;
    }

    public static TileEffect remoteEffect(Player p) {
        return effectOf(p, KEY_REMOTE_EFFECT);
    }

    public static void clearRemote(Player p) {
        var data = p.getPersistentData();
        data.remove(KEY_REMOTE_VALUE);
        data.remove(KEY_REMOTE_EFFECT);
    }

    // ------------------------------------------------------------------ 点数加成

    /** 给「下一次骰点」加 n 点（可叠加，兑现后清空） */
    public static void addRollBonus(Player p, int n) {
        var data = p.getPersistentData();
        data.putInt(KEY_ROLL_BONUS, data.getInt(KEY_ROLL_BONUS) + n);
    }

    /** 取出并清空点数加成 */
    public static int consumeRollBonus(Player p) {
        var data = p.getPersistentData();
        int bonus = data.getInt(KEY_ROLL_BONUS);
        data.remove(KEY_ROLL_BONUS);
        return Math.max(0, bonus);
    }

    /** 加急加快：掷双骰时是否补一次迅捷 II */
    private static final String KEY_HURRY = "dice_game_hurry_pending";

    /**
     * 加急加快的「迅捷 II」挂起标记。
     *
     * <p>玩家第 2 条要求：迅捷 II 的触发点是「骰两枚骰子时」，而不是用牌当下——
     * 所以这里只记一笔，等 {@code DiceItem} 真的掷双骰时再取出来加效果。</p>
     */
    public static void setHurryPending(Player p, boolean pending) {
        p.getPersistentData().putBoolean(KEY_HURRY, pending);
    }

    /** 查询是否挂起了「疾行」迅捷 II 标记（不消费） */
    public static boolean isHurryPending(Player p) {
        return p.getPersistentData().getBoolean(KEY_HURRY);
    }

    /** 取出并清空迅捷挂起标记 */
    public static boolean consumeHurryPending(Player p) {
        var data = p.getPersistentData();
        boolean pending = data.getBoolean(KEY_HURRY);
        data.remove(KEY_HURRY);
        return pending;
    }

    // ------------------------------------------------------------------ 点数→地块 记录表

    /**
     * 保存 6 项记录（遥控骰子 / 命运的指引 打开界面时写入）。
     *
     * <p>这份记录<b>不随取消而失效</b>：玩家只要打开过界面，1~6 点对应的地块就固定下来，
     * 之后自然骰点也会按它出地块。</p>
     *
     * @param six 下标 0..5 对应点数 1..6；null 项表示该点没有记录
     */
    public static void saveTable(Player p, java.util.List<TileEffect> six) {
        java.util.Map<Integer, TileEffect> table = table(p);
        // 兼容巨力怪神主动技能传入的 7 项映射（普通定骰传入 6 项则只写 6 项）。
        int n = Math.min(REMOTE_MAX_EXTENDED, six == null ? 0 : six.size());
        for (int i = 0; i < n; i++) {
            TileEffect e = six.get(i);
            if (e == null) {
                table.remove(i + 1);
            } else {
                table.put(i + 1, e);
            }
        }
        storeTable(p, table);
    }

    /** 记录单个点数（路障归零那个点、或选择时就把自己的地块写进表） */
    public static void recordPoint(Player p, int point, TileEffect effect) {
        if (point < 1 || point > TABLE_MAX_POINT || effect == null) {
            return;
        }
        java.util.Map<Integer, TileEffect> table = table(p);
        table.put(point, effect);
        storeTable(p, table);
    }

    /** 删掉某个点数的记录（路障触发 / 记录点搬家时用） */
    public static void removePoint(Player p, int point) {
        java.util.Map<Integer, TileEffect> table = table(p);
        if (table.remove(point) != null) {
            storeTable(p, table);
        }
    }

    /** 某个点数记录的地块；没有记录返回 null */
    public static TileEffect tableEffect(Player p, int point) {
        if (point < 1 || point > TABLE_MAX_POINT) {
            return null;
        }
        return table(p).get(point);
    }

    /** 是否已有该点数的记录 */
    public static boolean hasPoint(Player p, int point) {
        return tableEffect(p, point) != null;
    }

    /** 当前记录表（只读副本，写操作请用 {@link #recordPoint}/{@link #saveTable}） */
    public static java.util.Map<Integer, TileEffect> table(Player p) {
        java.util.Map<Integer, TileEffect> map = new java.util.HashMap<>();
        String raw = p.getPersistentData().getString(KEY_POINT_TABLE);
        if (raw == null || raw.isEmpty()) {
            return map;
        }
        for (String part : raw.split(",")) {
            int colon = part.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            try {
                int point = Integer.parseInt(part.substring(0, colon));
                TileEffect effect = TileEffect.valueOf(part.substring(colon + 1));
                if (point >= 1 && point <= TABLE_MAX_POINT) {
                    map.put(point, effect);
                }
            } catch (IllegalArgumentException e) {
                // 存档里手改坏了的项（数字不是数字、地块名不认识）直接跳过
            }
        }
        return map;
    }

    public static void clearTable(Player p) {
        p.getPersistentData().remove(KEY_POINT_TABLE);
    }

    /**
     * 骰点结算：按骰点数字消耗记录表的**前 count 条**，剩下的整体前移。
     *
     * <p>例：记录表是 1–6（定骰写入），骰点 3 → 丢掉 1/2/3，原 4/5/6 变成新的 1/2/3。
     * 保底/岔路作废的格也算消耗；保障点停留只消耗到它那一格为止，后面的记录继续保留。</p>
     */
    public static void consumeTable(Player p, int count) {
        if (count <= 0) {
            return;
        }
        java.util.Map<Integer, TileEffect> table = table(p);
        if (table.isEmpty()) {
            p.getPersistentData().putBoolean(KEY_TABLE_PENDING, false);
            return;
        }
        java.util.Map<Integer, TileEffect> shifted = new java.util.TreeMap<>();
        for (java.util.Map.Entry<Integer, TileEffect> e : table.entrySet()) {
            int point = e.getKey() - count;
            if (point >= 1) {
                shifted.put(point, e.getValue());
            }
        }
        p.getPersistentData().putBoolean(KEY_TABLE_PENDING, false);
        storeTable(p, shifted);
    }

    /**
     * 标记「这份记录只服务于下一次骰点」，骰点结算后由 {@link #consumeTableIfPending} 清掉。
     *
     * <p>遥控骰子 / 命运的指引打开界面时调这里：取消用牌也仍然留给下一次骰点，
     * 但只吃一次，用完即清。</p>
     */
    public static void markTablePending(Player p) {
        p.getPersistentData().putBoolean(KEY_TABLE_PENDING, true);
    }

    /**
     * 骰点结算后调用：如果记录被标记过「只用一次」，清空记录表并撤掉标记。
     *
     * <p>路障的点位状态（{@code barrierLeft}/{@code barrierEffect}）是独立存的，
     * 不受这里影响，只是「哪些点已被占用」的记录会一起清掉。</p>
     */
    public static void consumeTableIfPending(Player p) {
        var data = p.getPersistentData();
        if (!data.getBoolean(KEY_TABLE_PENDING)) {
            return;
        }
        data.putBoolean(KEY_TABLE_PENDING, false);
        data.remove(KEY_POINT_TABLE);
    }

    private static void storeTable(Player p, java.util.Map<Integer, TileEffect> table) {
        if (table.isEmpty()) {
            p.getPersistentData().remove(KEY_POINT_TABLE);
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<Integer, TileEffect> e : new java.util.TreeMap<>(table).entrySet()) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(e.getKey()).append(':').append(e.getValue().name());
        }
        p.getPersistentData().putString(KEY_POINT_TABLE, sb.toString());
    }


    private static TileEffect effectOf(Player p, String key) {
        String name = p.getPersistentData().getString(key);
        if (name == null || name.isEmpty()) {
            return null;
        }
        try {
            return TileEffect.valueOf(name);
        } catch (IllegalArgumentException e) {
            // 存档里的旧名字、或者玩家手改 NBT：当成没设置
            return null;
        }
    }
}
