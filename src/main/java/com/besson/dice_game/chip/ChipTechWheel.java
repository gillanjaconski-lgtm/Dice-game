package com.besson.dice_game.chip;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.stats.Stats;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * 「发电跑轮」筹码（{@code tech_wheel}）的<b>疾跑里程 → 电量</b>部分。
 *
 * <p>文案（素材\遗物对应效果.txt / 筹码核对清单 #50）：
 * 「每累计6骰点<b>或奔跑60米</b>获得1电量。电量高于6时移动速度+0.01」。</p>
 *
 * <p>其中「6 骰点」早已实装在 {@code ChipAbilities} 的 {@code S1_DICE} 阶段
 * （走 {@code ChipCounters.addAndFold(..., "dice_charge", 6)}），本类只补
 * <b>「奔跑 60 米」</b>这条路径。移速部分见 {@code ChipPassives#refreshTechWheel}
 * （本类<b>不碰</b>移速，阈值语义也不同：移速是 {@code charge > 6}，严格大于）。</p>
 *
 * <h2>为什么改用原版统计，而不是自己算位移（2026-11-17 重写）</h2>
 *
 * <p><b>旧实现</b>：每 tick 遍历在线玩家 → 读 {@code getX()/getZ()} → 与上一 tick 的
 * 内存锚点（{@code Map<UUID, Anchor>}）求欧氏距离 → 单 tick 超过 16 格判定为传送并丢弃
 * → 按厘米累加进 {@code persistentData["dice_game_tech_wheel_cm"]}。</p>
 *
 * <p><b>旧实现的四个固有缺陷</b>：</p>
 * <ol>
 *   <li><b>走跑不分</b>：只算「水平位移」，玩家<u>走路</u>也照样攒电量，与文案「奔跑60米」不符；</li>
 *   <li><b>防传送是经验值</b>：16 格/tick 这个阈值是拍的（正常疾跑 0.28 格/tick，鞘翅极速约 1.5），
 *       调小了误杀高速移动、调大了漏放真瞬移，两头都不对；</li>
 *   <li><b>换维度/重生要清锚点</b>：不清就会把「两个世界」的坐标差算成位移，
 *       于是要挂 {@code PlayerChangedDimensionEvent} / {@code PlayerRespawnEvent} / 登出三个钩子；</li>
 *   <li><b>锚点表要防泄漏</b>：{@code Map<UUID, Anchor>} 得靠登出钩子 + {@code pruneAnchors} 兜底，
 *       漏一个就是长期内存增长。</li>
 * </ol>
 *
 * <p><b>新实现</b>：直接读原版统计 {@link Stats#SPRINT_ONE_CM}（疾跑里程，厘米）。
 * 这一条由 {@code ServerPlayer#checkMovementStatistics} 在<b>疾跑且在地面</b>时
 * 累加（{@code isSprinting()} 分支），所以：</p>
 * <ul>
 *   <li><b>只算疾跑</b>——原版已经替我们区分了走/跑/潜行/游泳/攀爬/鞘翅，不用自己判；</li>
 *   <li><b>传送不算</b>——{@code /tp}、末影珍珠、传送门、换维度都不会产生疾跑里程，
 *       16 格阈值这条经验规则整个删掉；</li>
 *   <li><b>跨死亡/跨维度/跨登录自动保留</b>——统计是玩家档案的一部分，
 *       三个事件钩子和锚点表全部不需要了；</li>
 *   <li><b>零状态</b>——类里只剩一个 tick 计数器，没有 {@code Map}、没有泄漏面。</li>
 * </ul>
 *
 * <h2>为什么还要存「上次结算的总里程」</h2>
 *
 * <p>{@code getValue} 返回的是<b>累计总里程</b>，不是「上次结算后的增量」。
 * 所以要存一个快照，用 {@code delta = now - last} 得到新增里程：</p>
 *
 * <pre>
 * player.persistentData["dice_game_tech_wheel_last_cm"] : int    // 已结算到的总里程（厘米）
 * player.persistentData["dice_game_tech_wheel_init"]    : byte   // 快照是否已初始化
 * </pre>
 *
 * <p><b>首次装备不给追溯电量</b>：若直接把 {@code last_cm} 当 0，玩家跑了 10000 cm
 * 之后第一次装上跑轮就会<u>立刻白嫖 1 点电量</u>。所以第一次见到「装着跑轮」的玩家时，
 * 先把快照对齐到当前总里程（{@code last_cm = now}）再返回，这一 tick 不结算。</p>
 *
 * <p><b>但「只初始化一次」</b>：如果用「每次装备都对齐」，玩家卸下再装上就又白嫖一次。
 * 所以对齐动作由 {@code init} 标记把门——<b>只做一次</b>：</p>
 *
 * <table border="1">
 *   <caption>快照语义</caption>
 *   <tr><th>场景</th><th>行为</th></tr>
 *   <tr><td>首次装备（{@code init} 为假）</td><td>快照对齐当前总里程，本 tick 不结算 → <b>不追溯</b></td></tr>
 *   <tr><td>卸下再装（{@code init} 已为真）</td><td>快照保留，离线期间跑的路照常结算</td></tr>
 *   <tr><td>跨死亡</td><td>原版统计跨死亡保留，快照也在 persistent NBT 里 → 正常累计</td></tr>
 *   <tr><td>统计被重置（{@code /stat set ... 0}）</td><td>{@code now < last} → 把快照拉回 {@code now}，不倒扣电量</td></tr>
 * </table>
 *
 * <h2>性能</h2>
 *
 * <p>旧实现是「每 tick × 每个在线玩家 × 一次开平方」，新实现是
 * 「每 {@value #READ_INTERVAL_TICKS} tick × 每个装着跑轮的玩家 × 一次 int 读」：</p>
 *
 * <ul>
 *   <li><b>整段循环降到 1/20 频率</b>：{@link #onServerTick} 先看 tick 计数器，
 *       没到间隔就直接 {@code return}，连玩家列表都不遍历。原版统计是累计值，
 *       晚 1 秒读一次不会少算任何里程（只是电量到账晚 ≤1s，玩家感知不到）；</li>
 *   <li><b>单次读取是哈希表查询</b>：{@code StatsCounter.getValue} 的实现是
 *       {@code Object2IntOpenHashMap#getInt}（见 {@code StatsCounter}），O(1) 且命中时不分配对象。
 *       这里<b>故意不缓存</b> {@code Stat} 实例——{@code Stats.CUSTOM.get(...)} 走的是
 *       {@code IdentityHashMap#computeIfAbsent}，命中同样不分配；不缓存就不必担心
 *       「数据包重载后缓存里的 Stat 失效」这类时序问题，而按 1/20 频率调用它的开销可以忽略；</li>
 *   <li><b>没有开平方</b>：距离由原版算好并量化成厘米整数，本类只做两次减法与一次除法。</li>
 * </ul>
 *
 * <p>没装跑轮的玩家在第一步 {@code continue}，不读统计、不碰 NBT。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ChipTechWheel {

    /** 筹码 id */
    public static final String CHIP_ID = "tech_wheel";

    /** 每累计这么多米给 1 电量（文案「奔跑60米」） */
    public static final double METERS_PER_CHARGE = 60.0D;

    /** 「电量高于6时移速+0.01」——阈值是<b>严格大于 6</b>，不是 ≥6（与 tech_surge 的 ≥6 相反） */
    public static final int CHARGE_THRESHOLD = 6;

    /** 移速加成量（ADD_VALUE 加法） */
    public static final double SPEED_BONUS = 0.01D;

    /** 已结算到的原版疾跑总里程（厘米） */
    private static final String KEY_LAST_CM = "dice_game_tech_wheel_last_cm";

    /** 快照是否已初始化（只初始化一次，防「卸下再装」重复白嫖） */
    private static final String KEY_INIT = "dice_game_tech_wheel_init";

    /** 60 米换算成厘米 */
    private static final int THRESHOLD_CM = (int) Math.round(METERS_PER_CHARGE * 100.0D);

    /**
     * 读原版统计的间隔（tick）。20 tick = 1 秒。
     *
     * <p>统计是累计值，读取频率只影响「电量到账的延迟」，不影响总量，
     * 所以这里取 1 秒——把整段「遍历在线玩家」的循环降到 1/20 频率。</p>
     */
    private static final int READ_INTERVAL_TICKS = 20;

    /** tick 计数器（唯一的可变状态） */
    private static int tickCounter;

    private ChipTechWheel() {
    }

    /** 该玩家是否装着发电跑轮 */
    public static boolean equipped(ServerPlayer player) {
        return player != null && ChipLoadout.equippedIds(player).contains(CHIP_ID);
    }

    /**
     * 原版累计疾跑里程（厘米）。
     *
     * <p>{@link Stats#SPRINT_ONE_CM} 由 {@code ServerPlayer#checkMovementStatistics}
     * 在「疾跑 + 在地面」时累加，所以这就是「奔跑里程」的权威来源。</p>
     *
     * <p>取不到统计（理论上不会：{@code ServerPlayer} 一定有 {@code ServerStatsCounter}）
     * 时返回 0，让上层的 {@code delta} 计算自然退化为「无新增」。</p>
     */
    public static int totalCentimeters(ServerPlayer player) {
        if (player == null) {
            return 0;
        }
        ServerStatsCounter stats = player.getStats();
        if (stats == null) {
            return 0;
        }
        return Math.max(0, stats.getValue(Stats.CUSTOM.get(Stats.SPRINT_ONE_CM)));
    }

    /**
     * 距离下 1 点电量还差多少（已跑但未结算的厘米数），给调试 / UI 用。
     *
     * <p>区间是 {@code [0, 5999]}：满 6000 就会在下一 tick 结算成电量并推进快照。</p>
     */
    public static int pendingCentimeters(ServerPlayer player) {
        if (player == null) {
            return 0;
        }
        int last = player.getPersistentData().getInt(KEY_LAST_CM);
        return Math.max(0, totalCentimeters(player) - last);
    }

    /**
     * 每 {@value #READ_INTERVAL_TICKS} tick 结算一次：疾跑里程满 60 米给 1 电量。
     *
     * <p>用 {@code ServerTickEvent.Post}（与 {@code ChipFurnaceBoost} 同一时机），
     * 此时本 tick 的移动已经写进统计。</p>
     */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        // 性能：没到间隔就整段跳过，连玩家列表都不取
        if (++tickCounter < READ_INTERVAL_TICKS) {
            return;
        }
        tickCounter = 0;
        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
            // 没装筹码的玩家直接跳过：不读统计、不碰 NBT
            if (!equipped(player)) {
                continue;
            }
            settle(player);
        }
    }

    /**
     * 用「原版总里程 - 上次结算快照」求增量，满 6000 cm 就折成电量。
     *
     * <p>首次见到（{@code init} 未置位）只对齐快照、不给电量——见类注释的表格。</p>
     */
    private static void settle(ServerPlayer player) {
        int nowCm = totalCentimeters(player);
        CompoundTag data = player.getPersistentData();
        if (!data.getBoolean(KEY_INIT)) {
            // 首次装备：把快照对齐到当前总里程，本次不给任何追溯电量
            data.putInt(KEY_LAST_CM, nowCm);
            data.putBoolean(KEY_INIT, true);
            DiceGameMod.LOGGER.info("[筹码] 发电跑轮：{} 首次装备，快照对齐到 {} cm（不追溯电量）",
                    player.getName().getString(), nowCm);
            return;
        }
        int lastCm = data.getInt(KEY_LAST_CM);
        if (nowCm < lastCm) {
            // 统计被外部重置（/stat set、换档等）：把快照拉回当前值，不倒扣已发电量
            data.putInt(KEY_LAST_CM, nowCm);
            return;
        }
        int delta = nowCm - lastCm;
        if (delta < THRESHOLD_CM) {
            return;
        }
        int charges = delta / THRESHOLD_CM;
        // 先推进快照再发电量：即使电量已到上限（LayerStore 会夹取），也不能让这段里程
        // 一直卡在 delta>=6000 上反复重算。
        data.putInt(KEY_LAST_CM, lastCm + charges * THRESHOLD_CM);
        // 走 LayerStore 统一入口：上限夹取与 HUD 广播都在那边，别在这里自己写层数
        int before = LayerStore.get(player, LayerKind.CHARGE);
        int after = LayerStore.add(player, LayerKind.CHARGE, charges);
        if (after != before) {
            DiceGameMod.LOGGER.info("[筹码] 发电跑轮：{} 疾跑 {} 米（{} → {} cm），电量 {} → {}",
                    player.getName().getString(), METERS_PER_CHARGE * charges,
                    lastCm, nowCm, before, after);
        } else {
            DiceGameMod.LOGGER.debug("[筹码] 发电跑轮：{} 电量已满（{}），{} 米里程未生效",
                    player.getName().getString(), before, METERS_PER_CHARGE * charges);
        }
    }

    /**
     * 供命令/调试用：把快照对齐到当前总里程（等价于「从现在开始重新计里程」）。
     *
     * <p>不改变 {@code init} 标记——它本来就是真，对齐后不会再触发「首次装备」分支。</p>
     */
    public static void resetPending(ServerPlayer player) {
        if (player == null) {
            return;
        }
        player.getPersistentData().putInt(KEY_LAST_CM, totalCentimeters(player));
    }
}
