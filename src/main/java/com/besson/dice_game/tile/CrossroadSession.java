package com.besson.dice_game.tile;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.event.TileEvents;

/**
 * 岔路选项的会话状态（服务端）。
 *
 * <p><b>2026-10-31 加固</b>：</p>
 * <ul>
 *   <li>连投时新岔路<b>排队</b>而不是覆盖上一轮（以前 0.5 秒冷却 + 2 秒演出，几乎必然踩到）；</li>
 *   <li>岔路选择超时自动选第一项。</li>
 *   <li>地块动画缺少回执时，5 秒后服务端代为确认。界面交互有自己的期限，动画超时不能跳过交互。</li>
 * </ul>
 *
 * <p>线程：只在服务端线程读写，HashMap 即可。</p>
 */
public final class CrossroadSession {

    /** 一组岔路选项 + 选择截止时间 */
    private record Options(List<List<TileEffect>> groups, long deadline) {
    }

    /** 已下发图标、尚未执行的地块。deadline 为 0 表示已收到回执，等待交互结束。 */
    private record Current(TileEffect effect, long deadline, long stepId) {
    }

    /** 玩家 → 当前待选的岔路 */
    private static final Map<UUID, Options> PENDING = new HashMap<>();
    /** 玩家 → 排队等待的岔路（连投时） */
    private static final Map<UUID, Deque<Options>> WAITING = new HashMap<>();
    /** 从选路到最后一格交互结束一直保留。没有 CURRENT 时表示暂停在两格之间。 */
    private static final Map<UUID, Deque<TileEffect>> SEQUENCE = new HashMap<>();
    /** 玩家 → 正在播放动画的地块 */
    private static final Map<UUID, Current> CURRENT = new HashMap<>();

    // ------------------------------------------------------------------
    // 事件二选一（role_28 麻烦侦探主动）：复用岔路口界面的独立会话
    // ------------------------------------------------------------------

    /** 一次「事件二选一」：两个候选事件 + 选择截止时间 + 选完之后的回调 */
    private record EventPick(List<TileEvents.Type> types, long deadline, EventChosen onChosen) {
    }

    /** 玩家选完（或超时自动选）之后做什么 */
    public interface EventChosen {
        void accept(ServerPlayer player, TileEvents.Type type);
    }

    /** 玩家 → 当前待选的事件二选一（与 {@link #PENDING} 的岔路互不干扰） */
    private static final Map<UUID, EventPick> EVENT_PENDING = new HashMap<>();

    /** 玩家不选：客户端 75 秒会自己超时，这里再留 7 秒兜底（82 秒 = 1640 tick） */
    private static final long PICK_TIMEOUT_TICKS = 1640L;
    /** 单个地块动画的 ack 上限 */
    private static final long STEP_TIMEOUT_TICKS = 100L;   // 5 秒（★ tick 口径）

    private CrossroadSession() {
    }

    public static void start(ServerPlayer player, List<List<TileEffect>> options) {
        Options opt = new Options(options, 0L);
        UUID id = player.getUUID();
        // 连投：上一轮「还没选」或「还在逐个结算」都排队，绝不覆盖
        if (PENDING.containsKey(id) || SEQUENCE.containsKey(id) || CURRENT.containsKey(id)) {
            Deque<Options> waiting = WAITING.computeIfAbsent(id, k -> new ArrayDeque<>());
            waiting.add(opt);
            DiceGameMod.LOGGER.info("[地块] 上一轮岔路还没播完，新的排队（队列 {}）", waiting.size());
            return;
        }
        if (TileApplyQueue.interactionBusy(player)) {
            TileApplyQueue.whenIdle(player, () -> start(player, options));
            return;
        }
        send(player, opt);
    }

