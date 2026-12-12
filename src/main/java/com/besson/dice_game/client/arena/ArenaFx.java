package com.besson.dice_game.client.arena;

import com.besson.dice_game.battle.BattleState;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

import com.besson.dice_game.DiceGameMod;

/**
 * 星斗场特效：打牌星光、胜利彩带、击飞边缘反冲、屏幕震动。
 *
 * <p>只负责生成与绘制，状态存放在 {@link BattleState} 的粒子列表里。</p>
 */
public final class ArenaFx {

    private static final ResourceLocation STAR = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "textures/gui/arena2/star.png");

    private static final int[] CONFETTI_COLORS = {
            0xFFFF78C8, 0xFF66E0FF, 0xFFFFE066, 0xFF8CFF99, 0xFFFF9B5C
    };

    private final BattleState S;

    public ArenaFx(BattleState state) {
        this.S = state;
    }

    // ------------------------------------------------------------------
    // 生成
    // ------------------------------------------------------------------

    /** 打牌：18 颗星光四散（0.3s，无重力） */
    public void spawnSparks(float cx, float cy) {
        long now = System.nanoTime();
        for (int i = 0; i < 18; i++) {
            double ang = Math.random() * Math.PI * 2;
            float spd = 110f + (float) Math.random() * 240f;
            S.sparks.add(new float[]{
                    cx, cy,
                    (float) Math.cos(ang) * spd,
                    (float) Math.sin(ang) * spd - 40f,
                    now, 6f + (float) Math.random() * 16f});
        }
    }

    /** 胜利：中央区域飘落 56 片彩带 */
    public void spawnConfetti(int width) {
        long now = System.nanoTime();
        for (int i = 0; i < 56; i++) {
            float x = width * 0.5f + (float) (Math.random() - 0.5) * width * 0.42f;
            float y = -20f - (float) Math.random() * 120f;
            float vx = (float) (Math.random() - 0.5) * 90f;
            float vy = 90f + (float) Math.random() * 130f;
            float size = 10f + (float) Math.random() * 18f;
            float color = (int) (Math.random() * CONFETTI_COLORS.length);
            S.confetti.add(new float[]{x, y, vx, vy, now + (long) (Math.random() * 400), size, color});
        }
    }

    /** 击飞出屏：白色反方向冲击粒子 */
    public void spawnShock(float x, float y) {
        float back = (float) Math.toRadians(155);
        for (int i = 0; i < 34; i++) {
            float spread = (float) ((Math.random() - 0.5) * Math.toRadians(46));
            float a2 = back + spread;
            float spd = 340f + (float) Math.random() * 720f;
            float jx = (float) (Math.random() - 0.5) * 26f;
            float jy = (float) (Math.random() - 0.5) * 26f;
            float life = 0.26f + (float) Math.random() * 0.26f;
            S.shockFx.add(new float[]{
                    x + jx, y + jy,
                    (float) Math.cos(a2) * spd, (float) Math.sin(a2) * spd,
                    System.nanoTime(), 6f + (float) Math.random() * 20f, life});
        }
    }

    // ------------------------------------------------------------------
    // 绘制
    // ------------------------------------------------------------------

    public void renderSparks(GuiGraphics g) {
        if (S.sparks.isEmpty()) {
            return;
        }
        long now = System.nanoTime();
        for (int i = S.sparks.size() - 1; i >= 0; i--) {
            float[] sp = S.sparks.get(i);
            float age = (now - (long) sp[4]) / 1_000_000_000f;
            if (age >= 0.30f) {
                S.sparks.remove(i);
                continue;
            }
            float x = sp[0] + sp[2] * age;
            float y = sp[1] + sp[3] * age;
            float a = 1f - age / 0.30f;
            float sz = sp[5] * (0.6f + 0.8f * a);
            g.setColor(1f, 1f, 1f, a);
            g.blit(STAR, Math.round(x - sz / 2), Math.round(y - sz / 2),
                    0f, 0f, Math.round(sz), Math.round(sz), Math.round(sz), Math.round(sz));
            g.setColor(1f, 1f, 1f, 1f);
        }
    }

    public void renderConfetti(GuiGraphics g) {
        if (S.confetti.isEmpty()) {
            return;
        }
        long now = System.nanoTime();
        for (int i = S.confetti.size() - 1; i >= 0; i--) {
            float[] cf = S.confetti.get(i);
            float age = (now - (long) cf[4]) / 1_000_000_000f;
            if (age < 0f) {
                continue;
            }
            if (age >= 3.0f) {
                S.confetti.remove(i);
                continue;
            }
            float x = cf[0] + cf[2] * age;
            float y = cf[1] + cf[3] * age;
            float a = Math.min(1f, (3.0f - age) / 0.6f);
            float sz = cf[5];
            int col = CONFETTI_COLORS[((int) cf[6]) % CONFETTI_COLORS.length];
            g.setColor(((col >> 16) & 0xFF) / 255f, ((col >> 8) & 0xFF) / 255f, (col & 0xFF) / 255f, a);
            g.blit(STAR, Math.round(x - sz / 2), Math.round(y - sz / 2),
                    0f, 0f, Math.round(sz), Math.round(sz), Math.round(sz), Math.round(sz));
            g.setColor(1f, 1f, 1f, 1f);
        }
    }

    public void renderShock(GuiGraphics g) {
        if (S.shockFx.isEmpty()) {
            return;
        }
        long now = System.nanoTime();
        for (int i = S.shockFx.size() - 1; i >= 0; i--) {
            float[] sp = S.shockFx.get(i);
            float life = sp.length > 6 ? sp[6] : 0.45f;
            float age = (now - (long) sp[4]) / 1_000_000_000f;
            if (age >= life) {
                S.shockFx.remove(i);
                continue;
            }
            float k = age / life;
            float x = sp[0] + sp[2] * age * (1f - 0.5f * k);
            float y = sp[1] + sp[3] * age * (1f - 0.5f * k);
            float a = 1f - k;
            float sz = sp[5] * (1f - 0.4f * k);
            g.setColor(1f, 1f, 1f, a);
            g.blit(STAR, Math.round(x - sz / 2), Math.round(y - sz / 2),
                    0f, 0f, Math.round(sz), Math.round(sz), Math.round(sz), Math.round(sz));
            g.setColor(1f, 1f, 1f, 1f);
        }
    }
}
