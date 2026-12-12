package com.besson.dice_game.combat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiPredicate;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.neoforge.network.PacketDistributor;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.mobeffect.Bounty;
import com.besson.dice_game.mobeffect.Marks;
import com.besson.dice_game.net.TargetChoosePayload;
import com.besson.dice_game.net.TargetPayloadLimits;
import com.besson.dice_game.net.TargetPromptPayload;
import com.besson.dice_game.util.Sessions;

/** Server-authoritative, one-use selection sessions; entity IDs never resolve targets. */
public final class TargetSessions {
    public static final long TIMEOUT_TICKS = 1500L;
    private static final double MAX_PICK_DISTANCE_SQR = 64.0 * 64.0;
    public static final int KIND_PLAYER = 0;
    public static final int KIND_MOB = 1;
    public static final int KIND_ANY = 2;
    public static final int KIND_PLAYER_SELF = 3;
    private static final int OPTION_ID_BASE = -1000;
    private static final AtomicInteger NEXT_ID = new AtomicInteger(1);
    private static final Sessions<UUID, Session> OPEN = new Sessions<>(Session::until, null);

    private TargetSessions() { }

    public interface Pick { void accept(ServerPlayer player, LivingEntity target); }
    public interface OptionPick { void accept(ServerPlayer player, int index); }

    private record Session(ServerPlayer requester, int id, long snapshotId, Set<UUID> candidates,
            long until, TargetRule rule, Set<UUID> discoverySeeds, Pick onPick, OptionPick onOption, int optionCount,
            int defaultIndex, String title, String source) { }

    private record Snapshot(Set<UUID> candidates, List<TargetPromptPayload> pages) { }

    public static void request(ServerPlayer player, String title,
            List<? extends LivingEntity> targets, Pick onPick) {
        request(player, title, targets, MAX_PICK_DISTANCE_SQR, KIND_ANY, onPick);
    }

    public static void request(ServerPlayer player, String title,
            List<? extends LivingEntity> targets, double maxDistSqr, Pick onPick) {
        request(player, title, targets, maxDistSqr, KIND_ANY, onPick);
    }

    public static void request(ServerPlayer player, String title,
            List<? extends LivingEntity> targets, double maxDistSqr, int kind, Pick onPick) {
        request(player, title, targets, maxDistSqr, kind, "", onPick);
    }

    public static void request(ServerPlayer player, String title,
            List<? extends LivingEntity> targets, double maxDistSqr, int kind, String source, Pick onPick) {
        request(player, title, targets, maxDistSqr, kind, source, false, onPick);
    }

    /** Legacy finite discovery keeps the caller's list; nonpositive radius is never implicit unlimited. */
    public static void request(ServerPlayer player, String title,
            List<? extends LivingEntity> targets, double maxDistSqr, int kind, String source,
            boolean allowCrossDimension, Pick onPick) {
        TargetRule rule = TargetRule.finite(maxDistSqr, kind, allowCrossDimension, (sp, target) -> true);
        requestEntities(player, title, rule, source, onPick, Objects.requireNonNull(targets, "targets"), true);
    }

    public static void request(ServerPlayer player, String title, TargetRule rule, String source, Pick onPick) {
        Objects.requireNonNull(rule, "rule");
        requestEntities(player, title, rule, source, onPick, TargetScopes.collect(player, rule), false);
    }

    public static void requestUnlimited(ServerPlayer player, String title, int kind, String source,
            BiPredicate<ServerPlayer, LivingEntity> predicate, Pick onPick) {
        request(player, title, TargetRule.unlimited(kind, predicate), source, onPick);
    }

