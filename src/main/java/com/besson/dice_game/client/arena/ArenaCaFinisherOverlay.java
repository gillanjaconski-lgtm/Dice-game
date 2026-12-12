package com.besson.dice_game.client.arena;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.battle.BattleState;
import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * 星斗场「CA 月牙醉崩」击杀终结演出 —— 超大号「劇終」（零 GeckoLib 依赖）。
 *
 * <h3>触发条件（三个条件全部满足才弹出，缺一不弹）</h3>
 * <ol>
 *   <li>当前招式是 CA（{@code KongfuTrigger.CA.id()}）且未闪避；</li>
 *   <li><b>服务端权威</b>判定「本次实际值来自 CA 击杀守方」（{@code BattleState#caKill}，
 *       由 {@code ArenaVitalsPayload.caKill} 下发，只有 {@code ArenaBattle#settleCa()} 的
 *       击杀分支为真）—— 普通 CA 未击杀 / 爆回 / 普攻一律为 false；</li>
 *   <li>CA 电影舞台时间轴已走到<b>最后一次扯喉（伤害结算镜头 S15）的主伤害节点</b>
 *       （{@code mainDamageSeconds = 9.18s}，见 {@code cinematics/ca.json}）。</li>
 * </ol>
 *
 * <h3>镜头时机</h3>
 * <p>19 镜时间轴里三段扯喉是 S14a（8.52..8.76s）、S14b（8.78..8.98s）、<b>S15（9.00..9.96s）</b>，
 * 其中 S15 才是「最后一次扯喉 / 唯一权威主伤害结算镜头」，主伤害节点 9.18s。
 * 「劇終」在 {@code 9.18s} 这一帧出现，完整停留到 S16 收招结束（10.86s）后再平滑淡出，
 * <b>不拦截、不延迟任何后续退场流程</b>（只是纯 2D 叠加层，不参与状态机）。</p>
 *
 * <h3>视觉（★ 2026-12 本次调整）</h3>
 * <ul>
 *   <li><b>无任何触发闪光</b>：删除了原先砸下前的墨色压暗 + 白色冲击闪，也删除了上下赤红渐变带与赤红描边，
 *       只保留纯「白字 + 一圈黑色描边」。</li>
 *   <li><b>只保留主标题「劇終」</b>：删除了触发时蹦出来的单独「终」字朱红印章。</li>
 *   <li><b>出场动画 = 从中间横向展开</b>：最开始只是屏幕中央窄窄的一条，
 *       {@value #SPREAD_SEC}s 内向左右横向展开到完整宽度（宽度 0 → 100%，高度不变），之后定格。</li>
 *   <li>字样用 MC 内置中文字形放大绘制（不引入任何第三方字体资源），纯白主体 + 8 向黑色描边。</li>
 * </ul>
 */
@OnlyIn(Dist.CLIENT)
public final class ArenaCaFinisherOverlay {

    /** 主标题字样（MC 内置字体即可渲染，无需额外字形资源）。 */
    private static final String TEXT = "劇終";

    /** 「劇終」从出现到完全淡出的总时长（秒）。 */
    private static final float TOTAL_SEC = 1.62f;
    /** 出场动画：从中间窄条向左右横向展开到完整宽度的时长（秒）。 */
    private static final float SPREAD_SEC = 0.10f;
    /** 淡出起始时刻（秒）。 */
    private static final float FADE_START_SEC = 1.10f;

    // 白 / 黑（主体纯白，外围一层黑色描边）
    private static final int WHITE = 0xFFFFFFFF;
    private static final int BLACK = 0xFF000000;

    /** 「劇終」已锁存的起始时刻（nanoTime）；0 = 未触发。 */
    private static long startNs;
    /** 已锁存的触发轮次标记，避免同一次 CA 重复起播。 */
    private static long lastKongfuStartMs;
    /** 已锁存的触发会话标识，跨场战斗不串台。 */
    private static int lastSessionKey;

    private ArenaCaFinisherOverlay() {
    }

    /** 主动清空（会话重置 / 资源热重载时与 {@code ArenaCaCinematics.invalidate()} 一起调用）。 */
    public static void invalidate() {
        startNs = 0L;
        lastKongfuStartMs = 0L;
        lastSessionKey = 0;
    }

    /**
     * 当前是否应判定为「CA 击杀守方」。
     *
     * @param caElapsedSec CA 电影舞台已播秒数（Iris 世界舞台与 GUI 舞台同源）
     */
    public static boolean isCaKillFinisher(BattleState S, float caElapsedSec) {
        return S != null
                && S.caKill                       // 服务端权威：本次实际值来自 CA 击杀守方
                && (!S.dodged || S.koiCounterBakkai)
                && S.attackAnimId != null
                && com.besson.dice_game.combat.KongfuTrigger.CA.id().equals(S.attackAnimId)
                && caElapsedSec >= 0f;
    }

    /**
     * 在 GUI 最上层绘制「劇終」终结演出。
     *
     * <p>必须在 CA 电影后期（黑白 PostChain + 电影黑边）之后调用，且在血条 / 伤害数字之后调用，
     * 这样「劇終」永远清晰不被遮挡，且 Iris 世界舞台与普通 GUI 舞台两条路径都能吃到。</p>
     *
     * @param caElapsedSec CA 电影舞台已播秒数
     * @param mainDamageSec 「最后一次扯喉」主伤害节点（ca.json 的 {@code mainDamageSeconds}）
     */
    public static void draw(GuiGraphics g, int w, int h, BattleState S,
                            float caElapsedSec, float mainDamageSec) {
        if (w <= 0 || h <= 0 || S == null) {
            return;
        }
        if (!isCaKillFinisher(S, caElapsedSec)) {
            return;
        }
        if (caElapsedSec < mainDamageSec - 0.01f) {
            return;   // 还没到「最后一次扯喉」的伤害结算节点
        }

        // 锁存触发时刻：只按「本次 CA 起播时刻 + 会话」触发一次，绝不重复起播
        int sessionKey = System.identityHashCode(S);
        if (startNs == 0L || lastKongfuStartMs != S.kongfuStartMs || lastSessionKey != sessionKey) {
            startNs = System.nanoTime();
            lastKongfuStartMs = S.kongfuStartMs;
            lastSessionKey = sessionKey;
            DiceGameMod.LOGGER.info("[星斗场] CA 击杀守方 → 触发「劇終」终结演出");
        }

        float t = (System.nanoTime() - startNs) / 1_000_000_000f;
        if (t < 0f || t >= TOTAL_SEC) {
            return;
        }

        // ---- 出场动画：从中间窄窄的一条向左右横向展开到完整宽度（0.1s，线性展开） ----
        float spreadK = Math.max(0f, Math.min(1f, t / SPREAD_SEC));

        // ---- 淡出 ----
        float alpha = 1f;
        if (t > FADE_START_SEC) {
            float fk = (t - FADE_START_SEC) / (TOTAL_SEC - FADE_START_SEC);
            alpha = Math.max(0f, 1f - fk * fk * (3f - 2f * fk));
        }
        if (alpha <= 0.01f) {
            return;
        }

        drawTitle(g, w, h, spreadK, alpha);
    }

    /**
     * 超大号「劇終」：纯白主体 + 外围一层黑色描边；{@code spreadK} ∈ [0, 1] 控制从中间向左右的展开进度
     * （0 = 屏幕中央一条窄缝，1 = 完整宽度），展开期间文字水平压扁、位置始终居中，高度不变。
     */
    private static void drawTitle(GuiGraphics g, int w, int h, float spreadK, float alpha) {
        Font font = net.minecraft.client.Minecraft.getInstance().font;
        if (font == null) {
            return;
        }
        // 目标字高：两个字的超大字样，宽度不超过屏宽 78%
        float baseH = Math.max(24f, h * 0.42f);
        float unit = baseH / 9f;                 // MC 中文字形实际约 9px 高 → 每像素对应的屏幕像素
        float maxUnit = (w * 0.78f) / Math.max(1f, font.width(TEXT));
        unit = Math.min(unit, maxUnit);
        float s = unit;
        float cx = w * 0.5f;
        float cy = h * 0.47f;

        int a255 = Math.round(255f * alpha);
        PoseStack p = g.pose();
        p.pushPose();
        try {
            p.translate(cx, cy, 0f);
            // 横向展开：X 方向从「窄窄的一条」线性放大到 1.0（完整宽度），Y 方向始终不变
            float sx = Math.max(0.012f, spreadK);
            p.scale(s * sx, s, 1f);
            float ox = -font.width(TEXT) / 2f;
            float oy = -font.lineHeight / 2f;

            // 1) 外围一层黑色描边（8 向 + 稍远一圈，保证在任意底色上都清晰）
            int ink = (a255 << 24) | (BLACK & 0x00FFFFFF);
            float r1 = 0.45f;
            float r2 = 0.90f;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    if (dx == 0 && dy == 0) {
                        continue;
                    }
                    g.drawString(font, TEXT, ox + dx * r2, oy + dy * r2, ink, false);
                }
            }
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    if (dx == 0 && dy == 0) {
                        continue;
                    }
                    g.drawString(font, TEXT, ox + dx * r1, oy + dy * r1, ink, false);
                }
            }
            // 2) 主体：纯白
            g.drawString(font, TEXT, ox, oy, (a255 << 24) | (WHITE & 0x00FFFFFF), false);
        } finally {
            p.popPose();
        }
    }
}
