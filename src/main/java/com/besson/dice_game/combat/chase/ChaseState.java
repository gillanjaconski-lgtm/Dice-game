package com.besson.dice_game.combat.chase;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.LivingEntity;

/** Persistent remaining-tick ledger; lifecycle and visible potion are coordinated separately. */
public final class ChaseState {
    static final String KEY = "dice_game_pursuit";
    private static final String LEGACY_KEY = "dice_game_chase";
    private ChaseState() {}

    public record SourceRef(UUID holderId, UUID epoch, UUID ownerId, long generation, long order) {}
    public record Entry(SourceRef ref, int remainingTicks) {}

    private static CompoundTag root(LivingEntity holder) {
        CompoundTag data = holder.getPersistentData();
        if (!data.contains(KEY, Tag.TAG_COMPOUND)) {
            CompoundTag root = new CompoundTag();
            root.putUUID("epoch", UUID.randomUUID());
            root.putLong("nextGeneration", 1);
            root.putLong("nextOrder", 1);
            root.put("sources", new ListTag());
            data.put(KEY, root);
        }
        CompoundTag root = data.getCompound(KEY);
        if (!root.hasUUID("epoch")) root.putUUID("epoch", UUID.randomUUID());
        return root;
    }

    static boolean hasLedger(LivingEntity holder) {
        return holder.getPersistentData().contains(KEY, Tag.TAG_COMPOUND);
    }

    static List<Entry> entries(LivingEntity holder) {
        if (!hasLedger(holder)) return List.of();
        CompoundTag root = root(holder);
        ListTag list = root.getList("sources", Tag.TAG_COMPOUND);
        List<Entry> result = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            CompoundTag item = list.getCompound(i);
            if (!item.hasUUID("owner") || item.getInt("remaining") <= 0) continue;
            result.add(new Entry(new SourceRef(holder.getUUID(), root.getUUID("epoch"),
                    item.getUUID("owner"), item.getLong("generation"), item.getLong("order")),
                    item.getInt("remaining")));
        }
        result.sort(Comparator.comparingLong(e -> e.ref().order()));
        return List.copyOf(result);
    }

    static void save(LivingEntity holder, List<Entry> entries) {
        ListTag list = new ListTag();
        for (Entry entry : entries) {
            if (entry.remainingTicks() <= 0) continue;
            CompoundTag item = new CompoundTag();
            item.putUUID("owner", entry.ref().ownerId());
            item.putLong("generation", entry.ref().generation());
            item.putLong("order", entry.ref().order());
            item.putInt("remaining", entry.remainingTicks());
            list.add(item);
        }
        root(holder).put("sources", list);
    }

    static List<SourceRef> put(LivingEntity holder, UUID owner, int ticks, int maximum) {
        List<Entry> entries = new ArrayList<>(entries(holder));
        for (int i = 0; i < entries.size(); i++) {
            Entry old = entries.get(i);
            if (old.ref().ownerId().equals(owner)) {
                entries.set(i, new Entry(old.ref(), Math.max(old.remainingTicks(), ticks)));
                save(holder, entries);
                return List.of();
            }
        }
        List<SourceRef> removed = new ArrayList<>();
        while (entries.size() >= maximum) removed.add(entries.remove(0).ref());
        CompoundTag root = root(holder);
        long generation = Math.max(1, root.getLong("nextGeneration"));
        long order = Math.max(1, root.getLong("nextOrder"));
        // An epoch rollover prevents long overflow from ever resurrecting an old token.
        if (generation == Long.MAX_VALUE || order == Long.MAX_VALUE) {
            removed.addAll(entries.stream().map(Entry::ref).toList());
            entries.clear();
            root.putUUID("epoch", UUID.randomUUID());
            generation = order = 1;
        }
        root.putLong("nextGeneration", generation + 1);
        root.putLong("nextOrder", order + 1);
        entries.add(new Entry(new SourceRef(holder.getUUID(), root.getUUID("epoch"), owner,
                generation, order), Math.max(1, ticks)));
        save(holder, entries);
        return removed;
    }

    static List<SourceRef> decrement(LivingEntity holder, boolean cancelledExpiry) {
        List<Entry> kept = new ArrayList<>();
        List<SourceRef> expired = new ArrayList<>();
        for (Entry e : entries(holder)) {
            int remaining = e.remainingTicks() - 1;
            if (remaining <= 0 && cancelledExpiry) remaining = 1;
            if (remaining <= 0) expired.add(e.ref());
            else kept.add(new Entry(e.ref(), remaining));
        }
        save(holder, kept);
        return expired;
    }

    static boolean paused(LivingEntity holder) {
        return hasLedger(holder) && root(holder).getBoolean("paused");
    }

    static void paused(LivingEntity holder, boolean value) {
        if (hasLedger(holder)) root(holder).putBoolean("paused", value);
    }

    static void clear(LivingEntity holder) {
        holder.getPersistentData().remove(KEY);
        holder.getPersistentData().remove(LEGACY_KEY);
        // New application creates a new epoch; same-tick remove/re-add cannot match old refs.
    }
}