    private static void requestEntities(ServerPlayer player, String title, TargetRule rule, String source,
            Pick onPick, List<? extends LivingEntity> targets, boolean preserveDiscoverySeeds) {
        Objects.requireNonNull(onPick, "onPick");
        if (!requesterReady(player)) {
            return;
        }
        int id = nextId();
        String cleanTitle = TargetPayloadLimits.display(title);
        String actualSource = source == null ? "" : source;
        try {
            Snapshot snapshot = snapshot(player, id, 1L, cleanTitle, actualSource, rule, targets);
            Set<UUID> discoverySeeds = preserveDiscoverySeeds
                    ? Set.copyOf(targets.stream().filter(Objects::nonNull).map(LivingEntity::getUUID).toList()) : null;
            Session session = new Session(player, id, 1L, snapshot.candidates(),
                    player.level().getGameTime() + TIMEOUT_TICKS, rule, discoverySeeds, onPick, null, 0, -1,
                    cleanTitle, actualSource);
            // Build and validate the entire snapshot before replacing the previous session or sending any page.
            clear(player.getUUID());
            OPEN.put(player.getUUID(), session);
            send(player, snapshot.pages());
        } catch (IllegalArgumentException ex) {
            rejectSnapshot(player, ex);
        }
    }

    private static Snapshot snapshot(ServerPlayer player, int id, long snapshotId, String title,
            String source, TargetRule rule, List<? extends LivingEntity> targets) {
        TargetPayloadLimits.checkSource(source);
        LinkedHashMap<UUID, LivingEntity> unique = new LinkedHashMap<>();
        for (LivingEntity target : targets) {
            if (target != null) {
                unique.putIfAbsent(target.getUUID(), target);
            }
        }
        List<String> rows = new ArrayList<>(unique.size());
        List<UUID> uuids = new ArrayList<>(unique.size());
        for (LivingEntity target : unique.values()) {
            if (TargetScopes.matchesNow(player, target, rule)) {
                rows.add(entry(player, target));
                uuids.add(target.getUUID());
            }
        }
        int scope = rule.scope() == TargetRule.Scope.UNLIMITED
                ? TargetPromptPayload.SCOPE_UNLIMITED : TargetPromptPayload.SCOPE_FINITE;
        int meta = TargetPromptPayload.packMeta(rule.kind(), Math.sqrt(rule.maxDistSqr()));
        int simulationDistance = player.getServer().getPlayerList().getSimulationDistance();
        List<String> packed = TargetPayloadLimits.paginateEntities(rows,
                page -> TargetPayloadLimits.envelopeBytes(id, title, 2, meta, source,
                        simulationDistance, snapshotId, page, scope));
        List<TargetPromptPayload> pages = new ArrayList<>(packed.size());
        for (int i = 0; i < packed.size(); i++) {
            pages.add(new TargetPromptPayload(id, title, packed.get(i), 2, meta, source,
                    simulationDistance, snapshotId, i, i == packed.size() - 1, scope,
                    rule.allowCrossDimension(), rule.allowDynamicTargets()));
        }
        return new Snapshot(Set.copyOf(uuids), List.copyOf(pages));
    }

    private static String entry(ServerPlayer requester, LivingEntity target) {
        boolean sameLevel = target.level() == requester.level();
        return target.getId() + "|" + TargetPayloadLimits.display(target.getName().getString())
                + "|" + TargetPayloadLimits.display(detail(target))
                + "|" + readHp(target) + "|" + readMaxHp(target) + "|" + readAtk(target) + "|" + readDef(target)
                + "|" + target.level().dimension().location()
                + "|" + (Bounty.has(target) ? 1 : 0)
                + "|" + BuiltInRegistries.ENTITY_TYPE.getKey(target.getType())
                + "|" + target.getUUID()
                + "|" + (sameLevel ? Math.round(Math.sqrt(target.distanceToSqr(requester))) : -1)
                + "|" + Math.round(target.getX()) + "|" + Math.round(target.getZ())
                + "|" + Marks.layers(target);
    }

    public static void requestOptions(ServerPlayer player, String title, List<String> options, OptionPick onPick) {
        requestOptions(player, title, options, onPick, -1);
    }

    public static void requestOptions(ServerPlayer player, String title, List<String> options,
            OptionPick onPick, int defaultIndex) {
        requestOptions(player, title, options, onPick, defaultIndex, "");
    }

