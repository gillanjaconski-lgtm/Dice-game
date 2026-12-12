package com.besson.dice_game.client.arena;

import com.besson.dice_game.client.ClientClock;
import com.besson.dice_game.combat.AttackSnapshot;
import com.besson.dice_game.net.ArenaChasePayload;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;

/** Per-action independent channel. A later Timing/Vitals seq cannot consume a pursuit RESULT. */
public final class ArenaChasePresentation implements AutoCloseable {
    public record Token(UUID battleId, int sid, int round, long actionId, long chainId, long entryId) {}
    private record Chain(UUID battleId, int sid, int round, long actionId, long chainId) {}
    private static final int LIMIT = 32;
    private static final class Entry {
        ArenaChasePayload head;
        ArenaChasePayload.Plan plan;
        ArenaChasePayload.Result result;
        ArenaRenderActor actor;
        boolean cancelled;
        long resultAt = -1;
        double displayEnterTick;
        double displayAttackTick;
        double displayEndTick;
    }
    public record Frame(ArenaRenderActor actor, AttackSnapshot attack, UUID holderId, UUID targetId,
            float enterProgress, float elapsedSec, boolean attacking, boolean hurtFlash,
            boolean dead, int actualDamage, float resultAgeSec, long endTick,
            float xNorm, float feetNorm, boolean mirror) {
        public Frame at(float x, float feet, boolean reversed) {
            return new Frame(actor, attack, holderId, targetId, enterProgress, elapsedSec, attacking,
                    hurtFlash, dead, actualDamage, resultAgeSec, endTick, x, feet, reversed);
        }
    }
    private final LinkedHashMap<Token, Entry> entries = new LinkedHashMap<>();
    private final Set<Chain> cancelledChains = new HashSet<>();
    private long clockOffset;
    private long latestClockTick = Long.MIN_VALUE;
    private long presentationEndTick;

    public void anchor(long serverTick) {
        if (serverTick >= latestClockTick) {
            latestClockTick = serverTick;
            clockOffset = serverTick - ClientClock.now();
        }
    }
    public double now() {
        Minecraft mc = Minecraft.getInstance();
        return ClientClock.now() + clockOffset + (mc.level == null ? 0 : mc.getTimer().getGameTimeDeltaPartialTick(true));
    }
    public long endTick() { return presentationEndTick; }
    public boolean busy() { return now() < presentationEndTick; }

