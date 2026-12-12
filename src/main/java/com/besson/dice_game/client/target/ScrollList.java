package com.besson.dice_game.client.target;

/**
 * 列表滚动状态（滚轮 + 按住拖动）。
 *
 * <p>选目标列表、选项列表都要能滚：候选多的时候一行行挤到 11px 就没法看了。
 * 这里只维护「滚了多远」和「这次按下是点击还是拖动」，几何由调用方算。</p>
 *
 * <p>用法：</p>
 * <ol>
 *   <li>按下时 {@link #begin(double, double, double)}；</li>
 *   <li>移动时 {@link #dragTo(double)}；</li>
 *   <li>松开时 {@link #end()}，返回 true 表示这串动作算拖动、不要当成点击；</li>
 *   <li>渲染时用 {@link #scroll()} 作为纵向偏移，滚轮用 {@link #wheel(double, double, double, double)}。</li>
 * </ol>
 */
final class ScrollList {

    /** 超过这么多像素的位移才算拖动（避免手抖把点击吃掉） */
    private static final double DRAG_THRESHOLD = 3.0;

    private double scroll;
    private double startY;
    private double startScroll;
    private boolean dragging;
    private boolean moved;

    double scroll() {
        return scroll;
    }

    /** 滚轮：signedDy 是 MC 给的滚轮方向（向下为正），step 是一格滚多少像素 */
    void wheel(double signedDy, double step, double contentH, double viewH) {
        setScroll(scroll - signedDy * step, contentH, viewH);
    }

    void setScroll(double value, double contentH, double viewH) {
        double max = Math.max(0.0, contentH - viewH);
        scroll = Math.max(0.0, Math.min(max, value));
    }

    /** 在列表区域内按下 */
    void begin(double my) {
        startY = my;
        startScroll = scroll;
        dragging = true;
        moved = false;
    }

    boolean isDragging() {
        return dragging;
    }

    /**
     * 拖动到 my。
     *
     * @return true 表示已经开始拖动（位移超过阈值）
     */
    boolean dragTo(double my, double contentH, double viewH) {
        if (!dragging) {
            return false;
        }
        double delta = my - startY;
        if (!moved && Math.abs(delta) < DRAG_THRESHOLD) {
            return false;
        }
        moved = true;
        setScroll(startScroll - delta, contentH, viewH);
        return true;
    }

    /** 松开；返回 true = 这次算拖动（调用方不要当成点击） */
    boolean end() {
        boolean wasDrag = moved;
        dragging = false;
        moved = false;
        return wasDrag;
    }

    /** 列表内容变化（比如新的候选列表）时归零 */
    void reset() {
        scroll = 0;
        dragging = false;
        moved = false;
    }

    /** 让第 index 行整行可见（键盘上下选的时候用） */
    void reveal(int index, double rowH, double contentH, double viewH) {
        double top = index * rowH;
        double bottom = top + rowH;
        if (top < scroll) {
            setScroll(top, contentH, viewH);
        } else if (bottom > scroll + viewH) {
            setScroll(bottom - viewH, contentH, viewH);
        }
    }
}
