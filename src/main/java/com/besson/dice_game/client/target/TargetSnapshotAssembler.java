package com.besson.dice_game.client.target;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Single-connection target snapshot state machine. Deliberately has no Minecraft dependency.
 * Call on the client thread and reset on disconnect. Session ids are positive and monotonic
 * within a server connection; snapshot ids are positive and monotonic within a session.
 */
public final class TargetSnapshotAssembler {
    public static final int FINITE = 0;
    public static final int UNLIMITED = 1;
    public static final int OPTIONS = 2;

    public record Metadata(String title, int view, int meta, String source,
                           int simulationDistance, int scope,
                           boolean allowCrossDimension, boolean allowDynamicTargets) {
        public int kind() { return meta & 0xFF; }
        public double range() { return (meta >>> 8) & 0xFFFF; }
    }

    public record Page(int sessionId, long snapshotId, int pageIndex, boolean complete,
                       Metadata metadata, String entries) { }

    public enum Status { IGNORED, BUFFERED, PUBLISHED, REJECTED }

    /** started means previous UI selection must be discarded, even if this page is incomplete. */
    public record Update(Status status, boolean started, Snapshot snapshot) { }

    public static final class Snapshot {
        private final int sessionId;
        private final long snapshotId;
        private final Metadata metadata;
        private final String entries;
        private final Set<UUID> targetUuids;
        // Retained as part of the committed snapshot to check exact duplicate/conflicting pages.
        private final Map<Integer, Page> pages;

        private Snapshot(int sessionId, long snapshotId, Metadata metadata, String entries,
                         Set<UUID> targetUuids, Map<Integer, Page> pages) {
            this.sessionId = sessionId;
            this.snapshotId = snapshotId;
            this.metadata = metadata;
            this.entries = entries;
            this.targetUuids = Set.copyOf(targetUuids);
            this.pages = Map.copyOf(pages);
        }

        public int sessionId() { return sessionId; }
        public long snapshotId() { return snapshotId; }
        public Metadata metadata() { return metadata; }
        public String entries() { return entries; }
        public Set<UUID> targetUuids() { return targetUuids; }
    }

    private int sessionId;
    private long newestSnapshot;
    private Snapshot committed;
    private Pending pending;
    private boolean rejected;
    private boolean dismissed;

    private static final class Pending {
        final Metadata metadata;
        final TreeMap<Integer, Page> pages = new TreeMap<>();
        int last = -1;

        Pending(Metadata metadata) { this.metadata = metadata; }
    }

