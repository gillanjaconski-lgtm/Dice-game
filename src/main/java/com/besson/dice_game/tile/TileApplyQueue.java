package com.besson.dice_game.tile;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import com.besson.dice_game.DiceGameMod;

/**
 * 骰点触发的地块效果延迟队列。
 *
 * <p>服务端先把效果放进队列，等客户端把地块动画播了 0.5 秒并回 ack 之后才真正执行。</p>
 *
 * <p><b>2026-10-31 加固</b>：每批效果带截止时间。客户端崩了、或者界面开着一直不回 ack 时，
 * 到点由 {@link #sweep} 直接结算 —— 不再出现「效果永远不生效 + 队列永久泄漏」。
 * 这是纯服务端改动，客户端协议不变。</p>
 *
 * <p>线程：只在服务端线程读写（网络回调都走 {@code context.enqueueWork}），HashMap 即可。</p>
 */
public final class TileApplyQueue {

    /**
     * 待结算的一项：地块效果 + 是否来自「项目 5 的随机地块」（商店格据此加送效果牌）。
     *
     * <p>G4：路径上的**中途格不再进队列**（用户明确「只有触发的格才播图片」），
     * 所以 C2 为「只展示不执行」加的 {@code apply} 字段与 {@code display(...)} 工厂一并删除 ——
     * 现在能进队列的一定是「播完图片就执行」的格。</p>
     *
     * @param effect     地块效果
     * @param fromRandom 是否来自随机地块（商店格据此加送效果牌）
     */
    public record Pending(TileEffect effect, boolean fromRandom) {
    }

    /**
     * 一批待结算效果 + 到期时间 + 步号（客户端回执要匹配）。
     *
     * <p>§83：从「整批一次性结算」改成「一格一格结算」——客户端动画是每格 0.5 秒，
     * 服务端也按 0.5 秒一格往里推，效果和图标才对得上。以前整批刷完，玩家会觉得
     * 前面几格「没触发」，只有会弹界面的那几格有动静。</p>
     */
    private static final class Step {
        final List<Pending> effects;
        final long deadline;
        final long stepId;
        /** 已结算到第几个 */
        int applied;
        /** 下一个效果的结算时刻（毫秒） */
        long nextAt;
        /** 客户端已经回执（或等超时兜底），可以开始逐格结算 */
        boolean released;
        /** §86：骰子演出结束前一格都不结算（骰点动画总时长兜底，客户端播完会提前放行） */
        long holdUntil;
        /**
         * §91：已经下发图标、但效果还没执行的那一格。
         *
         * <p>用户要求「效果在地块动画消失之后再触发」：所以图标先发、效果延后到
         * {@link #applyAt} 才真正 {@code TileEffects.apply}。</p>
         */
        Pending armed;
        /** §91：{@link #armed} 那一格的图标消失时刻（= 该图标下发时间 + 展示时长） */
        long applyAt;

        Step(List<Pending> effects, long deadline, long stepId, long holdUntil) {
            this.effects = effects;
            this.deadline = deadline;
            this.stepId = stepId;
            this.holdUntil = holdUntil;
        }

        boolean done() {
            return applied >= effects.size() && armed == null;
        }
    }

    /**
     * §86：骰子演出时长兜底（秒）。
     *
     * <p>客户端默认演出 = 静止 0.20 + 旋转 1.10 + 停留 0.20 = 1.50 秒，
     * 这里用同一口径；客户端真播完时会发「骰子演出结束」的放行信号，通常比这个更早解除。</p>
     */
    public static final long DICE_HOLD_TICKS = 30L;   // 1.5 秒（★ tick 口径）

    private static final Map<UUID, Deque<Step>> PENDING = new HashMap<>();

    /** §95：要等「队列空 + 没有界面开着」才执行的动作（岔路口、保障点询问），按加入顺序逐个执行 */
    private static final Map<UUID, DeferredQueue> DEFERRED = new HashMap<>();

