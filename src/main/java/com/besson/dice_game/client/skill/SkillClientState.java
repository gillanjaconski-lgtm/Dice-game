package com.besson.dice_game.client.skill;

/**
 * 客户端持有的技能表盘状态（§135，§159 扩成三环）。
 *
 * <p>服务端只在「释放 / 就绪 / 登录 / 持续时间变化」时发一份剩余 tick，
 * 客户端自己每 tick 递减，避免每 tick 同步。</p>
 *
 * <p>三环互斥关系（用户 m16366）：有持续时间的技能没有副技能冷却，反之亦然。</p>
 */
public final class SkillClientState {

    /** 主动技能冷却 */
    public static int remain;
    public static int total;
    /** 自身持续时间（黄圆） */
    public static int durRemain;
    public static int durTotal;
    /** 副技能冷却（浅蓝圆） */
    public static int subRemain;
    public static int subTotal;

    /**
     * 是否已「武装」：收到过第一份带环的包之后一直为 true。
     *
     * <p>§165 修：以前 {@code visible()} 要求 {@code total > 0}，服务端在冷却转完时发的是
     * {@code total = 0}，界面直接消失——于是「冷却结束」既没有空白环也没有呼吸动画，
     * 就绪音效也因为 tick 提前 return 而永远不播。</p>
     */
    private static boolean armed;
    /** 服务端刚把主动冷却清零：留给 SkillHud 播一声就绪音 */
    private static boolean readyPending;

    private SkillClientState() {
    }

    public static void apply(int newRemain, int newTotal,
                             int newDurRemain, int newDurTotal,
                             int newSubRemain, int newSubTotal) {
        boolean wasCooling = remain > 0;
        remain = Math.max(0, newRemain);
        total = Math.max(0, newTotal);
        durRemain = Math.max(0, newDurRemain);
        durTotal = Math.max(0, newDurTotal);
        subRemain = Math.max(0, newSubRemain);
        subTotal = Math.max(0, newSubTotal);
        if (total > 0 || durTotal > 0 || subTotal > 0) {
            armed = true;
        }
        // 「从冷却中转为不冷却」= 就绪，无论服务端发的是 remain=0 还是 total=0
        if (wasCooling && remain <= 0) {
            readyPending = true;
        }
    }

    /** 取走一次「刚就绪」标记（只在拿到的那一帧播音效）。 */
    public static boolean takeReadyPending() {
        boolean v = readyPending;
        readyPending = false;
        return v;
    }

    /** 世界卸载时清空，避免换存档后残留。 */
    public static void clear() {
        apply(0, 0, 0, 0, 0, 0);
        armed = false;
        readyPending = false;
    }

    /** 武装过就一直画（冷却结束也要留在屏幕上显示「已就绪」）。 */
    public static boolean visible() {
        return armed;
    }

    /** 主动冷却是否已经转完（转完时画空白环 + 呼吸金边）。 */
    public static boolean ready() {
        return armed && remain <= 0;
    }

    public static float progress() {
        return ratio(remain, total);
    }

    public static float durProgress() {
        return ratio(durRemain, durTotal);
    }

    public static float subProgress() {
        return ratio(subRemain, subTotal);
    }

    private static float ratio(int value, int max) {
        if (max <= 0) {
            return 0f;
        }
        return Math.max(0f, Math.min(1f, value / (float) max));
    }
}