    public Update accept(Page page) {
        Objects.requireNonNull(page, "page");
        if (page.sessionId() <= 0 || page.snapshotId() <= 0 || page.pageIndex() < 0) {
            return new Update(Status.REJECTED, false, null);
        }
        if (page.sessionId() < sessionId
                || (page.sessionId() == sessionId && page.snapshotId() < newestSnapshot)) {
            return new Update(Status.IGNORED, false, null);
        }
        boolean started = page.sessionId() != sessionId || page.snapshotId() != newestSnapshot;
        if (started) {
            if (page.sessionId() != sessionId) {
                committed = null;
            }
            sessionId = page.sessionId();
            newestSnapshot = page.snapshotId();
            pending = new Pending(page.metadata());
            rejected = false;
            dismissed = false;
        }
        if (rejected || dismissed) {
            return new Update(Status.IGNORED, false, null);
        }
        if (!validPage(page)) {
            return reject(started);
        }
        if (pending == null) {
            // A complete snapshot can be replayed but can never publish twice.
            if (committed != null && page.equals(committed.pages.get(page.pageIndex()))) {
                return new Update(Status.IGNORED, false, null);
            }
            return reject(started);
        }
        if (!pending.metadata.equals(page.metadata())) {
            return reject(started);
        }
        Page previous = pending.pages.get(page.pageIndex());
        if (previous != null) {
            return previous.equals(page)
                    ? new Update(Status.IGNORED, false, null) : reject(started);
        }
        if (pending.last >= 0 && page.pageIndex() > pending.last) {
            return reject(started);
        }
        if (page.complete()) {
            if ((pending.last >= 0 && pending.last != page.pageIndex())
                    || (!pending.pages.isEmpty() && pending.pages.lastKey() > page.pageIndex())) {
                return reject(started);
            }
            pending.last = page.pageIndex();
        }
        pending.pages.put(page.pageIndex(), page);
        // Unique nonnegative indices, no index after last: count == last+1 proves 0..last.
        // Use long arithmetic to avoid a hostile Integer.MAX_VALUE page index wrapping.
        if (pending.last < 0 || pending.pages.size() != (long) pending.last + 1L) {
            return new Update(Status.BUFFERED, started, null);
        }
        LinkedHashMap<UUID, String> byUuid = new LinkedHashMap<>();
        String packed;
        if (pending.metadata.scope() == OPTIONS) {
            packed = pending.pages.get(0).entries();
        } else {
            for (Page part : pending.pages.values()) {
                for (String row : rows(part.entries())) {
                    UUID uuid = UUID.fromString(row.split("\\|", -1)[10]);
                    String old = byUuid.putIfAbsent(uuid, row);
                    if (old != null && !old.equals(row)) {
                        return reject(started);
                    }
                }
            }
            packed = String.join("\n", byUuid.values());
        }
        committed = new Snapshot(sessionId, newestSnapshot, pending.metadata, packed,
                byUuid.keySet(), pending.pages);
        pending = null;
        return new Update(Status.PUBLISHED, started, committed);
    }

    /** False while any newer snapshot is incomplete, rejected, or already submitted/cancelled. */
    public boolean canConfirm(int id, long snapshotId) {
        return !rejected && !dismissed && pending == null && committed != null
                && sessionId == id && newestSnapshot == snapshotId
                && committed.snapshotId() == snapshotId;
    }

    /** Leave a watermark so late duplicate pages cannot reopen a submitted/cancelled picker. */
    public void dismiss(int id, long snapshotId) {
        if (sessionId == id && newestSnapshot == snapshotId) {
            dismissed = true;
            pending = null;
        }
    }

    public Snapshot committed() { return committed; }

    public void reset() {
        sessionId = 0;
        newestSnapshot = 0;
        committed = null;
        pending = null;
        rejected = false;
        dismissed = false;
    }

    private Update reject(boolean started) {
        rejected = true;
        pending = null;
        return new Update(Status.REJECTED, started, null);
    }

    private static List<String> rows(String entries) {
        return entries.isEmpty() ? List.of() : List.of(entries.split("\n", -1));
    }

    private static boolean validPage(Page page) {
        Metadata m = page.metadata();
        if (m == null || m.title() == null || m.source() == null || m.scope() < FINITE
                || m.scope() > OPTIONS || m.kind() > 3 || m.simulationDistance() < 0
                || page.entries() == null || page.entries().length() > 8192
                || page.entries().getBytes(StandardCharsets.UTF_8).length > 16384) {
            return false;
        }
        List<String> lines = rows(page.entries());
        if (lines.size() > 32 || (m.scope() == OPTIONS && (page.pageIndex() != 0 || !page.complete()))) {
            return false;
        }
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.length() > 1024 || line.indexOf('\r') >= 0
                    || line.getBytes(StandardCharsets.UTF_8).length > 4096) {
                return false;
            }
            String[] fields = line.split("\\|", -1);
            try {
                if (m.scope() == OPTIONS) {
                    if (fields.length != 3 || Integer.parseInt(fields[0]) != -1000 - i) {
                        return false;
                    }
                } else {
                    if (fields.length != 15 || Integer.parseInt(fields[0]) < 0
                            || !UUID.fromString(fields[10]).toString().equalsIgnoreCase(fields[10])) {
                        return false;
                    }
                }
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
        return true;
    }
}