    /**
     * G4：玩家的批次**全部播完 + 效果全部执行完**时要执行的动作（主线疾行重掷）。
     *
     * <p>为什么要单独一张表：{@link #DEFERRED} 的条件是「队列空 <b>且</b> 没有界面开着」，
     * 而疾行重掷只关心「这一批结算完了没有」——商店界面开着时队列会停住等玩家，
     * 那正是必须继续等、不能提前重掷的时刻。两者语义不同，所以分开存。</p>
     */
    private static final Map<UUID, Deque<Runnable>> DRAINED = new HashMap<>();

    /** A12b：排队动作的放弃期限（毫秒）。5 分钟还等不到界面关掉，只可能是逻辑 bug */
    private static final long DEFERRED_TIMEOUT_TICKS = 6_000L;   // 5 分钟（★ tick 口径）
    /** A12b：排队动作的重试间隔（毫秒），约 10 tick，和旧的 TickTask(10) 节奏一致 */
    private static final long DEFERRED_RETRY_TICKS = 10L;   // 10 tick（★ tick 口径）

    /** 等 ack 的上限：客户端 0.5 秒左右就回执，留一点余量即可（以前 5 秒，表现成「效果迟到 5 秒」） */
    private static final long TIMEOUT_TICKS = 30L;   // 1.5 秒（★ tick 口径）
    /** 客户端动画播到 0.5s 才该回执：早于此值的回执一律丢弃，防止连点刷完整条链 */
    private static final long MIN_ACK_DELAY_TICKS = 3L;   // 150ms（★ tick 口径）
    /**
     * §91：一个地块图标从出现到消失的时长（客户端 {@code TileResultOverlay.SHOW_TIME = 1.00s}）。
     *
     * <p>用户要求「效果在地块动画消失之后再触发」，所以这里比 SHOW_TIME 多留 50ms 余量。</p>
     */
    private static final long TILE_SHOW_TICKS = 21L;   // 1.05 秒（★ tick 口径）

    private TileApplyQueue() {
    }

    /**
     * 排队一批待结算效果（默认都不算随机地块）。
     *
     * @return 这一步的步号：调用方要把它塞进下发的 {@code TileResultPayload.stepId}，
     *         客户端播完动画后原样带回，服务端才认。空列表返回 {@code 0}（不需要回执）。
     */
    public static long queue(ServerPlayer player, List<TileEffect> effects) {
        if (effects == null || effects.isEmpty()) {
            return 0L;
        }
        List<Pending> wrapped = new ArrayList<>(effects.size());
        for (TileEffect e : effects) {
            wrapped.add(new Pending(e, false));
        }
        return queuePending(player, wrapped);
    }

    /** 排队一批带来源标记的效果（§85：排队即开始逐格结算，不再等客户端回执） */
    public static long queuePending(ServerPlayer player, List<Pending> effects) {
        return queuePending(player, effects, false);
    }

    /**
     * 排队一批带来源标记的效果。
     *
     * @param waitDice §86：true 表示这批效果来自一次骰点，要等骰子演出播完再开始结算
     */
    public static long queuePending(ServerPlayer player, List<Pending> effects, boolean waitDice) {
        if (effects == null || effects.isEmpty()) {
            return 0L;
        }
        // 连投（疾行）时追加，避免上一轮未结算的效果被覆盖
        long stepId = StepTokens.next();
        long now = player.level().getGameTime();
        long hold = waitDice ? now + DICE_HOLD_TICKS : now;
        Step step = new Step(List.copyOf(effects), now + TIMEOUT_TICKS, stepId, hold);
        step.released = true;
        step.nextAt = now;
        PENDING.computeIfAbsent(player.getUUID(), k -> new ArrayDeque<>()).add(step);
        return stepId;
    }

