package com.besson.dice_game.client;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** 余额变化提示的客户端聚合与右侧帧级平滑滑入/停留/滑出状态。 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class CoinPopupState {

    public static final int ENTER_TICKS = 6;
    public static final int HOLD_TICKS = 120;
    public static final int EXIT_TICKS = 4;

    private static final long ENTER_NANOS = 280_000_000L;   // 0.28s 先快后慢弹出
    private static final long HOLD_NANOS = 6_000_000_000L;  // 6.00s 定格停留（原 3s + 延长 3s）
    private static final long EXIT_NANOS = 220_000_000L;    // 0.22s 先慢后快收回

    private enum Phase {
        ENTER,
        HOLD,
        EXIT
    }

    private static boolean active;
    private static long amount;
    private static long phaseStartNanos;
    private static Phase phase;
    private static double enterFrom = -1.0D;

    private CoinPopupState() {
    }

    /** 合并同向差额；反向差额替换展示内容并重新执行平滑进入。 */
    public static void addDelta(long delta, double previousOffset) {
        if (delta == 0L) {
            return;
        }
        long now = System.nanoTime();
        if (!active) {
            amount = delta;
            active = true;
            phase = Phase.ENTER;
            phaseStartNanos = now;
            enterFrom = -1.0D;
            return;
        }

        advance(now);
        if (!active) {
            amount = delta;
            active = true;
            phase = Phase.ENTER;
            phaseStartNanos = now;
            enterFrom = -1.0D;
            return;
        }

        if (sameDirection(amount, delta)) {
            amount = saturatedAdd(amount, delta);
            if (phase == Phase.EXIT) {
                phase = Phase.ENTER;
                phaseStartNanos = now;
                enterFrom = previousOffset;
            } else if (phase == Phase.HOLD) {
                phaseStartNanos = now;
            }
            return;
        }

        amount = delta;
        phase = Phase.ENTER;
        phaseStartNanos = now;
        enterFrom = previousOffset;
    }

    public static boolean isActive() {
        if (!active) {
            return false;
        }
        advance(System.nanoTime());
        return active;
    }

    public static long amount() {
        return amount;
    }

    /** 以像素返回右侧滑动偏移，入场使用 easeOutQuint、退场使用 easeInCubic。 */
    public static double slideOffset(int popupWidth) {
        if (!active) {
            return 0.0D;
        }
        long now = System.nanoTime();
        advance(now);
        if (!active || phase == Phase.HOLD) {
            return 0.0D;
        }
        int distance = Math.max(0, popupWidth) + 18;
        if (phase == Phase.ENTER) {
            double t = Math.min(1.0D, Math.max(0.0D, (now - phaseStartNanos) / (double) ENTER_NANOS));
            double eased = 1.0D - Math.pow(1.0D - t, 5.0D);
            return (enterFrom < 0.0D ? distance : enterFrom) * (1.0D - eased);
        }
        double t = Math.min(1.0D, Math.max(0.0D, (now - phaseStartNanos) / (double) EXIT_NANOS));
        return distance * t * t * t;
    }

    private static void advance(long now) {
        if (!active || phase == null) {
            return;
        }
        long dt = now - phaseStartNanos;
        if (phase == Phase.ENTER && dt >= ENTER_NANOS) {
            phase = Phase.HOLD;
            phaseStartNanos += ENTER_NANOS;
            dt = now - phaseStartNanos;
        }
        if (phase == Phase.HOLD && dt >= HOLD_NANOS) {
            phase = Phase.EXIT;
            phaseStartNanos += HOLD_NANOS;
            dt = now - phaseStartNanos;
        }
        if (phase == Phase.EXIT && dt >= EXIT_NANOS) {
            reset();
        }
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (Minecraft.getInstance().level == null) {
            reset();
        } else if (active) {
            advance(System.nanoTime());
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        reset();
    }

    public static void reset() {
        active = false;
        amount = 0L;
        phaseStartNanos = 0L;
        phase = null;
        enterFrom = -1.0D;
    }

    private static boolean sameDirection(long a, long b) {
        return (a > 0L && b > 0L) || (a < 0L && b < 0L);
    }

    private static long saturatedAdd(long a, long b) {
        try {
            return Math.addExact(a, b);
        } catch (ArithmeticException ignored) {
            return b > 0L ? Long.MAX_VALUE : Long.MIN_VALUE;
        }
    }
}