    public static void requestOptions(ServerPlayer player, String title, List<String> options,
            OptionPick onPick, int defaultIndex, String source) {
        Objects.requireNonNull(options, "options");
        Objects.requireNonNull(onPick, "onPick");
        TargetPayloadLimits.require(options.size() <= TargetPayloadLimits.MAX_ROWS, "Too many options");
        TargetPayloadLimits.require(defaultIndex >= -1 && defaultIndex < options.size(), "Invalid default option");
        if (options.isEmpty() || !requesterReady(player)) {
            return;
        }
        int id = nextId();
        String cleanTitle = TargetPayloadLimits.display(title);
        String actualSource = source == null ? "" : source;
        StringBuilder entries = new StringBuilder();
        for (int i = 0; i < options.size(); i++) {
            if (!entries.isEmpty()) {
                entries.append('\n');
            }
            entries.append(OPTION_ID_BASE - i).append('|')
                    .append(TargetPayloadLimits.display(options.get(i))).append('|');
        }
        try {
            TargetPromptPayload prompt = new TargetPromptPayload(id, cleanTitle, entries.toString(), 3,
                    TargetPromptPayload.packMeta(KIND_ANY, 0), actualSource,
                    player.getServer().getPlayerList().getSimulationDistance(), 1L, 0, true,
                    TargetPromptPayload.SCOPE_OPTIONS, false, false);
            Session session = new Session(player, id, 1L, Set.of(),
                    player.level().getGameTime() + TIMEOUT_TICKS, null, null, null, onPick,
                    options.size(), defaultIndex, cleanTitle, actualSource);
            clear(player.getUUID());
            OPEN.put(player.getUUID(), session);
            if (defaultIndex >= 0) {
                TargetTimeouts.arm(player, defaultIndex, session.until(), (sp, index) -> {
                    Session current = OPEN.get(sp.getUUID());
                    // OPEN may already have been removed by the common expiry sweep.
                    if ((current == null || current == session) && requesterReady(sp)) {
                        clear(sp.getUUID());
                        session.onOption().accept(sp, index);
                    }
                });
            }
            PacketDistributor.sendToPlayer(player, prompt);
        } catch (IllegalArgumentException ex) {
            rejectSnapshot(player, ex);
        }
    }

    /** Validate the session and UUID first, then consume before invoking caller-owned side effects. */
    public static void choose(ServerPlayer player, TargetChoosePayload choice) {
        if (choice == null || !requesterReady(player)) {
            return;
        }
        Session session = OPEN.live(player.getUUID(), player.level().getGameTime());
        if (session == null || session.requester() != player || session.id() != choice.id()
                || session.snapshotId() != choice.snapshotId()) {
            return;
        }
        if (choice.targetUuid() == null && choice.entityId() == -1) {
            clear(player.getUUID());
            return;
        }
        if (session.onOption() != null) {
            if (choice.targetUuid() != null || choice.entityId() > OPTION_ID_BASE) {
                return;
            }
            long index = (long) OPTION_ID_BASE - choice.entityId();
            if (index < 0 || index >= session.optionCount()) {
                return;
            }
            clear(player.getUUID());
            session.onOption().accept(player, (int) index);
            return;
        }
        if (choice.targetUuid() == null) {
            return; // Entity sessions never accept option encodings.
        }
        LivingEntity target = TargetScopes.resolveLoaded(player, choice.targetUuid());
        boolean valid = target != null
                && (session.rule().allowDynamicTargets() || session.candidates().contains(choice.targetUuid()))
                && TargetScopes.matchesNow(player, target, session.rule());
        if (!valid) {
            if ("tile:assault".equals(session.source())) {
                if (choice.view() == TargetChoosePayload.VIEW_LIST) {
                    player.displayClientMessage(Component.literal("目标已超出选取范围或已失效，请重新选择"), true);
                }
                refresh(player, session);
            } else {
                clear(player.getUUID());
                invalid(player, choice.view());
            }
            return;
        }
        clear(player.getUUID());
        session.onPick().accept(player, target);
    }

    private static void refresh(ServerPlayer player, Session session) {
        try {
            long nextSnapshot = Math.incrementExact(session.snapshotId());
            // A legacy List request keeps its original discovery domain even when a list is refreshed.
            List<LivingEntity> targets = session.discoverySeeds() == null
                    ? TargetScopes.collect(player, session.rule())
                    : session.discoverySeeds().stream().map(uuid -> TargetScopes.resolveLoaded(player, uuid))
                            .filter(Objects::nonNull).toList();
            Snapshot snapshot = snapshot(player, session.id(), nextSnapshot, session.title(), session.source(),
                    session.rule(), targets);
            Session refreshed = new Session(player, session.id(), nextSnapshot, snapshot.candidates(),
                    session.until(), session.rule(), session.discoverySeeds(), session.onPick(), null, 0, -1,
                    session.title(), session.source());
            OPEN.put(player.getUUID(), refreshed);
            send(player, snapshot.pages());
        } catch (IllegalArgumentException | ArithmeticException ex) {
            rejectSnapshot(player, ex);
        }
    }

