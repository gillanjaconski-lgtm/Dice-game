package com.besson.dice_game.client.arena;

import java.util.Map;

/**
 * Immutable production geometry for the battle screen, in GUI-scaled screen fractions.
 * Character-bound rectangles are offsets from the head or feet; ArenaGeometry adds the
 * live character anchor. No file loading, mutable component list or editor state is involved.
 */
public final class ArenaMetrics {
    public enum Anchor { TOP_LEFT, CENTER_X, CENTER, BOTTOM_CENTER, TOP_CENTER }

    /** Geometry only: aspect is height / width, square uses the screen-height dimension. */
    public record Metric(float x, float y, float w, float h,
                         String bind, String ref, Anchor anchor, boolean square, float aspect) {
    }

    public static final ArenaMetrics STANDARD = new ArenaMetrics();

    private final Map<String, Metric> metrics = Map.ofEntries(
            Map.entry("entity_atk", new Metric(0.36f, 0.63f, 0.08f, 0.30f,
                    "", "feet", Anchor.TOP_CENTER, false, 0f)),
            Map.entry("entity_def", new Metric(0.64f, 0.63f, 0.08f, 0.30f,
                    "", "feet", Anchor.TOP_CENTER, false, 0f)),
            Map.entry("banner_atk", new Metric(0f, -0.090f, 0.22f, 0f,
                    "atk", "head", Anchor.CENTER_X, false, 0.2727f)),
            Map.entry("banner_def", new Metric(0f, -0.090f, 0.22f, 0f,
                    "def", "head", Anchor.CENTER_X, false, 0.2750f)),
            Map.entry("ready_atk", new Metric(0f, 0.070f, 0.10f, 0f,
                    "atk", "feet", Anchor.CENTER_X, false, 0.266f)),
            Map.entry("ready_def", new Metric(0f, 0.070f, 0.10f, 0f,
                    "def", "feet", Anchor.CENTER_X, false, 0.266f)),
            Map.entry("energy_ring", new Metric(0.088f, 0.855f, 0f, 0.175f,
                    "", "feet", Anchor.CENTER, true, 0f)),
            Map.entry("timer_ring", new Metric(0.925f, 0.125f, 0f, 0.145f,
                    "", "feet", Anchor.CENTER, true, 0f)),
            Map.entry("btn", new Metric(0.915f, 0.855f, 0f, 0.180f,
                    "", "feet", Anchor.CENTER, true, 0f)),
            Map.entry("hint", new Metric(0.5f, 0.055f, 0.34f, 0.045f,
                    "", "feet", Anchor.CENTER, false, 0f)));

    private ArenaMetrics() {
    }

    /** Read-only metric; unknown optional slots have no geometry. */
    public Metric metric(String id) {
        return id == null ? null : metrics.get(id);
    }

    /** Fresh pixel rectangle {x, y, w, h}; bound rectangles remain offsets until anchored. */
    public float[] px(String id, int sw, int sh) {
        Metric e = metric(id);
        if (e == null) {
            return new float[]{0, 0, 0, 0};
        }
        float x = e.x() * sw;
        float y = e.y() * sh;
        float w = e.w() * sw;
        float h = e.h() * sh;
        if (e.square()) {
            if (h <= 0f) {
                h = e.w() * sh;
            }
            w = h;
        }
        if (e.aspect() > 0f) {
            h = w * e.aspect();
        }
        switch (e.anchor()) {
            case CENTER_X, TOP_CENTER -> x -= w / 2f;
            case CENTER -> {
                x -= w / 2f;
                y -= h / 2f;
            }
            case BOTTOM_CENTER -> {
                x -= w / 2f;
                y -= h;
            }
            case TOP_LEFT -> {
            }
        }
        return new float[]{x, y, w, h};
    }
}