    /**
     * §85：玩家是不是还停在某个「地块触发的界面」里。
     *
     * <p>地块逐格结算要等他关掉界面：否则会出现「筹码格还没选完，0.5 秒后直接被商店格顶掉」。</p>
     */
    private static boolean uiBusy(ServerPlayer player) {
        return com.besson.dice_game.shop.ChipShopManager.isOpen(player)
                || com.besson.dice_game.shop.ShopManager.isOpen(player)
                || com.besson.dice_game.lottery.Lottery.isOpen(player)
                || com.besson.dice_game.combat.TargetSessions.isOpen(player)
                // §95：岔路界面也占住地块链，否则队列里的突击格会在岔路界面之上再弹一层
                || com.besson.dice_game.tile.CrossroadSession.isWaiting(player);
    }

    /**
     * §85：客户端回执已不再驱动结算（结算完全由服务端按 0.5 秒 + 界面占用来推进）。
     *
     * <p>§86：步号 {@code -1} 是客户端发来的「骰子演出播完了，可以开始结算地块」信号；
     * 其余步号只记 debug 日志，保留协议兼容。</p>
     */
    public static void ack(ServerPlayer player, long stepId) {
        if (stepId == -1L) {
            Deque<Step> queue = PENDING.get(player.getUUID());
            Step head = queue == null ? null : queue.peek();
            if (head != null) {
                long now = player.level().getGameTime();
                if (head.holdUntil > now) {
                    head.holdUntil = now;
                    DiceGameMod.LOGGER.debug("[地块] 骰子演出结束，提前放行结算");
                }
            }
            return;
        }
        DiceGameMod.LOGGER.debug("[地块] 收到回执（步号 {}），结算由服务端节奏推进", stepId);
    }