    private static void send(ServerPlayer player, Options opt) {
        // §89：先把「不会触发」的格子剔掉，再下发给客户端——屏幕上看到的就是真正会结算的
        // 排队期间不消耗下一组的选择时间。
        Options shown = new Options(opt.groups(), player.level().getGameTime() + PICK_TIMEOUT_TICKS);
        // 保存完整路线以统计实际骰点，只给客户端展示会触发的格子。
        Options routes = withBarrier(player, shown);
        PENDING.put(player.getUUID(), routes);
        Options fixed = filter(routes);
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                new CrossroadPayload(encode(fixed.groups()) + ";" + barrierOption(player, fixed)));
    }

    /**
     * §89：支线只保留「最后一格 + 三种交互格」。
     *
     * <p>§88 是在玩家选中之后再过滤，结果是「岔路里画了 3 个地块，进去只结算 2 个」，
     * 玩家会觉得图标在骗人。现在改成<b>下发前就过滤</b>：画出来的每一个都会触发。</p>
     *
     * <p>路障地块永远是支线最后一格（{@link #withBarrier} 把最后一格替换掉），所以不会被这里剔掉。</p>
     */
    private static Options filter(Options opt) {
        List<List<TileEffect>> groups = new ArrayList<>(opt.groups().size());
        for (List<TileEffect> g : opt.groups()) {
            List<TileEffect> kept = new ArrayList<>(g.size());
            for (int i = 0; i < g.size(); i++) {
                TileEffect effect = g.get(i);
                boolean last = i == g.size() - 1;
                if (last || TileProgress.isInteractive(effect)) {
                    kept.add(effect);
                }
            }
            if (kept.isEmpty()) {
                kept.add(TileEffect.COIN);   // 兜底：支线不可能什么都不给
            }
            groups.add(List.copyOf(kept));
        }
        return new Options(List.copyOf(groups), opt.deadline());
    }

    /**
     * 路障还没触发：把它的地块<b>强制</b>塞进随机一个选项里。
     *
     * <p>玩家在岔路口绕开了路障点，就说明他没走到那条路上——所以规则是「路障地块必定出现在某个选项里」，
     * 选项本身仍是随机挑的。</p>
     */
    private static Options withBarrier(ServerPlayer player, Options opt) {
        DiceMods.Spot spot = DiceMods.nearestBarrier(player);
        if (spot == null || opt.groups().isEmpty()) {
            return opt;
        }
        TileEffect barrier = spot.effect();
        for (List<TileEffect> g : opt.groups()) {
            if (g.contains(barrier)) {
                return opt;
            }
        }
        int idx = player.getRandom().nextInt(opt.groups().size());
        List<List<TileEffect>> groups = new ArrayList<>();
        for (int i = 0; i < opt.groups().size(); i++) {
            List<TileEffect> src = opt.groups().get(i);
            if (i != idx) {
                groups.add(src);
                continue;
            }
            List<TileEffect> copy = new ArrayList<>(src);
            if (copy.isEmpty()) {
                copy.add(barrier);
            } else {
                copy.set(copy.size() - 1, barrier);
            }
            groups.add(List.copyOf(copy));
        }
        return new Options(groups, opt.deadline());
    }

    /**
     * 第 4 条：哪个岔路选项里含「路障地块」。
     *
     * <p>客户端要在这个选项中间画一张路障卡，作为「必定触发」的视觉标记。
     * 没有路障就返回 -1。数据跟着 {@code data} 走（{@code ;} 之后），
     * 这样不必改包结构、也不用再抬一次协议版本。</p>
     */
    private static int barrierOption(ServerPlayer player, Options opt) {
        DiceMods.Spot spot = com.besson.dice_game.tile.DiceMods.nearestBarrier(player);
        if (spot == null) {
            return -1;
        }
        TileEffect barrier = spot.effect();
        for (int i = 0; i < opt.groups().size(); i++) {
            if (opt.groups().get(i).contains(barrier)) {
                return i;
            }
        }
        return -1;
    }

    public static boolean hasPending() {
        return !PENDING.isEmpty() || !SEQUENCE.isEmpty() || !WAITING.isEmpty()
                || !EVENT_PENDING.isEmpty();
    }

    // ------------------------------------------------------------------
    // 事件二选一（role_28 麻烦侦探主动）
    // ------------------------------------------------------------------

    /**
     * 开一次「事件二选一」：把 2 个候选事件下发给客户端，复用岔路口界面（{@code CrossroadScreen}）。
     *
     * <p>界面上的卡片与岔路口完全一致：<b>事件名写在下方的地块格位置（深色区）、事件图标画在中上方的空白处</b>。
     * 数据走 {@code CrossroadPayload} 的同一个字符串字段，只是前面多一个 {@code event:} 前缀
     * （见 {@code CrossroadScreen.openNow}），<b>不改包结构、不抬协议版本</b>。</p>
     *
     * @param types    候选事件（顺序即回包里的下标，调用方保证已实装）
     * @param onChosen 玩家选完（或超时自动选第一项）后的回调
     */
    public static void startEventPick(ServerPlayer player, List<TileEvents.Type> types, EventChosen onChosen) {
        if (player == null || types == null || types.isEmpty() || onChosen == null) {
            return;
        }
        EVENT_PENDING.put(player.getUUID(), new EventPick(List.copyOf(types),
                player.level().getGameTime() + PICK_TIMEOUT_TICKS, onChosen));
        StringBuilder sb = new StringBuilder(CrossroadScreenProtocol.EVENT_PREFIX);
        for (int i = 0; i < types.size(); i++) {
            if (i > 0) {
                sb.append('|');
            }
            sb.append(types.get(i).name().toLowerCase(java.util.Locale.ROOT));
        }
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                new CrossroadPayload(sb.toString()));
    }

    /** 玩家在事件二选一界面选了下标：回传选中的事件类型（越界忽略，会话保留）。 */
    public static void pickEvent(ServerPlayer player, int index) {
        if (player == null) {
            return;
        }
        EventPick pick = EVENT_PENDING.remove(player.getUUID());
        if (pick == null) {
            return;
        }
        if (index < 0 || index >= pick.types().size()) {
            DiceGameMod.LOGGER.debug("[技能] 事件二选一回包越界 {} / {}，已忽略并放回待选",
                    index, pick.types().size());
            EVENT_PENDING.put(player.getUUID(), pick);
            return;
        }
        pick.onChosen().accept(player, pick.types().get(index));
    }

    /** 这个玩家是不是正开着事件二选一的界面（技能入口用它防止连开两层）。 */
    public static boolean hasEventPick(ServerPlayer player) {
        return player != null && EVENT_PENDING.containsKey(player.getUUID());
    }

    /** 玩家做出选择后执行对应地块 */
    public static void pick(ServerPlayer player, int index) {
        Options opt = PENDING.remove(player.getUUID());
        if (opt == null) {
            return;
        }
        if (index < 0 || index >= opt.groups().size()) {
            // 越界：多半是上一次岔路的旧包赶上了新岔路，不能当成「选了第 1 项」
            DiceGameMod.LOGGER.debug("[地块] 岔路选择越界 {} / {}，已忽略并放回待选",
                    index, opt.groups().size());
            PENDING.put(player.getUUID(), opt);
            return;
        }
        int safe = index;
        TileResolver.recordPath(player, opt.groups().get(safe));
        List<TileEffect> chosen = filter(opt).groups().get(safe);
        // 第 4 条：路障地块若不在玩家选的这条路上，说明他绕开了 → 该路障作废
        DiceMods.Spot spot = DiceMods.nearestBarrier(player);
        if (spot != null) {
            if (chosen.contains(spot.effect())) {
                // 提前走到路障地块：清掉路障状态（剩余步数作废）
                // C2（Bug 7）：**不再在这里立即 apply** —— 以前这一行让路障格「骰点后立刻触发」，
                // 而且它在 chosen 里还会被 SEQUENCE 再结算一次，等于同一格触发两次。
                // 现在只清理状态，真正的效果由支线那一格走「先出图片、图片消失后执行」的正常流程。
                DiceMods.removeBarrier(player, spot);
                if (DiceMods.tableEffect(player, spot.left()) == spot.effect()) {
                    DiceMods.removePoint(player, spot.left());
                }
                com.besson.dice_game.card.EffectCards.syncUseFx(player,
                        spot.boost() ? DiceGameMod.CARDS_KEY_DETERRENCE : DiceGameMod.CARDS_KEY_ROADBLOCK);
            } else {
                DiceMods.removeBarrier(player, spot);
                if (DiceMods.tableEffect(player, spot.left()) == spot.effect()) {
                    DiceMods.removePoint(player, spot.left());
                }
                player.displayClientMessage(Component.translatable("msg.dice_game.barrier_expired"), true);
            }
        }
        // §89：选项在下发前就已过滤，这里看到的每个地块都会真正触发
        SEQUENCE.put(player.getUUID(), new ArrayDeque<>(chosen));
        DiceGameMod.LOGGER.info("[地块] 岔路选择 {} → 共 {} 个地块，逐个结算",
                safe + 1, chosen.size());
        showNext(player, player.level().getGameTime());
    }

    /**
     * 推进地块序列。
     *
     * <p>先结算「上一个已播完动画」的地块，再把下一个地块的动画发给客户端。
     * 这样效果总是在动画结束后才真正触发。</p>
     */
    public static void next(ServerPlayer player, long stepId) {
        // 回执只推进「确实在播的那一格」，且必须是当前这一格的步号。
        // 否则一个多余的回执（连投、重发、改过的客户端）会把还没选的岔路直接顶掉。
        Current current = CURRENT.get(player.getUUID());
        if (current == null) {
            return;
        }
        if (current.stepId() != stepId) {
            DiceGameMod.LOGGER.debug("[地块] 岔路回执步号不匹配（包 {} / 当前 {}），忽略",
                    stepId, current.stepId());
            return;
        }
        applyOrWait(player, current, player.level().getGameTime());
    }

    private static void applyOrWait(ServerPlayer player, Current current, long now) {
        // 图标下发后也可能有别的界面打开。记住有效回执，保留原步号和效果。
        UUID id = player.getUUID();
        if (TileApplyQueue.interactionBusy(player)) {
            if (current.deadline() != 0L) CURRENT.put(id, new Current(current.effect(), 0L, current.stepId()));
            return;
        }
        CURRENT.remove(id);
        TileEffects.Outcome outcome = TileEffects.apply(player, current.effect());
        if (outcome != null && outcome.reroll()) {
            com.besson.dice_game.dice.DiceItem.rerollAfterApply(player, 1, 0);
        }
        showNext(player, now);
    }

    /** 商店、抽奖等关掉之后才取下一格、发图标、开始计算这一步的回执期限。 */
    private static void showNext(ServerPlayer player, long now) {
        UUID id = player.getUUID();
        if (CURRENT.containsKey(id) || TileApplyQueue.interactionBusy(player)) return;
        Deque<TileEffect> queue = SEQUENCE.get(id);
        if (queue == null) {
            finishGroup(player);
            return;
        }
        TileEffect effect = queue.poll();
        if (effect == null) {
            SEQUENCE.remove(id);
            finishGroup(player);
            return;
        }
        long stepId = StepTokens.next();
        CURRENT.put(id, new Current(effect, now + STEP_TIMEOUT_TICKS, stepId));
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                // P0-1：传稳定 id 而不是 ordinal()。
                new TileResultPayload(effect.label(), effect.id(), true, stepId));
    }

    /** 一组地块结算完：如果还有排队的岔路，立刻开始下一组 */
    private static void finishGroup(ServerPlayer player) {
        Deque<Options> waiting = WAITING.get(player.getUUID());
        if (waiting == null || waiting.isEmpty()) {
            WAITING.remove(player.getUUID());
            return;
        }
        Options nextOpt = waiting.poll();
        if (waiting.isEmpty()) {
            WAITING.remove(player.getUUID());
        }
        DiceGameMod.LOGGER.info("[地块] 开始处理排队的岔路");
        send(player, nextOpt);
    }

    /**
     * 巡检：选择超时 / 动画 ack 超时，都由服务端代走一步，保证链条不会永久停住。
     */
    public static void sweep(MinecraftServer server, long now) {
        if (!hasPending()) {
            return;
        }
        // 0) 事件二选一（麻烦侦探主动）一直没选 → 自动选第一项，与岔路口同一兜底口径
        if (!EVENT_PENDING.isEmpty()) {
            List<UUID> overdueEvents = null;
            for (Map.Entry<UUID, EventPick> entry : EVENT_PENDING.entrySet()) {
                if (entry.getValue().deadline() <= now) {
                    if (overdueEvents == null) {
                        overdueEvents = new ArrayList<>();
                    }
                    overdueEvents.add(entry.getKey());
                }
            }
            if (overdueEvents != null) {
                for (UUID id : overdueEvents) {
                    ServerPlayer player = server.getPlayerList().getPlayer(id);
                    if (player == null) {
                        clear(id);
                        continue;
                    }
                    DiceGameMod.LOGGER.warn("[技能] 事件二选一超时，自动选第一项");
                    pickEvent(player, 0);
                }
            }
        }
        // 1) 岔路一直没选 → 自动选第一项
        List<UUID> overdue = null;
        for (Map.Entry<UUID, Options> entry : PENDING.entrySet()) {
            if (entry.getValue().deadline() <= now) {
                if (overdue == null) {
                    overdue = new ArrayList<>();
                }
                overdue.add(entry.getKey());
            }
        }
        if (overdue != null) {
            for (UUID id : overdue) {
                ServerPlayer player = server.getPlayerList().getPlayer(id);
                if (player == null) {
                    clear(id);
                    continue;
                }
                DiceGameMod.LOGGER.warn("[地块] 岔路选择超时，自动选第一项");
                pick(player, 0);
            }
        }
        // 2) 包括尚未发下一张图标的暂停序列。推进可能结束整组，遍历快照。
        for (UUID id : new ArrayList<>(SEQUENCE.keySet())) {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null) clear(id);
            else tickSequence(player, now);
        }
    }

    /** 每个玩家每 tick 最多确认一格。动画超时和正常回执都要等界面空闲。 */
    public static void tickSequence(ServerPlayer player, long now) {
        UUID id = player.getUUID();
        if (!SEQUENCE.containsKey(id)) return;
        Current current = CURRENT.get(id);
        if (current == null) {
            showNext(player, now);
        } else if (current.deadline() <= now) {
            if (current.deadline() != 0L) {
                DiceGameMod.LOGGER.warn("[地块] 动画 ack 超时，服务端确认该格");
            }
            applyOrWait(player, current, now);
        }
    }

    /** 下线 / 换维度时清干净，避免重进后旧队列还在 */
    public static void clear(UUID id) {
        PENDING.remove(id);
        WAITING.remove(id);
        SEQUENCE.remove(id);
        CURRENT.remove(id);
        EVENT_PENDING.remove(id);
    }

    /** 真正占用界面的选路或事件二选一，不含支线自己的动画和暂停队列。 */
    static boolean isChoosing(ServerPlayer player) {
        UUID id = player.getUUID();
        return PENDING.containsKey(id) || EVENT_PENDING.containsKey(id);
    }

    /**
     * §95：这个玩家是不是正卡在岔路这一环（等着选、或者岔路动画还在播）。
     *
     * <p>地块链的「排队动作」要等界面关掉才能继续；岔路界面也算一种界面，
     * 否则保障点询问会在岔路界面之上再弹一层，把岔路顶掉。</p>
     */
    public static boolean isWaiting(ServerPlayer player) {
        UUID id = player.getUUID();
        return isChoosing(player) || WAITING.containsKey(id) || SEQUENCE.containsKey(id);
    }

    /** 关服 / 换存档时清空全部（静态表不能跨世界残留） */
    public static void clearAll() {
        PENDING.clear();
        WAITING.clear();
        SEQUENCE.clear();
        CURRENT.clear();
        EVENT_PENDING.clear();
    }

    // ------------------------------------------------------------------

    /**
     * 岔路选项 → 协议字符串。
     *
     * <p>格式：多个选项用 {@code |} 分隔，单个选项内的多个地块用 {@code ,} 分隔，
     * 元素是 {@link TileEffect#id()}（<b>稳定 id，不再是 ordinal 序号</b>）。</p>
     *
     * <p><b>2026-11-17 P0-1 协议变更</b>：旧格式是 {@code "2,5,7"}（枚举声明下标），
     * 新格式是 {@code "shop,lightning,chip"}。枚举加值/调顺序不再破坏协议。
     * 由于 id 只含小写字母和下划线，不含 {@code |} {@code ,} {@code ;}，分隔符无冲突。</p>
     */
    public static String encode(List<List<TileEffect>> options) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < options.size(); i++) {
            if (i > 0) {
                sb.append('|');
            }
            List<TileEffect> group = options.get(i);
            for (int j = 0; j < group.size(); j++) {
                if (j > 0) {
                    sb.append(',');
                }
                sb.append(group.get(j).id());
            }
        }
        return sb.toString();
    }

    /**
     * 协议字符串 → 岔路选项（<b>客户端与服务端共用</b>）。
     *
     * <p>解析走 {@link TileEffect#byId(String)}，未知 id 静默跳过（版本不一致时不炸包）。</p>
     *
     * <p><b>兼容旧格式</b>：如果某一段是纯数字，按旧协议的 {@code ordinal} 反解，
     * 这样热更新期间「新客户端 + 旧服务端」也不会整屏空白。纯数字在 id 体系里不可能出现
     * （id 都是小写字母 + 下划线），所以两种格式不会歧义。</p>
     */
    public static List<List<TileEffect>> decode(String data) {
        List<List<TileEffect>> out = new ArrayList<>();
        if (data == null || data.isEmpty()) {
            return out;
        }
        for (String group : data.split("\\|")) {
            List<TileEffect> list = new ArrayList<>();
            for (String raw : group.split(",")) {
                String token = raw.trim();
                if (token.isEmpty()) {
                    continue;
                }
                TileEffect effect = TileEffect.byId(token);
                if (effect == null && isAllDigits(token)) {
                    effect = legacyByOrdinal(token);   // 旧协议兼容
                }
                if (effect != null) {
                    list.add(effect);
                }
            }
            out.add(list);
        }
        return out;
    }

    /** 旧协议（ordinal）兼容反解。仅在 {@link #decode(String)} 里用，新协议不走这里。 */
    private static TileEffect legacyByOrdinal(String digits) {
        try {
            int v = Integer.parseInt(digits);
            TileEffect[] all = TileEffect.all();
            return v >= 0 && v < all.length ? all[v] : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean isAllDigits(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}
