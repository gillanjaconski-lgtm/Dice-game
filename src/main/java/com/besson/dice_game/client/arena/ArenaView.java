package com.besson.dice_game.client.arena;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.battle.BattleState;
import com.besson.dice_game.battle.BattleState.Phase;
import com.besson.dice_game.client.BitmapFont;
import com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge;
import com.besson.dice_game.client.compat.iris.ArenaIrisStageController;
import com.besson.dice_game.net.ArenaActorSnapshot;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;

/**
 * 星斗场绘制：标示牌数值、生命槽（后续会继续吸收骰子/角色/入场）。
 */
public final class ArenaView {

    private static final String BASE = "textures/gui/arena2/";
    private static final float DICE_ROLL = 0.50f;    private static final float INTRO_GROW = 0.35f;
    private static final float INTRO_SHRINK = 0.45f;
    /**
     * ★ 2026-11-23（用户要求 1）：模型脚底与绘制地面之间的小缝隙补偿（像素，正值=向下挪）。
     * 想更贴地把这个值调大，浮空就调小。
     */
    // ★ 2026-11-23：脚底贴地补偿（用户要求：上移量为上次下降 6px 的 50% → 3px）
    private static final float ENTITY_FOOT_FIX_PX = 3f;
    /**
     * GUI 3D 实体渲染深度基准（MC 1.21.1 GUI 正交深度空间 z∈[0..9000+]，2D 背景/地台在 z=0）。
     * 抬升至 250f 避免大招旋转/伸展时负 Z 顶点穿入 z=0 平面被深度测试裁切；
     * 双实体绘制完成后 ArenaBattleRenderer 会清深度，不遮挡后续 2D HUD。
     */
    private static final float ENTITY_Z = 250f;
    private static final ResourceLocation[] DICE = new ResourceLocation[7];
    private static final ResourceLocation T_STAR = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, BASE + "star.png");
    private static final ResourceLocation HEART_FULL = ResourceLocation.withDefaultNamespace(
            "textures/gui/sprites/hud/heart/full.png");
    private static final ResourceLocation HEART_HALF = ResourceLocation.withDefaultNamespace(
            "textures/gui/sprites/hud/heart/half.png");
    private static final ResourceLocation HEART_CONTAINER = ResourceLocation.withDefaultNamespace(
            "textures/gui/sprites/hud/heart/container.png");
    /** 红心最多画 20 点生命（10 颗），更高的生命只显示数字 */
    private static final int HEART_MAX_HP = 20;

    static {
        for (int i = 1; i <= 6; i++) {
            DICE[i] = ResourceLocation.fromNamespaceAndPath(
                    DiceGameMod.MOD_ID, BASE + "dice/die_" + i + ".png");
        }
    }

    private final BattleState S;
    private final ArenaGeometry geo;
    private boolean geckoSessionDirty;
    /** Frozen six-slot snapshot of whoever really acts this round (K on counter/CA, otherwise the original A); GUI nulls it on round change. */
    @javax.annotation.Nullable
    private ArenaActorSnapshot animationActor;

    /** 当前阶段已过时间（秒） */
    private float pt() {
        return (System.nanoTime() - S.phaseStart) / 1_000_000_000f;
    }

    public ArenaView(BattleState state, ArenaGeometry geometry) {
        this.S = state;
        this.geo = geometry;
    }

    /**
     * GUI wiring: judge passes the frozen actor snapshot of the real attacker of this segment;
     * {@code null} on round change / teardown. Only applied while drawing, always restored afterwards.
     */
    public void setAnimationActor(@javax.annotation.Nullable ArenaActorSnapshot snapshot) {
        this.animationActor = snapshot;
    }

    public void drawTex(GuiGraphics g, String key, float[] r, float alpha) {
        drawTex(g, key, r, alpha, 1f);
    }

    public void drawTex(GuiGraphics g, String key, float[] r, float alpha, float scale) {
        ResourceLocation tex = ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, BASE + key + ".png");
        int w = Math.max(1, Math.round(r[2] * scale));
        int h = Math.max(1, Math.round(r[3] * scale));
        int x = Math.round(r[0] + (r[2] - w) / 2f);
        int y = Math.round(r[1] + (r[3] - h) / 2f);
        if (alpha <= 0.01f) {
            return;
        }
        g.setColor(1f, 1f, 1f, alpha);
        g.blit(tex, x, y, 0f, 0f, w, h, w, h);
        g.setColor(1f, 1f, 1f, 1f);
    }

    public static ResourceLocation rl(String path) {
        return ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, BASE + path + ".png");
    }

    // ---- 受击 / 击飞槽位 ----
    /** 本轮被打飞 / 掉血的槽位：常规是守方；★ 2026-12 守方反击爆回时是<b>攻方</b>（守方留在原位出招）。 */
    private boolean isVictimSlot(String who) {
        return (S.koiCounterBakkai ? "atk" : "def").equals(who);
    }

    /** 头顶攻/守图标 + 基础数值（双方头顶居中对齐；能量槽已迁至左下角己方圆环） */
    public void drawBanner(GuiGraphics g, String who) {
        // ★ 2026-11-23（用户要求 2）：原来「守方已判负就整条不画」导致**攻击前流程里守方蓝色数值直接消失**。
        //   改为只在真正离场（FADE）后不画；DEATH 阶段仍画（要跟着击飞）。
        if (S.defeated && isVictimSlot(who) && S.phase == Phase.FADE) {
            return;
        }
        // 被打飞的一方整条跟着一起飞（与 drawHp / drawEntity 用同一份 fly 偏移）
        float[] fly = isVictimSlot(who) ? geo.defFly() : new float[]{0f, 0f, 0f};
        boolean flying = Math.abs(fly[0]) > 0.5f || Math.abs(fly[1]) > 0.5f;
        PoseStack fp = g.pose();
        if (flying) {
            fp.pushPose();
            fp.translate(fly[0], fly[1], 0f);
            fp.mulPose(Axis.ZP.rotationDegrees(fly[2]));
        }
        try {
            drawBannerInner(g, who);
        } finally {
            if (flying) {
                fp.popPose();
            }
        }
    }

    private void drawBannerInner(GuiGraphics g, String who) {
        float[] r = geo.rect("banner_" + who);
        boolean atk = "atk".equals(who);
        float cy = r[1] + r[3] * 0.5f;
        // 图标作为数值底板：高度按「上下两个数字 + 分隔线」来定，水平居中于角色头顶
        float is = Math.max(12f, r[3] * 0.92f);
        float fh = r[3] * 0.32f;
        float nx = r[0] + r[2] * 0.5f;
        float ny = r[1] + r[3] * 0.10f;
        float ix = nx - is * 0.5f;
        // 双方准备完毕、进入骰点阶段（DICE_A）后隐藏头顶基础数值与底标（改为 drawDice 接管）
        if (S.phase.compareTo(Phase.DICE_A) >= 0) {
            return;
        }
        g.blit(rl3(atk ? "icon_atk" : "icon_def"), Math.round(ix), Math.round(cy - is * 0.5f),
                Math.round(is), Math.round(is), 0f, 0f, 64, 64, 64, 64);
        int base;
        int baseMax;
        if ("atk".equals(who)) {
            // 始终显示上下限；随机结果只在第二轮出现
            base = S.atkAtk + S.playedMin;
            baseMax = S.atkAtk + S.playedMax;
        } else {
            base = S.defDef + S.defPlayedMin;
            baseMax = S.defDef + S.defPlayedMax;
        }
        // 数值变化时：0.1s 放大到 1.25 → 0.1s 缩回
        float pop = 1f;
        long animRef;
        if ("atk".equals(who)) {
            if (base != S.lastMin || baseMax != S.lastMax) {
                S.lastMin = base;
                S.lastMax = baseMax;
                S.bannerAnim = System.nanoTime();
            }
            animRef = S.bannerAnim;
        } else {
            if (base != S.lastDefMin || baseMax != S.lastDefMax) {
                S.lastDefMin = base;
                S.lastDefMax = baseMax;
                S.bannerAnimDef = System.nanoTime();
            }
            animRef = S.bannerAnimDef;
        }
        float bt = (System.nanoTime() - animRef) / 1_000_000_000f;
        if (bt < 0.10f) {
            pop = 1f + 0.40f * (bt / 0.10f);
        } else if (bt < 0.20f) {
            pop = 1.40f - 0.40f * ((bt - 0.10f) / 0.10f);
        }
        float fhDraw = fh * pop;
        float nyDraw = ny - (fhDraw - fh) / 2f;
        BitmapFont.DICE.draw(g, String.valueOf(base), nx, nyDraw, fhDraw, 0xFFFFFFFF, true, 0f);
        float ly = ny + fh + r[3] * 0.06f;
        float lw = r[2] * 0.065f;
        g.fill((int) (nx - lw / 2 - 1), (int) (ly - 1), (int) (nx + lw / 2 + 1), (int) (ly + 4), 0xFFFFFFFF);
        g.fill((int) (nx - lw / 2), (int) ly, (int) (nx + lw / 2), (int) (ly + 2), 0xFF000000);
        BitmapFont.DICE.draw(g, String.valueOf(baseMax), nx, ly + r[3] * 0.14f - (fhDraw - fh) / 2f,
                fhDraw, 0xFFFFFFFF, true, 0f);
    }

    private static ResourceLocation rl3(String path) {
        return ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,
                "textures/gui/arena3/" + path + ".png");
    }

    /** 脚下生命值：原版爱心（满/半/空）+ 数字 */
    public void drawHp(GuiGraphics g, String who, int hp) {
        if (isVictimSlot(who) && S.defeated && S.phase != Phase.DEATH) {
            return;
        }
        int max = Math.max(1, "atk".equals(who) ? S.atkMax : S.defMax);
        int cur = Math.max(0, Math.min(hp, max));
        float[] base = geo.entityBase(who, false);
        float cx = base[0];
        float fy = base[1];
        float[] fly = isVictimSlot(who) ? geo.defFly() : new float[]{0f, 0f, 0f};
        boolean flying = Math.abs(fly[0]) > 0.5f || Math.abs(fly[1]) > 0.5f;
        if (flying) {
            PoseStack fp = g.pose();
            fp.pushPose();
            fp.translate(fly[0], fly[1], 0f);
        }

        int size = Math.max(8, Math.round(geo.height * 0.016f));
        // 红心最多画 20 点生命（10 颗）；超出部分只体现在右侧数字上
        int hearts = (Math.min(max, HEART_MAX_HP) + 1) / 2;
        int step = size;
        int rowW = hearts * step;
        int x0 = Math.round(cx - rowW / 2f);
        int y = Math.round(fy + geo.height * 0.012f);

        for (int i = 0; i < hearts; i++) {
            int x = x0 + i * step;
            int remain = cur - i * 2;
            if (remain >= 2) {
                heart(g, HEART_FULL, x, y, size);
            } else if (remain == 1) {
                heart(g, HEART_HALF, x, y, size);
            }
            // 已损失的生命不画空槽（用户裁定：不要黑色空心）
        }

        // 数字：贴在爱心行右侧，带黑描边
        String txt = String.valueOf(cur);
        float fs = size * 1.15f;
        BitmapFont.HP.drawOutlined(g, txt, x0 + rowW + size * 0.6f, y - size * 0.15f, fs,
                0xFFFFFFFF, 0xFF000000, false);

        if (flying) {
            g.pose().popPose();
        }
    }

    /** 爱心：四向黑描边 + 本体（原版红心那种厚边） */
    private static void heart(GuiGraphics g, ResourceLocation tex, int x, int y, int size) {
        int o = Math.max(1, size / 10);
        g.setColor(0f, 0f, 0f, 1f);
        g.blit(tex, x - o, y, 0f, 0f, size, size, size, size);
        g.blit(tex, x + o, y, 0f, 0f, size, size, size, size);
        g.blit(tex, x, y - o, 0f, 0f, size, size, size, size);
        g.blit(tex, x, y + o, 0f, 0f, size, size, size, size);
        g.setColor(1f, 1f, 1f, 1f);
        g.blit(tex, x, y, 0f, 0f, size, size, size, size);
    }

    public void drawDice(GuiGraphics g, String who) {
        // ★ 2026-11-23（标准流程）：守方盾图标在「守方抉择前」隐藏，抉择后显示；只有真正离场(FADE)才不画。
        if (isVictimSlot(who) && S.defeated && S.phase == Phase.FADE) {
            return;
        }
        if ("atk".equals(who) && geo.focusK() > 0.01f) {
            return;
        }
        // ★ 2026-12：守方选了「反攻（爆回）」时，成败取决于攻方攻击方式是远程还是近战、与骰点无关 ——
        //   整段判定流程不再显示守方骰点与骰点底（盾图标 / result_bg）素材。
        if ("def".equals(who) && S.koiAttackMode > 0) {
            return;
        }
        float local;
        if ("atk".equals(who)) {
            if (S.phase == Phase.DICE_A) {
                local = pt();
            } else if (S.phase.compareTo(Phase.CHOOSE) >= 0) {
                // 从选择阶段起一律保持显示（含 CHOSEN 字幕那 0.5s）
                local = 99f;
            } else {
                return;
            }
            if (S.phase == Phase.SECOND) {
                local = DICE_ROLL + pt();
            }
        } else {
            if (S.phase == Phase.DICE_D) {
                local = pt();
            } else if (S.phase == Phase.SECOND) {
                local = DICE_ROLL + pt();
            } else if (S.phase == Phase.FAILED || S.phase == Phase.DODGED
                    || S.phase.compareTo(Phase.RESOLVE) >= 0) {
                local = 99f;
            } else {
                return;
            }
        }

        float[] b = geo.rect("banner_" + who);
        float[] fly = isVictimSlot(who) ? geo.defFly() : new float[]{0f, 0f, 0f};
        boolean flying = Math.abs(fly[0]) > 0.5f || Math.abs(fly[1]) > 0.5f;
        float cx = b[0] + b[2] / 2f;
        float cy = b[1] + b[3] / 2f;
        if (flying) {
            PoseStack fp = g.pose();
            fp.pushPose();
            fp.translate(cx + fly[0], cy + fly[1], 0f);
            fp.mulPose(Axis.ZP.rotationDegrees(fly[2]));
            fp.translate(-cx, -cy, 0f);
        }

        float size = b[3] * 0.92f;
        float bx = b[0] + (b[2] - size) * 0.5f;
        float by = b[1] + (b[3] - size) / 2f;
        // ★ 2026-11-23（用户要求）：删除旧的「红/蓝底」素材（dice_bg_atk/def），
        //   改为 **剑 / 盾** 图标（icon_atk = 红剑，icon_def = 青盾）。
        g.blit(rl3("icon_" + who), Math.round(bx), Math.round(by),
                0f, 0f, Math.round(size), Math.round(size), Math.round(size), Math.round(size));

        int face;
        float scale = 1f;
        float whiteFlash = 0f;
        float goldGlow = 0f;
        float jitter = 0f;
        float sixElapsed = -1f;
        boolean done = local >= DICE_ROLL;
        if (!done) {
            int tick = (int) (local / 0.05f);
            face = 1 + (tick * 7 + ("atk".equals(who) ? 3 : 5)) % 6;
        } else {
            int val = "atk".equals(who) ? S.atkDice : S.defDice;
            if (S.phase.compareTo(Phase.SECOND) >= 0 && (!S.dodged || S.koiCounterBakkai)) {
                if ("atk".equals(who)) {
                    // 第二轮 = (基础 + 手牌加成 + 骰点)，全力攻击在此总和上 ×1.5
                    int total = S.atkAtk + S.atkCardBonus + S.atkDice;
                    val = S.formulaResult != null ? S.formulaResult.attackTotal()
                            : new com.besson.dice_game.battle.BattleRules(S).breakdown().attackTotal();
                } else if (S.dodgeFailed) {
                    val = 0;
                } else {
                    // 防御：骰点 + 防御基础 + 防御牌浮动
                    val = S.defDef + S.defCardBonus + S.defDice;
                }
            }
            face = val;
            float q = local - DICE_ROLL;
            boolean popOnly = S.phase == Phase.SECOND;
            if (!popOnly && face >= 6) {
                sixElapsed = q;
                // 骰 6（大成功）三段平滑曲线：0~0.09s 弹性冲顶 → 0.09~0.28s 蓄力微震 → 0.28~0.46s 柔滑回落
                if (q < 0.09f) {
                    float u = q / 0.09f;
                    scale = 1.0f + 0.56f * easeOutBack(u, 1.35f);
                    jitter = 4.2f * (0.65f + 0.35f * u);
                } else if (q < 0.28f) {
                    float u = (q - 0.09f) / 0.19f;
                    scale = 1.56f - 0.06f * u + 0.04f * (float) Math.sin(u * Math.PI);
                    jitter = 4.2f * (1f - 0.28f * u);
                } else if (q < 0.46f) {
                    float u = (q - 0.28f) / 0.18f;
                    float ease = easeOutCubic(u);
                    scale = 1.50f - 0.50f * ease;
                    jitter = 3.0f * (1f - ease) * (1f - ease);
                }
                // 参考攻守环消耗闪白（k^2 衰减）：0~0.05s 瞬间推满纯白高光，0.05~0.27s 平方平滑回落
                if (q < 0.05f) {
                    whiteFlash = 0.65f + 0.35f * (q / 0.05f);
                } else if (q < 0.27f) {
                    float k = 1f - (q - 0.05f) / 0.22f;
                    whiteFlash = k * k;
                }
                // 伴随高光退场，柔和过渡到金色辉光并衰减消散
                if (q < 0.44f) {
                    float k = 1f - q / 0.44f;
                    goldGlow = k * k;
                }
            } else if (popOnly || face >= 4) {
                if (q < 0.10f) {
                    scale = 1f + 0.20f * easeOutCubic(q / 0.10f);
                } else {
                    float k = Math.min(1f, (q - 0.10f) / 0.10f);
                    scale = 1.20f - 0.20f * easeOutCubic(k);
                }
            }
        }

        int sz = Math.round(size * 0.72f);
        double shakeClock = sixElapsed >= 0f ? sixElapsed : (System.nanoTime() / 1_000_000_000.0);
        float jx = jitter > 0.01f ? (float) Math.sin(shakeClock * 78.0) * jitter : 0f;
        float jy = jitter > 0.01f ? (float) Math.cos(shakeClock * 102.0) * jitter * 0.85f : 0f;
        float ox = bx + (size - sz) / 2f;
        float oy = by + (size - sz) / 2f;

        if (!done) {
            g.blit(DICE[Math.max(1, Math.min(6, face))], Math.round(ox), Math.round(oy),
                    0f, 0f, sz, sz, sz, sz);
        } else {
            g.blit(rl("dice/result_bg"), Math.round(ox), Math.round(oy), 0f, 0f, sz, sz, sz, sz);
            String faceText = String.valueOf(face);
            float centerX = ox + sz / 2f;
            float baseTopY = oy + sz * 0.10f;
            float txtH = sz * 0.85f * scale;
            float mainY = baseTopY + (sz * 0.85f - txtH) / 2f;

            // 1) 骰 6 抖动阶段：双重视差重影（两侧/反方向相位偏移，随抖动幅度平滑衰减消散）
            if (sixElapsed >= 0f && jitter > 0.05f) {
                float ghostRatio = Math.min(1f, jitter / 4.2f);
                float ghostAlphaBase = ghostRatio * ghostRatio;
                // 重影 A：反方向视差 + 轻微相位滞后（纯白，与重影 B 同色）
                float gx1 = -jx * 1.35f + (float) Math.sin(shakeClock * 78.0 - 0.85) * jitter * 0.55f;
                float gy1 = -jy * 1.15f + (float) Math.cos(shakeClock * 102.0 - 0.85) * jitter * 0.45f;
                float gh1 = txtH * (1.0f + 0.07f * ghostRatio);
                int a1 = Math.max(0, Math.min(255, Math.round(115f * ghostAlphaBase)));
                if (a1 > 2) {
                    BitmapFont.DICE_W.draw(g, faceText, centerX + gx1,
                            baseTopY + (sz * 0.85f - gh1) / 2f + gy1,
                            gh1, (a1 << 24) | 0xFFFFFF, true);
                }
                // 重影 B：同向超前扩展 + 反向相位（纯白凌厉残影）
                float gx2 = jx * 1.55f - (float) Math.sin(shakeClock * 78.0 + 0.95) * jitter * 0.45f;
                float gy2 = jy * 1.25f - (float) Math.cos(shakeClock * 102.0 + 0.95) * jitter * 0.35f;
                float gh2 = txtH * (1.0f + 0.12f * ghostRatio);
                int a2 = Math.max(0, Math.min(255, Math.round(85f * ghostAlphaBase)));
                if (a2 > 2) {
                    BitmapFont.DICE_W.draw(g, faceText, centerX + gx2,
                            baseTopY + (sz * 0.85f - gh2) / 2f + gy2,
                            gh2, (a2 << 24) | 0xFFFFFF, true);
                }
            }

            // 2) 外扩高光辉光（纯白爆发 → 柔和退回金色）
            if (goldGlow > 0.01f || whiteFlash > 0.01f) {
                float glowStrength = Math.max(whiteFlash, goldGlow * 0.72f);
                int glowRgb = lerpRgb(0xFFD84D, 0xFFFFFF, Math.min(1f, whiteFlash * 1.15f));
                for (int i = 2; i >= 1; i--) {
                    float gh = txtH * (1f + 0.14f * i);
                    int ga = Math.max(0, Math.min(255, Math.round((68f * glowStrength) / i)));
                    if (ga > 2) {
                        BitmapFont.DICE_W.draw(g, faceText, centerX + jx,
                                baseTopY + (sz * 0.85f - gh) / 2f + jy,
                                gh, (ga << 24) | glowRgb, true);
                    }
                }
            }

            // 3) 主体数字：先画原色/金色主体，再按 whiteFlash 叠加攻守环风格的纯白闪耀层
            BitmapFont.DICE.draw(g, faceText, centerX + jx, mainY + jy, txtH, 0xFFFFFFFF, true);
            if (whiteFlash > 0.01f) {
                int flashAlpha = Math.max(0, Math.min(255, Math.round(255f * Math.min(1f, whiteFlash * 0.92f))));
                int flashRgb = lerpRgb(0xFFE680, 0xFFFFFF, Math.min(1f, whiteFlash * 1.1f));
                BitmapFont.DICE_W.draw(g, faceText, centerX + jx, mainY + jy, txtH,
                        (flashAlpha << 24) | flashRgb, true);
            }
        }
        if (flying) {
            g.pose().popPose();
        }
    }
    /** Third actor, sampled once by the screen; no participant slot or world entity changes. */
    public void drawPursuit(GuiGraphics g, ArenaChasePresentation.Frame frame) {
        if (frame == null) return;
        var player = frame.actor().player();
        float x = frame.xNorm() * geo.width, y = frame.feetNorm() * geo.height + ENTITY_FOOT_FIX_PX;
        float scale = geo.entityHeight("atk") / (1.8f * 1.12f);
        ArenaMobAttackAnimator.PoseSnapshot snapshot = ArenaMobAttackAnimator.applyPose(player, frame.attack(),
                frame.attacking() ? frame.elapsedSec() : 0f, 0L);
        PoseStack pose = g.pose();
        Minecraft mc = Minecraft.getInstance();
        EntityRenderDispatcher dispatcher = mc.getEntityRenderDispatcher();
        var camera = new org.joml.Quaternionf(dispatcher.cameraOrientation());
        try {
            boolean rendered = !frame.attack().animId().isEmpty() && ArenaGeckoBridge.renderPursuitGui(g, player,
                    x, y, scale, frame.elapsedSec(), frame.attack().animId(), frame.actor().slot(), frame.mirror());
            if (!rendered) {
                g.flush(); pose.pushPose();
                try {
                    pose.translate(x, y, ENTITY_Z + 24);
                    pose.mulPose(new org.joml.Quaternionf().rotateZ((float)Math.PI));
                    pose.mulPose(Axis.YP.rotationDegrees(frame.mirror() ? 56f : -56f));
                    pose.scale(-scale, scale, scale);
                    dispatcher.setRenderShadow(false); Lighting.setupForEntityInInventory(); RenderSystem.enableDepthTest();
                    dispatcher.render(player, 0, 0, 0, 0f, 1f, pose, mc.renderBuffers().bufferSource(), 0xF000F0);
                    mc.renderBuffers().bufferSource().endBatch();
                } finally { pose.popPose(); }
            }
            g.drawCenteredString(mc.font, frame.actor().snapshot().displayName(), (int)x,
                    (int)(y - geo.entityHeight("atk") - 12), 0xFFFFC87A);
        } finally {
            ArenaMobAttackAnimator.restorePose(snapshot);
            dispatcher.overrideCameraOrientation(camera); dispatcher.setRenderShadow(true);
            RenderSystem.setShaderColor(1, 1, 1, 1); RenderSystem.disableDepthTest(); Lighting.setupFor3DItems();
        }
    }

    public void drawEntity(GuiGraphics g, LivingEntity ent, String who, float yaw, float roll, float alpha) {
        if (ent == null) return;
        net.minecraft.world.item.ItemStack main = ent.getMainHandItem(), off = ent.getOffhandItem();
        float attack = ent.attackAnim, previousAttack = ent.oAttackAnim;
        boolean swinging = ent.swinging; int swingTime = ent.swingTime;
        // Acting actor's frozen six slots (K's own gear on counter/CA) live only inside this draw; UUID mismatch = no-op scope.
        try (ArenaRenderActor.EquipmentScope actorScope = ArenaRenderActor.applySnapshotEquipment(ent, animationActor)) {
            if (S.originalAttack != null && ent.getUUID().equals(S.originalAttack.actorId())) {
                ent.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, S.originalAttack.mainHand());
                ent.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, S.originalAttack.offHand());
                // H5：投掷武器脱手回旋飞行期间，单帧隐藏攻方手中对应槽位的武器（允许延续至 DEATH/WAIT_CHAIN，finally 严格还原）
                boolean hasCustom = S.hasPlayerCustomAttackAnim() && ArenaGeckoBridge.isAvailable();
                boolean throwPhase = S.phase == Phase.ATTACK || S.phase == Phase.WAIT_CHAIN
                        || S.phase == Phase.SETTLE || S.phase == Phase.DEATH;
                if ("atk".equals(who) && ArenaThrownWeaponRenderer.shouldHideHeldWeapon(
                        S.originalAttack, throwPhase, S.attackElapsedSec(), hasCustom, S.koiCounterBakkai)) {
                    ent.setItemInHand(S.originalAttack.selectedHand(), net.minecraft.world.item.ItemStack.EMPTY);
                }
            }
            drawEntityScoped(g, ent, who, yaw, roll, alpha);
        } finally {
            ent.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, main);
            ent.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, off);
            ent.attackAnim = attack; ent.oAttackAnim = previousAttack;
            ent.swinging = swinging; ent.swingTime = swingTime;
        }
    }

    private void drawEntityScoped(GuiGraphics g, LivingEntity ent, String who, float yaw, float roll, float alpha) {
        if (ent == null) {
            return;
        }

        if (this.geckoSessionDirty && S.kongfuStartMs == 0L) {
            this.geckoSessionDirty = false;
            ArenaGeckoBridge.resetSession();
        }

        // GeckoLib 4 可选软依赖多动画线：
        // 1) 攻击窗口内（ATTACK → SETTLE → DEATH → FADE）：按服务端下发的 S.attackAnimId 持续播满 totalSeconds 不截断；
        // 2) 备战阶段（INTRO → RESOLVE 或闪避后未播攻击时）：攻方手持常规武器直接定格在对应武器动画第 0 帧起手架势，
        //    进入 ATTACK 后无缝从第 0 帧继续播放，消除切模瞬移。
        // ★ 2026-12：守方锦鲤反击爆回 —— 守方<b>留在守方位置</b>播同一套爆回动画，
        //   但整体在屏幕 X 方向镜像（从右往左），与「自己作为攻方用爆回」严格对称，不再瞬移到攻方位置。
        boolean counterActor = S.koiCounterBakkai && "def".equals(who);
        boolean atkActor = "atk".equals(who);
        byte chipMode = atkActor ? S.atkChipAnimMode : ("def".equals(who) ? S.defChipAnimMode : BattleState.CHIP_ANIM_NONE);
        boolean playingBakkaiOrCa = S.kongfuStartMs != 0L
                && (S.phase == Phase.ATTACK || S.phase == Phase.WAIT_CHAIN || S.phase == Phase.CHASE
                        || S.phase == Phase.SETTLE || S.phase == Phase.DEATH || S.phase == Phase.FADE)
                && (com.besson.dice_game.combat.KongfuTrigger.BAKKAI.id().equals(S.attackAnimId)
                        || ArenaGeckoBridge.isCaAnim(S.attackAnimId));
        boolean allowGeckoForSlot = (chipMode == BattleState.CHIP_ANIM_NONE) || playingBakkaiOrCa;
        if (KONGFU_LINE && allowGeckoForSlot && (atkActor || counterActor)
                && ent instanceof AbstractClientPlayer skinPlayer
                && ArenaGeckoBridge.isAvailable()) {
            boolean playingAttack = S.hasPlayerCustomAttackAnim()
                    && !ArenaGeckoBridge.isCaAnim(S.attackAnimId)
                    && (!S.dodged || S.koiCounterBakkai
                            || !com.besson.dice_game.combat.KongfuTrigger.BAKKAI.id().equals(S.attackAnimId))
                    && S.kongfuStartMs != 0L
                    && (S.phase == Phase.ATTACK || S.phase == Phase.WAIT_CHAIN || S.phase == Phase.CHASE
                            || S.phase == Phase.SETTLE || S.phase == Phase.DEATH || S.phase == Phase.FADE);
            String targetAnimId = null;
            float renderElapsed = 0f;
            if (playingAttack) {
                float e = (System.currentTimeMillis() - S.kongfuStartMs) / 1000f;
                if (e >= 0f) {
                    float total = ArenaGeckoBridge.resolveTotalDurationSec(S.attackAnimId);
                    targetAnimId = S.attackAnimId;
                    renderElapsed = Math.min(e, total);
                }
            } else if (atkActor
                    && S.phase.compareTo(Phase.ATTACK) < 0
                    && (!ArenaGeckoBridge.isCaAnim(S.attackAnimId) || S.kongfuStartMs == 0L)) {
                // 备战阶段的武器起手架势只属于攻方；反击方只在真正出手时播招式
                com.besson.dice_game.combat.KongfuTrigger.AttackAnimSpec wSpec =
                        com.besson.dice_game.combat.KongfuTrigger.resolveWeaponAnim(skinPlayer.getMainHandItem());
                if (wSpec != null && ArenaGeckoBridge.hasAnimation(wSpec.id())) {
                    targetAnimId = wSpec.id();
                    renderElapsed = 0f;
                }
            }
            if (targetAnimId != null) {
                String slot = counterActor ? "def" : "atk";
                com.besson.dice_game.combat.KongfuTrigger.AttackAnimSpec animSpec =
                        com.besson.dice_game.combat.KongfuTrigger.byId(targetAnimId);
                float renderYaw = (animSpec != null && animSpec.stageFrontView()) ? 0f : yaw;
                float[] actorBase = geo.entityBase(slot);
                float actorHPx = geo.entityHeight(slot) * (1f + 0.30f * geo.focusK());
                float atkBb = Math.max(0.6f, skinPlayer.getBbHeight());
                float atkClamped = Math.max(0.9f, Math.min(2.2f, atkBb));
                float atkScale = actorHPx / (1.8f * 1.12f) * (float) Math.sqrt(atkClamped / 1.8f);
                boolean previousAura = com.besson.dice_game.client.compat.geckolib.ArenaFighterGeoRenderer.goldenAuraActive;
                boolean ok;
                try {
                    com.besson.dice_game.client.compat.geckolib.ArenaFighterGeoRenderer.goldenAuraActive = playingAttack && (S.koiBakkaiMode >= 2 || S.koiAttackMode >= 2);
                    ok = ArenaGeckoBridge.renderPlayerAttack(g, skinPlayer, actorBase[0], actorBase[1] + ENTITY_FOOT_FIX_PX,
                            atkScale, renderYaw, renderElapsed, targetAnimId,
                            counterActor ? ArenaGeckoBridge.SLOT_DEFENDER : ArenaGeckoBridge.SLOT_ATTACKER, counterActor);
                } finally {
                    com.besson.dice_game.client.compat.geckolib.ArenaFighterGeoRenderer.goldenAuraActive = previousAura;
                }
                if (ok) {
                    if (playingAttack) {
                        this.geckoSessionDirty = true;
                    }
                    return;
                }
            }
        }
        com.besson.dice_game.combat.MobAttackStyle mobStyle =
                ("atk".equals(who) && ArenaMobAttackAnimator.isMobAttackWindow(S))
                        ? com.besson.dice_game.combat.MobAttackStyle.byId(S.attackAnimId)
                        : null;
        ArenaMobAttackAnimator.PoseSnapshot mobPose = null;
        float renderPartial = 1.0f;
        float extraLeanDeg = 0f;
        if (mobStyle != null) {
            mobPose = S.originalAttack != null
                    ? ArenaMobAttackAnimator.applyPose(ent, S.originalAttack, ArenaMobAttackAnimator.activeElapsedSec(S), S.kongfuStartMs)
                    : null;
            if (mobPose != null) {
                renderPartial = mobPose.renderPartialTick();
                extraLeanDeg = mobPose.extraLeanDeg();
            }
        } else if (allowGeckoForSlot && S.hasPlayerCustomAttackAnim() && ArenaGeckoBridge.isAvailable()) {
            ent.attackAnim = 0f;
            ent.oAttackAnim = 0f;
            ent.swinging = false;
            ent.swingTime = 0;
        } else if ("atk".equals(who) && !S.koiCounterBakkai
                && (S.phase == Phase.ATTACK || S.phase == Phase.WAIT_CHAIN || S.phase == Phase.DEATH)
                && S.attackElapsedSec() >= 0f && S.attackElapsedSec() < 0.35f) {
            float t = S.attackElapsedSec();
            float swing = Math.min(1f, t / 0.35f);
            ent.attackAnim = swing;
            ent.oAttackAnim = swing;
            ent.swinging = swing < 1f;
        }
        // 1) 主命中真实伤害到达后红闪 0.40s；
        // 2) 多段招式前段子打击（如爆回前 6 击）视觉红闪 0.11s（绝不提前扣血）。
        int origHurtTime = ent.hurtTime;
        int origHurtDuration = ent.hurtDuration;
        if (isVictimSlot(who)) {
            boolean hurtFlash = false;
            if (S.hitFxStart != 0L) {
                float e = (System.nanoTime() - S.hitFxStart) / 1_000_000_000f;
                if (e >= 0f && e < 0.40f) {
                    hurtFlash = true;
                }
            }
            if (!hurtFlash && (!S.dodged || S.koiCounterBakkai) && S.phase == Phase.ATTACK && S.subHitFlashStartNs != 0L) {
                float se = (System.nanoTime() - S.subHitFlashStartNs) / 1_000_000_000f;
                if (se >= 0f && se < 0.11f) {
                    hurtFlash = true;
                }
            }
            if (hurtFlash) {
                ent.hurtTime = 10;
                ent.hurtDuration = 10;
            } else {
                ent.hurtTime = 0;
            }
        }
        // 冻结的生物不会自己转向：渲染期间把朝向清零，朝向完全由下面的 pose 决定（渲染后还原）
        float or0 = ent.getYRot();
        float or1 = ent.yRotO;
        float or2 = ent.yBodyRot;
        float or3 = ent.yBodyRotO;
        float or4 = ent.getYHeadRot();
        float or5 = ent.yHeadRotO;
        ent.setYRot(0f);
        ent.yRotO = 0f;
        ent.yBodyRot = 0f;
        ent.yBodyRotO = 0f;
        ent.setYHeadRot(0f);
        ent.yHeadRotO = 0f;
        float[] base = geo.entityBase(who);
        float hPx = geo.entityHeight(who);
        if ("atk".equals(who)) {
            hPx *= 1f + 0.30f * geo.focusK();
        }
        // 对手/玩家尽量按「原本体型」显示：不再用碰撞箱高度直接归一化到固定槽高，
        // 否则高怪会被压成和矮怪一样大、矮怪又被撑到和玩家一样高，体型差异全被抹平。
        // 做法：以玩家身高 1.8 格为基准缩放（大多数怪因此接近其原版体型），
        // 只对过高/过矮的实体做温和夹取（0.9~2.2 格），避免巨型 Boss 占满屏幕、小怪小到看不清。
        float bb = Math.max(0.6f, ent.getBbHeight());
        float refH = 1.8f;
        float clamped = Math.max(0.9f, Math.min(2.2f, bb));   // 夹取范围
        // 用 sqrt 弱化偏离基准的程度：大怪不过大、小怪不过小，但保留原本的比例感
        float sizeRatio = (float) Math.sqrt(clamped / refH);
        float scale = hPx / (refH * 1.12f) * sizeRatio;
        Minecraft mc = Minecraft.getInstance();
        g.flush();
        PoseStack pose = g.pose();
        EntityRenderDispatcher dispatcher = mc.getEntityRenderDispatcher();
        MultiBufferSource.BufferSource buf = mc.renderBuffers().bufferSource();
        org.joml.Quaternionf originalCamera = new org.joml.Quaternionf(dispatcher.cameraOrientation());
        pose.pushPose();
        try {
            // GUI 舞台有独立朝向，不让烈焰人火焰随外部世界相机转动。
            // 本地坐标含 X 镜像，故相机 yaw 与舞台 yaw 同号。
            dispatcher.overrideCameraOrientation(new org.joml.Quaternionf().rotationY((float) Math.toRadians(yaw)));
            pose.translate(base[0], base[1] + ENTITY_FOOT_FIX_PX, ENTITY_Z);
            pose.mulPose(new org.joml.Quaternionf().rotateZ((float) Math.PI));
            pose.mulPose(Axis.YP.rotationDegrees(yaw));
            if (roll != 0f) {
                pose.mulPose(Axis.ZP.rotationDegrees(roll));
            }
            if (Math.abs(extraLeanDeg) > 0.05f) {
                pose.translate(0f, 0.75f * scale, 0f);
                pose.mulPose(Axis.XP.rotationDegrees(extraLeanDeg));
                pose.translate(0f, -0.75f * scale, 0f);
            }
            pose.scale(-scale, scale, scale);
            dispatcher.setRenderShadow(false);
            Lighting.setupForEntityInInventory();
            RenderSystem.enableDepthTest();
            // 筹码特殊姿态 3D 装饰方块（三高方块脚下 3 格泥土 / 活版门头顶关闭态橡木活版门 / 两者组合）：
            // 外层含 scale(-scale, scale, scale)（负行列式），方块渲染前加 scale(-1,1,1) 恢复正绕序防背面剔除。
            if (ArenaChipPoseScope.hasThreeDirt(chipMode)) {
                pose.pushPose();
                try {
                    pose.scale(-1f, 1f, 1f);
                    Lighting.setupFor3DItems();
                    ArenaChipPoseScope.renderThreeDirtBlocks(pose, buf, 0xF000F0);
                    buf.endBatch();
                    Lighting.setupForEntityInInventory();
                } finally {
                    pose.popPose();
                }
                // 玩家位于第 3 块泥土顶面（+3.0 格），不做整体缩放，允许超出顶部
                pose.translate(0f, ArenaChipPoseScope.THREE_DIRT_LIFT_BLOCKS, 0f);
            }
            if (ArenaChipPoseScope.hasTrapdoor(chipMode)) {
                pose.pushPose();
                try {
                    pose.scale(-1f, 1f, 1f);
                    Lighting.setupFor3DItems();
                    ArenaChipPoseScope.renderTrapdoorRoof(pose, buf, 0xF000F0);
                    buf.endBatch();
                    Lighting.setupForEntityInInventory();
                } finally {
                    pose.popPose();
                }
            }
            boolean chipSwinging = ent.swinging && ent.attackAnim > 0f;
            try (ArenaChipPoseScope.PoseGuard chipGuard = ArenaChipPoseScope.enter(ent, chipMode, chipSwinging)) {
            RenderSystem.setShaderColor(1f, 1f, 1f, alpha);
            float passPartial = renderPartial;
            runGuarded(ent, () -> {
                try {
                    dispatcher.render(ent, 0, 0, 0, 0f, passPartial, pose, buf, 0xF000F0);
                } catch (Exception ignored) {
                }
            });
            }
        } finally {
            try {
                buf.endBatch();
            } finally {
                dispatcher.overrideCameraOrientation(originalCamera);
                dispatcher.setRenderShadow(true);
                RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
                RenderSystem.disableDepthTest();
                Lighting.setupFor3DItems();
                pose.popPose();
                ArenaMobAttackAnimator.restorePose(mobPose);
                ent.setYRot(or0);
                ent.yRotO = or1;
                ent.yBodyRot = or2;
                ent.yBodyRotO = or3;
                ent.setYHeadRot(or4);
                ent.yHeadRotO = or5;
                ent.hurtTime = origHurtTime;
                ent.hurtDuration = origHurtDuration;
            }
        }
    }

    /**
     * 在星斗场舞台实体实例级重入守卫内执行渲染动作。
     *
     * <p>未安装 Iris 时直接执行：{@code ArenaIrisStageController} 内部引用 Iris 专用类型，
     * 无 Iris 环境绝不能触发它的类加载。装了 Iris 但本帧回退 GUI 舞台时，
     * 该守卫能避免 {@code RenderLivingEvent.Pre} 把这里亲手绘制的攻守双方当成「原位重影」取消。</p>
     */
    private static void runGuarded(LivingEntity entity, Runnable action) {
        if (action == null) {
            return;
        }
        if (com.besson.dice_game.client.compat.iris.ArenaIrisBridge.isAvailable()) {
            ArenaIrisStageController.runWithStageEntityGuard(entity, action);
        } else {
            action.run();
        }
    }

    /** 「通用动画线」开关：true = 攻方招式优先走 GeckoLib 4 可选软依赖渲染（无 GeckoLib 自动回退原版）。 */
    public static boolean KONGFU_LINE = true;

    public void drawDeath(GuiGraphics g) {
        // ★ 2026-12：守方反击爆回时被打飞的是攻方槽位（守方留在原位出招）
        String victim = S.koiCounterBakkai ? "atk" : "def";
        LivingEntity victimEnt = S.koiCounterBakkai ? S.atkEntity : S.defEntity;
        if (victimEnt == null) {
            // 跨维度 / 无实体：用剪影占位替代击飞模型，绝不空着一个「被打飞」的位置
            if (S.crossDimension) {
                drawCrossDimensionGhost(g, victim);
                return;
            }
            return;
        }
        float t = pt();
        if (t < 0.11f) {
            drawEntity(g, victimEnt, victim, S.koiCounterBakkai ? -56f : 56f, 0f, 1f);
            return;
        }
        float[] base = geo.entityBase(victim);
        float hPx = geo.entityHeight(victim);
        // ★ 2026-11-23（用户要求 4）：击飞时模型变大 —— 原来这里少了 drawEntity 的 sizeRatio 修正。
        //   与正常绘制完全同一套公式，保证前后体型一致。
        float bbH = Math.max(0.6f, victimEnt.getBbHeight());
        float clampedH = Math.max(0.9f, Math.min(2.2f, bbH));
        float sizeRatio = (float) Math.sqrt(clampedH / 1.8f);
        float scale = hPx / (1.8f * 1.12f) * sizeRatio;
        float k = Math.min(1f, (t - 0.11f) / 0.60f);
        float rot = -65f * k;
        float dist = (float) Math.hypot(geo.width, geo.height) * 1.2f * k * k;
        float dx = (float) (dist * Math.cos(Math.toRadians(-25)));
        float dy = (float) (dist * Math.sin(Math.toRadians(-25)));
        if (S.koiCounterBakkai) {
            dx = -dx;   // 镜像击飞方向（向左上）
        }
        Minecraft mc = Minecraft.getInstance();
        g.flush();
        PoseStack pose = g.pose();
        EntityRenderDispatcher dispatcher = mc.getEntityRenderDispatcher();
        MultiBufferSource.BufferSource buf = mc.renderBuffers().bufferSource();
        pose.pushPose();
        try {
            pose.translate(base[0] + dx, base[1] + dy + ENTITY_FOOT_FIX_PX, ENTITY_Z);
            pose.mulPose(new org.joml.Quaternionf().rotateZ((float) Math.PI));
            pose.mulPose(Axis.YP.rotationDegrees(90f));
            pose.mulPose(Axis.ZP.rotationDegrees(rot));
            pose.scale(-scale, scale, scale);
            Lighting.setupForEntityInInventory();
            dispatcher.setRenderShadow(false);
            RenderSystem.enableDepthTest();
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f - k * 0.9f);
            runGuarded(victimEnt, () -> {
                try {
                    dispatcher.render(victimEnt, 0, 0, 0, 0f, 1f, pose, buf, 0xF000F0);
                } catch (Exception ignored) {
                }
            });
        } finally {
            buf.endBatch();
            dispatcher.setRenderShadow(true);
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
            RenderSystem.disableDepthTest();
            Lighting.setupFor3DItems();
            pose.popPose();
        }
    }

    /**
     * 跨维度对手剪影占位。
     *
     * <p>跨维度开战时本维度拿不到对手实体；若对手是玩家或预览实体构造失败，
     * 这里用一个清晰的人形轮廓（攻方暖红 / 守方冷蓝呼吸光）替代模型，
     * 血条、名称、攻防数值照常由 {@code drawHp / drawBanner} 绘制 —— 绝不 NPE、绝不崩溃。</p>
     */
    public void drawCrossDimensionGhost(GuiGraphics g, String who) {
        float[] base = geo.entityBase(who);
        float hPx = Math.max(48f, geo.entityHeight(who));
        boolean atk = "atk".equals(who);
        float cx = base[0];
        float feet = base[1];
        float pulse = 0.70f + 0.30f * (float) Math.sin(System.nanoTime() / 1_000_000_000.0 * 2.4);
        int a = Math.max(0, Math.min(255, (int) (210 * pulse)));
        int rim = (a << 24) | (atk ? 0xFF6A5A : 0x6AC8FF);
        int fill = (Math.min(255, a + 20) << 24) | (atk ? 0x2C0F10 : 0x0B1A29);

        float headR = hPx * 0.12f;
        float torsoW = hPx * 0.27f;
        float torsoH = hPx * 0.46f;
        float legH = hPx * 0.32f;
        float torsoTop = feet - legH - torsoH;
        float headTop = torsoTop - 2f * headR - hPx * 0.04f;
        float limbW = Math.max(3f, torsoW * 0.22f);

        // 脚下光圈
        g.fill(Math.round(cx - torsoW), Math.round(feet - 2f), Math.round(cx + torsoW), Math.round(feet + 2f),
                (Math.max(0, a / 2) << 24) | (atk ? 0xFF6A5A : 0x6AC8FF));
        // 外轮廓（先画大一圈，再填内部，形成清晰咬边）
        int o = 2;
        g.fill(Math.round(cx - headR - o), Math.round(headTop - o),
                Math.round(cx + headR + o), Math.round(headTop + 2f * headR + o), rim);
        g.fill(Math.round(cx - torsoW / 2f - o), Math.round(torsoTop - o),
                Math.round(cx + torsoW / 2f + o), Math.round(torsoTop + torsoH + o), rim);
        g.fill(Math.round(cx - torsoW / 2f - o), Math.round(torsoTop + torsoH - o),
                Math.round(cx - torsoW / 2f + limbW), Math.round(feet + o), rim);
        g.fill(Math.round(cx + torsoW / 2f - limbW), Math.round(torsoTop + torsoH - o),
                Math.round(cx + torsoW / 2f + o), Math.round(feet + o), rim);
        g.fill(Math.round(cx - torsoW / 2f - limbW - o), Math.round(torsoTop - o),
                Math.round(cx - torsoW / 2f + o), Math.round(torsoTop + torsoH * 0.9f + o), rim);
        g.fill(Math.round(cx + torsoW / 2f - o), Math.round(torsoTop - o),
                Math.round(cx + torsoW / 2f + limbW + o), Math.round(torsoTop + torsoH * 0.9f + o), rim);
        // 内部实体感
        g.fill(Math.round(cx - headR), Math.round(headTop),
                Math.round(cx + headR), Math.round(headTop + 2f * headR), fill);
        g.fill(Math.round(cx - torsoW / 2f), Math.round(torsoTop),
                Math.round(cx + torsoW / 2f), Math.round(torsoTop + torsoH), fill);
        g.fill(Math.round(cx - torsoW / 2f), Math.round(torsoTop + torsoH),
                Math.round(cx - torsoW / 2f + limbW), Math.round(feet), fill);
        g.fill(Math.round(cx + torsoW / 2f - limbW), Math.round(torsoTop + torsoH),
                Math.round(cx + torsoW / 2f), Math.round(feet), fill);
        g.fill(Math.round(cx - torsoW / 2f - limbW), Math.round(torsoTop),
                Math.round(cx - torsoW / 2f), Math.round(torsoTop + torsoH * 0.9f), fill);
        g.fill(Math.round(cx + torsoW / 2f), Math.round(torsoTop),
                Math.round(cx + torsoW / 2f + limbW), Math.round(torsoTop + torsoH * 0.9f), fill);

        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.font == null) {
            return;
        }
        String name = (S.opponentName == null || S.opponentName.isBlank()) ? "对方" : S.opponentName;
        float ny = headTop - mc.font.lineHeight - 4f;
        g.drawString(mc.font, name, Math.round(cx - mc.font.width(name) / 2f), Math.round(ny),
                0xFFFFFFFF, true);
        String tag = "另一维度";
        g.drawString(mc.font, tag, Math.round(cx - mc.font.width(tag) / 2f),
                Math.round(ny + mc.font.lineHeight + 1f), 0xFF8FD4FF, true);
    }

    public void drawIntro(GuiGraphics g, float t) {
        float cx = geo.width / 2f;
        float cy = geo.height / 2f;
        if (t < INTRO_GROW) {
            float p = t / INTRO_GROW;
            star(g, cx, cy, 320f * (0.12f + 26f * p * p), 200f * p, 1f);
        } else {
            float q = Math.min(1f, (t - INTRO_GROW) / INTRO_SHRINK);
            float sc = 320f * 26f * (1f - q) * (1f - q);
            star(g, cx, cy, sc, 200f + 120f * q, 1f - q);
        }
    }

    public void star(GuiGraphics g, float cx, float cy, float size, float rot, float alpha) {
        if (size < 1 || alpha <= 0.01f) {
            return;
        }
        PoseStack p = g.pose();
        p.pushPose();
        p.translate(cx, cy, 0f);
        p.mulPose(Axis.ZP.rotationDegrees(rot));
        p.scale(size / 320f, size / 320f, 1f);
        g.setColor(1f, 1f, 1f, alpha);
        g.blit(T_STAR, -160, -160, 0f, 0f, 320, 320, 320, 320);
        g.setColor(1f, 1f, 1f, 1f);
        p.popPose();
    }

    /**
     * 受击演出：轻击（伤害 &lt; 7）与重击（&gt;= 7）两套。
     *
     * <ul>
     *   <li><b>轻击</b>：0.09→0.19s 淡入，0.19→0.80s 向上漂浮 {@code hb[3]*0.25} 像素并淡出；
     *       全程无抖动、无红底爆炸贴图；</li>
     *   <li><b>重击</b>：保持原有红底爆炸贴图（{@code hit_fx_px16.png}）、数字强抖与字号曲线，1.0s。</li>
     * </ul>
     */
    public void drawHitFx(GuiGraphics g, int dmg) {
        drawHitFx(g, dmg, true);
    }

    /**
     * 受击演出：支持选择是否绘制重击红橙色爆炸贴图 {@code hit_fx_px16}（CA 结尾切换黑白滤镜，跳过红光贴图仅保留真实伤害数字）。
     */
    public void drawHitFx(GuiGraphics g, int dmg, boolean showBurstSprite) {
        boolean heavy = dmg >= com.besson.dice_game.battle.BattleRules.HIT_HEAVY_THRESHOLD;
        float duration = heavy ? 1.00f : 0.80f;
        // ★ 2026-11-23（用户要求 3）：伤害数字从「真实伤害到达那一刻」开始播（而不是 ATTACK 一进来就播），
        //   这样数字出现的时间 = 实际掉血的时间，且数值取真实前后血量差（shownDamage）。
        float at = S.hitFxStart != 0L
                ? (System.nanoTime() - S.hitFxStart) / 1_000_000_000f
                : pt();
        float startT = 0.09f;
        if (at <= startT || at >= startT + duration) {
            return;
        }
        float k = (at - startT) / duration;
        // 距「命中起点」的绝对秒数：轻击的分段（0.09→0.19 淡入 / 0.19→0.80 上浮淡出）按它算
        float elapsed = at - startT;

        float[] hb = geo.rect("banner_def");
        float base = hb[3] * (heavy ? 1.60f : 1.40f);
        float sc = 0.85f + (heavy ? 0.70f : 0.45f) * (float) Math.sin(k * Math.PI);
        float size = base * sc;
        float fxc = hb[0] + hb[2] / 2f;
        float fyc = hb[1] + hb[3] * 0.6f;

        float jx = 0f;
        float jy = 0f;
        float rise = 0f;
        float alpha;
        if (heavy) {
            // 重击：恒定幅度抖动 0.6s（无衰减），透明度线性淡出
            float amp = 5.0f;
            if (elapsed <= 0.60f) {
                jx = (float) Math.sin(at * 90f) * amp;
                jy = (float) Math.cos(at * 110f) * amp * 0.7f;
            }
            alpha = Math.max(0f, 1f - k);
        } else {
            // 轻击（< 7）：0.09→0.19s 淡入，0.19→0.80s 上浮 hb[3]*0.25px 并淡出，
            // 全程无抖动（jx=jy=0）、无红底爆炸贴图
            float in = Math.min(1f, Math.max(0f, (at - 0.09f) / 0.10f));
            float out = Math.min(1f, Math.max(0f, (at - 0.19f) / 0.61f));
            alpha = in * (1f - out);
            rise = hb[3] * 0.25f * out;
        }
        if (alpha <= 0.004f) {
            return;
        }

        if (heavy && showBurstSprite) {
            // 重击红橙色爆炸贴图（16×16 像素风，美术侧同步产出）
            ResourceLocation fx = rl("hit_fx_px16");
            g.setColor(1f, 1f, 1f, alpha * (1f - k * 0.5f));
            g.blit(fx, Math.round(fxc - size / 2f), Math.round(fyc - size / 2f),
                    0f, 0f, Math.round(size), Math.round(size), Math.round(size), Math.round(size));
            g.setColor(1f, 1f, 1f, 1f);
        }

        int aVal = (int) (255 * Math.max(0f, Math.min(1f, alpha)));
        int rgb = 0xFFFFFF;
        BitmapFont.DMG.drawOutlined(g, "-" + dmg, fxc + jx, fyc - size * 0.16f + jy - rise,
                size * (heavy ? 0.36f : 0.30f),
                (aVal << 24) | 0x000000, (aVal << 24) | rgb, true);
    }

    private static float easeOutCubic(float t) {
        float x = Math.max(0f, Math.min(1f, t));
        float inv = 1f - x;
        return 1f - inv * inv * inv;
    }

    private static float easeOutBack(float t, float overshoot) {
        float x = Math.max(0f, Math.min(1f, t));
        float c3 = overshoot + 1f;
        float u = x - 1f;
        return 1f + c3 * u * u * u + overshoot * u * u;
    }

    private static int lerpRgb(int c0, int c1, float t) {
        float k = Math.max(0f, Math.min(1f, t));
        int r = Math.round(((c0 >> 16) & 0xFF) + (((c1 >> 16) & 0xFF) - ((c0 >> 16) & 0xFF)) * k);
        int g = Math.round(((c0 >> 8) & 0xFF) + (((c1 >> 8) & 0xFF) - ((c0 >> 8) & 0xFF)) * k);
        int b = Math.round((c0 & 0xFF) + ((c1 & 0xFF) - (c0 & 0xFF)) * k);
        return (r << 16) | (g << 8) | b;
    }
}
