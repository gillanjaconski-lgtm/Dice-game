package com.besson.dice_game.client.target;

/** Fixed production rectangles shared by role-card and tile-option selection lists. */
public final class TargetMetrics {
    private record Bounds(float x, float y, float w, float h, float aspect) {
        float[] px(int sw, int sh) {
            float width = w * sw;
            return new float[]{x * sw, y * sh, width, aspect > 0f ? width / aspect : h * sh};
        }
    }

    private static final Bounds PANEL = new Bounds(0.24f, 0.12f, 0.52f, 0.64f, 0f);
    private static final Bounds ROWS = new Bounds(0.265f, 0.185f, 0.47f, 0.42f, 0f);
    private static final Bounds HINT = new Bounds(0.26f, 0.615f, 0.48f, 0.02f, 0f);
    private static final Bounds CONFIRM = new Bounds(0.555f, 0.668f, 0.13f, 0.045f, 308f / 102f);
    private static final Bounds CANCEL = new Bounds(0.315f, 0.668f, 0.13f, 0.045f, 308f / 102f);

    private TargetMetrics() {
    }

    /** A fresh GUI-pixel rectangle; callers may adjust their local result without mutating defaults. */
    public static float[] rect(String id, int sw, int sh) {
        Bounds bounds = switch (id) {
            case "panel" -> PANEL;
            case "rows" -> ROWS;
            case "hint" -> HINT;
            case "btn_confirm" -> CONFIRM;
            case "btn_cancel" -> CANCEL;
            default -> throw new IllegalArgumentException("Unknown target rectangle: " + id);
        };
        return bounds.px(sw, sh);
    }
}