    private static void send(ServerPlayer player, List<TargetPromptPayload> pages) {
        for (TargetPromptPayload page : pages) {
            PacketDistributor.sendToPlayer(player, page);
        }
    }

    private static void rejectSnapshot(ServerPlayer player, RuntimeException ex) {
        clear(player.getUUID());
        DiceGameMod.LOGGER.warn("[选目标] 拒绝整个候选快照 player={} reason={}", player.getUUID(), ex.getMessage());
        invalid(player, TargetChoosePayload.VIEW_LIST);
    }

    private static int nextId() {
        int id = NEXT_ID.getAndUpdate(value -> value == Integer.MAX_VALUE ? Integer.MAX_VALUE : value + 1);
        if (id == Integer.MAX_VALUE) {
            throw new IllegalStateException("Target session IDs exhausted");
        }
        return id;
    }

    private static boolean requesterReady(ServerPlayer player) {
        return player != null && player.getServer() != null && !player.isRemoved() && player.isAlive()
                && !player.isSpectator() && !player.hasDisconnected()
                && player.serverLevel().isLoaded(player.blockPosition())
                && player.serverLevel().getEntity(player.getUUID()) == player
                && player.getServer().getPlayerList().getPlayer(player.getUUID()) == player;
    }

    private static void invalid(ServerPlayer player, int view) {
        if (view == TargetChoosePayload.VIEW_LIST) {
            player.displayClientMessage(Component.translatable("text.dice_game.target_invalid"), true);
        }
    }

    public static void clear(UUID playerId) {
        OPEN.remove(playerId);
        TargetTimeouts.disarm(playerId);
    }

    public static boolean cancel(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        boolean had = OPEN.remove(player.getUUID());
        TargetTimeouts.disarm(player.getUUID());
        if (had) {
            DiceGameMod.LOGGER.debug("[选目标] 新骰点打断了上一个未完成的选目标");
        }
        return had;
    }

    public static boolean isOpen(ServerPlayer player) {
        return player != null && OPEN.live(player.getUUID(), player.level().getGameTime()) != null;
    }

    private static String detail(LivingEntity target) {
        if (target instanceof ServerPlayer player) {
            return "玩家 · " + Math.round(player.getHealth()) + "/" + Math.round(player.getMaxHealth());
        }
        return String.format(Locale.ROOT, "%.1f / %.1f", target.getHealth(), target.getMaxHealth());
    }

    private static int readHp(LivingEntity target) {
        ArenaStats.Vitals stats = ArenaStats.get(target);
        return stats != null ? Math.max(0, stats.hp)
                : Math.max(0, (int) Math.ceil(target.getHealth() + Math.max(0f, target.getAbsorptionAmount())));
    }

    private static int readMaxHp(LivingEntity target) {
        ArenaStats.Vitals stats = ArenaStats.get(target);
        return stats != null ? Math.max(1, stats.maxHp) : Math.max(1, (int) Math.ceil(target.getMaxHealth()));
    }

    private static int readAtk(LivingEntity target) {
        ArenaStats.Vitals stats = ArenaStats.get(target);
        if (stats != null) {
            return Math.max(0, stats.atk);
        }
        var attribute = target.getAttribute(Attributes.ATTACK_DAMAGE);
        return attribute == null ? 1 : Math.max(0, (int) Math.ceil(attribute.getValue()));
    }

    private static int readDef(LivingEntity target) {
        ArenaStats.Vitals stats = ArenaStats.get(target);
        if (stats != null) {
            return Math.max(0, stats.def);
        }
        var attribute = target.getAttribute(Attributes.ARMOR);
        return attribute == null ? 0 : Math.max(0, (int) Math.floor(attribute.getValue()));
    }
}