    /** Returns true exactly once for a RESULT, including result-before-plan and cancel-before-result. */
    public boolean accept(ArenaChasePayload p) {
        Token key = new Token(p.battleId(), p.sid(), p.round(), p.actionId(), p.chainId(), p.entryId());
        Chain chain = new Chain(p.battleId(), p.sid(), p.round(), p.actionId(), p.chainId());
        long tick = switch (p.kind()) {
            case PLAN -> p.plan().serverTick(); case RESULT -> p.result().serverTick(); case CANCEL -> p.cancel().serverTick();
        };
        anchor(tick);
        if (p.kind() == ArenaChasePayload.Kind.CANCEL && p.cancel().scope() == ArenaChasePayload.Scope.CHAIN) {
            if (cancelledChains.size() >= LIMIT && !cancelledChains.contains(chain)) return false;
            cancelledChains.add(chain);
            for (var pair : entries.entrySet()) {
                Token t = pair.getKey(); Entry e = pair.getValue();
                if (t.battleId().equals(p.battleId()) && t.sid() == p.sid() && t.round() == p.round()
                        && t.actionId() == p.actionId() && t.chainId() == p.chainId() && e.result == null) {
                    e.cancelled = true;
                    if (e.actor != null) { e.actor.close(); e.actor = null; }
                }
            }
            presentationEndTick = Math.max(presentationEndTick, p.cancel().presentationEndTick());
            return false;
        }
        Entry e = entries.get(key);
        if (e == null) {
            // Fail closed for visual replay while the screen still applies authoritative HP separately.
            if (entries.size() >= LIMIT) return false;
            e = new Entry(); e.head = p; entries.put(key, e);
        } else if (!e.head.ownerId().equals(p.ownerId()) || !e.head.sourceEpoch().equals(p.sourceEpoch())
                || e.head.sourceGeneration() != p.sourceGeneration() || !e.head.targetId().equals(p.targetId())
                || !e.head.holderId().equals(p.holderId())) return false;
        switch (p.kind()) {
            case PLAN -> {
                if (e.plan != null || e.cancelled || cancelledChains.contains(chain)) return false;
                if (!p.plan().actor().uuid().equals(p.ownerId()) || !p.plan().attack().actorId().equals(p.ownerId())) return false;
                e.plan = p.plan();
                e.actor = new ArenaRenderActor(e.plan.actor());
                double localNow = now();
                double planEnter = e.plan.enterTick();
                double planAttack = e.plan.attackTick();
                double planEnd = e.plan.endTick();
                double planDur = Math.max(4.0, planEnd - planEnter);
                double enterSpan = Math.max(1.0, planAttack - planEnter);
                double minDisplayTicks = Math.min(12.0, planDur);
                // M5：高延迟抖动下若收到 PLAN 时已滞后且剩余时间不足最小视觉展示窗，做有限顺延保底防隐形跳过
                if (localNow > planEnter + 1.0 && (planEnd - localNow) < minDisplayTicks) {
                    if (localNow >= planEnd - 2.0) {
                        e.displayEnterTick = localNow;
                        double scaledEnter = Math.min(enterSpan, Math.max(2.0, minDisplayTicks * 0.25));
                        e.displayAttackTick = localNow + scaledEnter;
                        e.displayEndTick = localNow + minDisplayTicks;
                    } else {
                        double shift = minDisplayTicks - (planEnd - localNow);
                        e.displayEnterTick = Math.min(localNow, planEnter + shift);
                        e.displayAttackTick = Math.max(e.displayEnterTick + 1.0, planAttack + shift);
                        e.displayEndTick = planEnd + shift;
                    }
                } else {
                    e.displayEnterTick = planEnter;
                    e.displayAttackTick = planAttack;
                    e.displayEndTick = planEnd;
                }
                presentationEndTick = Math.max(presentationEndTick, (long) Math.ceil(e.displayEndTick));
            }
            case RESULT -> {
                if (e.result != null) return false;
                e.result = p.result(); e.resultAt = p.result().serverTick();
                presentationEndTick = Math.max(presentationEndTick, e.result.dead()
                        ? Math.max(e.result.endTick(), e.result.serverTick() + 54) : e.result.endTick());
                return true;
            }
            case CANCEL -> {
                if (e.result == null) {
                    e.cancelled = true;
                    if (e.actor != null) { e.actor.close(); e.actor = null; }
                }
                presentationEndTick = Math.max(presentationEndTick, p.cancel().presentationEndTick());
            }
        }
        return false;
    }

    @Nullable public Frame sample() {
        double tick = now();
        Entry selected = null;
        for (Entry e : entries.values()) {
            if (e.plan == null || e.actor == null || e.cancelled || tick < e.displayEnterTick) continue;
            if (tick > e.displayEndTick) { e.actor.close(); e.actor = null; continue; }
            if (selected == null || e.displayEnterTick < selected.displayEnterTick) selected = e;
        }
        if (selected == null) return null;
        Entry e = selected;
        float enter = (float) Math.max(0, Math.min(1, (tick - e.displayEnterTick) / Math.max(1.0, e.displayAttackTick - e.displayEnterTick)));
        float elapsed = (float) Math.max(0, Math.min(e.plan.attack().totalTicks(), tick - e.displayAttackTick)) / 20f;
        float resultAge = e.resultAt < 0 ? -1 : (float) (tick - e.resultAt) / 20f;
        return new Frame(e.actor, e.plan.attack(), e.head.holderId(), e.head.targetId(), enter, elapsed,
                tick >= e.displayAttackTick, e.result != null && e.result.actualDamage() > 0 && resultAge < .4f,
                e.result != null && e.result.dead(), e.result == null ? -1 : e.result.actualDamage(), resultAge,
                (long) Math.ceil(e.displayEndTick), 0, 0, false);
    }
    @Override public void close() {
        for (Entry e : entries.values()) if (e.actor != null) e.actor.close();
        entries.clear(); cancelledChains.clear(); presentationEndTick = 0;
        latestClockTick = Long.MIN_VALUE; clockOffset = 0;
    }
}