    /**
     * 逐格推进一格：每次只结算一个地块效果。
     *
     * <p>§85 规则：</p>
     * <ul>
     *   <li>节奏 0.5 秒一格；</li>
     *   <li>**只要玩家还开着商店/筹码/糖果机/选目标界面，就停住等他关掉**，再结算下一个；</li>
     *   <li>结算这一格时同时下发一条只含该格图标的 {@code TileResultPayload}，客户端因此一格一格显示。</li>
     * </ul>
     *
     * @return true 表示这一批还没结算完
     */
    private static boolean advance(ServerPlayer player, Step step, long now) {
        if (!step.released) {
            return !step.done();
        }
        // §91 第二阶段：图标已经下发的那一格，等它消失之后再执行效果
        if (step.armed != null) {
            if (now < step.applyAt) {
                return true;
            }
            Pending armed = step.armed;
            step.armed = null;
            step.nextAt = now;
            // G4：进队列的格一定是「要触发」的格（中途格根本不进队列了），所以这里无条件执行
            try {
                TileEffects.apply(player, armed.effect(), armed.fromRandom());
                DiceGameMod.LOGGER.debug("[地块] 动画消失后结算：{}（第 {}/{} 格）",
                        armed.effect().label(), step.applied, step.effects.size());
            } catch (RuntimeException e) {
                DiceGameMod.LOGGER.error("[地块] 效果执行异常：{}", armed.effect(), e);
            }
            return !step.done();
        }
        if (step.done()) {
            return false;
        }
        if (now < step.holdUntil) {
            return true;   // §86：骰子演出还在播，一格都不结算
        }
        if (now < step.nextAt) {
            return true;
        }
        if (uiBusy(player)) {
            // §85：玩家还在界面里操作 —— 停在这一格，等他关掉（界面一定会回包作废会话，见 §93）
            return true;
        }
        Pending pending = step.effects.get(step.applied);
        step.applied++;
        // §91 第一阶段：先只发图标，效果等图标消失（applyAt）再执行
        // G4：中途格不再进队列，所有进队列的格都等图标整段播完再执行
        step.armed = pending;
        step.applyAt = now + TILE_SHOW_TICKS;
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                new com.besson.dice_game.tile.TileResultPayload(
                        pending.effect().label(),
                        // P0-1：传稳定 id 而不是 ordinal()。枚举顺序从此不影响协议。
                        pending.effect().id(),
                        false, 0L));
        return true;
    }

    public static boolean hasPending() {
        return !PENDING.isEmpty();
    }

    /** A12b：还有没有排队的「等队列空」动作（{@code TileTicker} 用它决定要不要每 tick 巡检） */
    public static boolean hasDeferred() {
        return !DEFERRED.isEmpty();
    }

    /**
     * G4：等这个玩家的地块批次**全部播完、效果全部执行完**再执行（主线疾行重掷用）。
     *
     * <p>和 {@link #whenIdle} 的区别：{@code whenIdle} 还额外要求「没有任何界面开着」，
     * 那是岔路口要弹界面的场景；疾行重掷只要求「这一批结算完」——如果最后几格是商店/筹码，
     * 玩家在里面挑货时队列本来就停着，等他挑完、队列清空再重掷才对。</p>
     *
     * <p>与支线 {@code CrossroadSession.advance} 的顺序完全一致：
     * 先出图片 → 图片消失 → 执行效果 → 若该格是疾行，队列清空之后才重掷。</p>
     */
    public static void whenDrained(ServerPlayer player, Runnable action) {
        if (player == null || player.isRemoved() || action == null) {
            return;
        }
        if (!hasPending(player)) {
            // 没有批次在跑（理论上不会走到，除非调用方漏排了队列）：直接执行，绝不留下永不触发的动作
            try {
                action.run();
            } catch (RuntimeException e) {
                DiceGameMod.LOGGER.error("[地块] 「播完再做」动作执行异常", e);
            }
            return;
        }
        DRAINED.computeIfAbsent(player.getUUID(), k -> new ArrayDeque<>()).add(action);
    }

    /**
     * G4：某个玩家的队列已经清空 —— 执行排在他身上的「播完再做」动作。
     *
     * <p>只在 {@link #sweep} 确认「这个玩家的 {@code PENDING} 已经整队清空」之后调用，
     * 所以动作执行时 {@link #hasPending(ServerPlayer)} 一定为 false —— 这正是
     * 「先播图片、再触发效果、最后才重掷」的时序保证。</p>
     */
    private static void fireDrained(MinecraftServer server, UUID id) {
        Deque<Runnable> actions = DRAINED.remove(id);
        if (actions == null || actions.isEmpty()) {
            return;
        }
        ServerPlayer player = server.getPlayerList().getPlayer(id);
        if (player == null || player.isRemoved()) {
            return;   // 人已下线：直接丢掉，不重掷
        }
        Runnable action;
        while ((action = actions.poll()) != null) {
            try {
                action.run();
            } catch (RuntimeException e) {
                DiceGameMod.LOGGER.error("[地块] 「播完再做」动作执行异常", e);
            }
        }
    }

    /**
     * 等这个玩家的地块批次播完**并且没有界面开着**再执行（岔路口 / 保障点这类要弹界面的东西）。
     *
     * <p>§82：之前岔路口 payload 是在排队之前就发出去的，玩家还在看「筹码格 → 传送格」的动画，
     * 岔路界面就已经弹出来，随后传送生效把界面顶掉。改成等队列空了再弹。</p>
     *
     * <p>§95：改成**排队执行**。以前每个 {@code whenIdle} 各查各的，只要队列空了就一起执行，
     * 于是「岔路口界面刚弹出来、保障点界面紧接着又弹上去」，把岔路界面顶掉；而且旧批次排的
     * 动作会在 30 秒后（tries 用完）强行执行，撞进新一次骰点里。现在：</p>
     * <ul>
     *   <li>动作排进队列，**一次只执行一个**；</li>
     *   <li>执行前要求队列空、且没有任何界面开着（界面开着就继续等，不设「强行执行」）；</li>
     *   <li>{@link #clear(UUID)} 时整队丢弃，旧批次的动作不会再冒出来。</li>
     * </ul>
     */
    public static void whenIdle(ServerPlayer player, Runnable action) {
        if (player == null || player.isRemoved()) {
            return;
        }
        long now = player.level().getGameTime();
        DeferredQueue queue = DEFERRED.computeIfAbsent(player.getUUID(),
                k -> new DeferredQueue(now + DEFERRED_TIMEOUT_TICKS));
        queue.actions.add(action);
        // A12b：只在这里投递一次巡检，回调内部不再重排 TickTask
        queue.nextAt = now;
        pump(player, now);
    }

    /**
     * 推进一次排队动作（**不重排 TickTask**）。
     *
     * <p><b>A12b 技术债修复</b>：旧实现在「队列没空 / 界面还开着」时用
     * {@code TickTask(10, () -> pump(player, tries + 1))} 重排自己。TickTask 的倒计时是
     * 「每次被 {@code pollTask} 拉取就减 1」，而 {@code runAllTasks()} 会在一轮里反复 poll
     * 直到队列为空 —— 回调在没到期时又排一个新 TickTask，队列就永远不空，
     * {@code runAllTasks()} 不返回，服务端主循环卡在等待阶段（参见 {@code ArenaBattles} 的注释，
     * 2026-10-27 spark 采样 scheduleTimeout 占服务端线程 54%）。</p>
     *
     * <p>现在改成和 {@code ArenaBattles} 一致的「截止时间 + tick 巡检」：本方法只在
     * {@link #whenIdle} 与 {@link #sweep}（每 tick 由 {@code TileTicker} 驱动）里被调用，
     * 条件不满足就单纯返回，下一次 tick 再判断，队列一定会空。</p>
     *
     * @param now 当前毫秒时刻
     * @return true 表示这个玩家还有排队的动作没处理完
     */
    private static boolean pump(ServerPlayer player, long now) {
        UUID id = player.getUUID();
        DeferredQueue queue = DEFERRED.get(id);
        if (queue == null) {
            return false;
        }
        if (queue.actions.isEmpty()) {
            DEFERRED.remove(id);
            return false;
        }
        if (player.isRemoved() || player.server == null) {
            DEFERRED.remove(id);
            return false;
        }
        if (hasPending(player) || uiOpen(player)) {
            if (now >= queue.deadline) {   // 约 5 分钟：只可能是逻辑 bug，记一条就丢弃，绝不强行执行
                DiceGameMod.LOGGER.warn("[地块] 还有界面/批次没结束，放弃 {} 个排队动作",
                        queue.actions.size());
                DEFERRED.remove(id);
                return false;
            }
            return true;   // 条件未满足：等下一次 tick 巡检，不重排 TickTask
        }
        Runnable next = queue.actions.poll();
        if (queue.actions.isEmpty()) {
            DEFERRED.remove(id);
        } else {
            // 一次只执行一个：剩下的等下一次巡检（间隔 DEFERRED_RETRY_TICKS）
            queue.nextAt = now + DEFERRED_RETRY_TICKS;
        }
        if (next != null) {
            try {
                next.run();
            } catch (RuntimeException e) {
                DiceGameMod.LOGGER.error("[地块] 排队动作执行异常", e);
            }
        }
        return DEFERRED.containsKey(id);
    }

    /**
     * A12b：排队动作的巡检入口，由 {@code TileTicker} 每 tick 调用。
     *
     * <p>空闲时第一行就返回，符合《编码规范》「每 tick 订阅必须自带快速返回」。</p>
     */
    public static void sweepDeferred(MinecraftServer server, long now) {
        if (DEFERRED.isEmpty()) {
            return;
        }
        for (UUID id : new ArrayList<>(DEFERRED.keySet())) {
            DeferredQueue queue = DEFERRED.get(id);
            if (queue == null || queue.actions.isEmpty()) {
                DEFERRED.remove(id);
                continue;
            }
            if (now < queue.nextAt) {
                continue;   // 还没到下一个动作的间隔
            }
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null) {
                DEFERRED.remove(id);   // 人已下线：丢掉，避免泄漏
                continue;
            }
            pump(player, now);
        }
    }

    /** A12b：排队动作容器（动作队列 + 放弃期限 + 下一个动作的最早执行时刻） */
    private static final class DeferredQueue {
        final Deque<Runnable> actions = new ArrayDeque<>();
        final long deadline;
        long nextAt;

        DeferredQueue(long deadline) {
            this.deadline = deadline;
        }
    }

    /** 有没有界面正开着（这些界面都会占住地块链） */
    private static boolean uiOpen(ServerPlayer player) {
        return uiBusy(player)
                || com.besson.dice_game.tile.CrossroadSession.isWaiting(player);
    }

    /** 这个玩家还有没结算的地块批次（疾行重掷要等它清完） */
    public static boolean hasPending(ServerPlayer player) {
        Deque<Step> queue = PENDING.get(player.getUUID());
        return queue != null && !queue.isEmpty();
    }

    /**
     * 巡检：到点还没 ack 的，服务端直接结算。
     *
     * <p>每人每 tick 最多推进一批，避免一次性刷屏。</p>
     */
    /**
     * 巡检：负责两件事。
     *
     * <ol>
     *   <li>到点还没回执的批次 → 解除等待直接开始结算（§83：上限从 5 秒收到 1.5 秒）；</li>
     *   <li>已解除等待的批次 → 按「一个图标播完再走下一格」的节奏把效果推出去。</li>
     * </ol>
     */
    public static void sweep(MinecraftServer server, long now) {
        if (PENDING.isEmpty()) {
            return;
        }
        List<UUID> stale = null;
        for (Map.Entry<UUID, Deque<Step>> entry : PENDING.entrySet()) {
            Step head = entry.getValue().peek();
            if (head != null && !head.released && head.deadline <= now) {
                if (stale == null) {
                    stale = new ArrayList<>();
                }
                stale.add(entry.getKey());
            }
        }
        if (stale != null) {
            for (UUID id : stale) {
                Deque<Step> queue = PENDING.get(id);
                Step head = queue == null ? null : queue.peek();
                if (head == null) {
                    continue;
                }
                if (server.getPlayerList().getPlayer(id) == null) {
                    PENDING.remove(id);   // 人已下线：丢掉，避免泄漏
                    continue;
                }
                DiceGameMod.LOGGER.warn("[地块] 等待客户端 ack 超时（{} tick），服务端直接结算",
                        TIMEOUT_TICKS);
                head.released = true;
                head.nextAt = now;
            }
        }

        List<UUID> finished = null;
        for (Map.Entry<UUID, Deque<Step>> entry : PENDING.entrySet()) {
            Deque<Step> queue = entry.getValue();
            Step head = queue.peek();
            if (head == null || !head.released) {
                continue;
            }
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            if (player == null) {
                if (finished == null) {
                    finished = new ArrayList<>();
                }
                finished.add(entry.getKey());
                continue;
            }
            if (!advance(player, head, now)) {
                queue.poll();
                if (finished == null) {
                    finished = new ArrayList<>();
                }
                finished.add(entry.getKey());
            }
        }
        if (finished != null) {
            for (UUID id : finished) {
                Deque<Step> queue = PENDING.get(id);
                if (queue == null || queue.isEmpty()) {
                    PENDING.remove(id);
                    // G4：整队清空 = 这一批的图片全播完、效果全执行完 → 这时才允许疾行重掷
                    fireDrained(server, id);
                }
            }
        }
    }

    public static void clear(UUID id) {
        PENDING.remove(id);
        // §95：旧批次排的界面动作一并丢弃，避免几十秒后冒出来顶掉新界面
        DEFERRED.remove(id);
        // G4：旧批次排的「播完再做」（疾行重掷）同样丢弃 —— 玩家又掷了一次，旧的那次不该再补掷
        DRAINED.remove(id);
    }

    /** 关服 / 换存档时清空全部 */
    public static void clearAll() {
        PENDING.clear();
        DEFERRED.clear();
        DRAINED.clear();
    }
}
