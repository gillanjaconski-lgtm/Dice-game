package com.besson.dice_game.client;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.battle.BattleState;
import com.besson.dice_game.battle.BattleState.Phase;
import com.besson.dice_game.client.arena.ArenaCaCinematics;
import com.besson.dice_game.client.arena.ArenaCaFinisherOverlay;
import com.besson.dice_game.client.arena.ArenaCaPostFx;
import com.besson.dice_game.client.arena.ArenaGeometry;
import com.besson.dice_game.client.arena.ArenaHud;
import com.besson.dice_game.client.arena.ArenaPlatform;
import com.besson.dice_game.client.arena.ArenaView;
import com.besson.dice_game.client.arena.HandView;
import com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge;
import com.besson.dice_game.client.compat.iris.ArenaIrisBridge;
import com.besson.dice_game.card.CardDef;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
/**
 * 星斗场战斗界面绘制委托（ArenaScreen 拆分）。
 *
 * <p><b>纯搬移</b>：本类的每个方法都从 {@code ArenaScreen} 整块移出，方法体逻辑、
 * 调用顺序、字段读写与拆分前逐字一致；行为完全等价。</p>
 *
 * <p>所有实例字段（{@link BattleState}、{@code ArenaView}、{@code ArenaHud}、
 * {@code ArenaGeometry}、{@code HandView}、尺寸、字体等）仍由
 * {@code ArenaScreen} 持有 —— 本类只持有 {@code ArenaScreen} 引用，
 * 通过 {@link #screen} 访问，保证字段访问语义不变。</p>
 */
public final class ArenaBattleRenderer {

    private static final String BASE = "textures/gui/arena2/";

    private static final float INTRO_GROW = 0.35f;
    private static final float INTRO_SHRINK = 0.45f;
    private static final float T_FADE = 0.34f;

    private static final ResourceLocation T_STAR = RocketTex.star();
    private static final ResourceLocation[] DICE = new ResourceLocation[7];

    static {
        for (int i = 1; i <= 6; i++) {
            DICE[i] = RocketTex.tex("dice/die_" + i);
        }
    }

    private final ArenaScreen screen;

    public ArenaBattleRenderer(ArenaScreen screen) {
        this.screen = screen;
    }

    // ==================================================================
    // 渲染入口
    // ==================================================================

    public void render(GuiGraphics g, int mx, int my, float partial) {
        BattleState S = screen.S;
        ArenaGeometry geo = screen.geo;
        ArenaView view = screen.view;
        ArenaHud hud = screen.hud;
        int width = screen.width;
        int height = screen.height;
        Font font = screen.font();

        geo.width = width;
        geo.height = height;
        screen.handView.resize(width, height);
        int w = width;
        int h = height;
        // 帧级检查自定义招式前段子打击点（如爆回前 6 击 / CA 前 8 击），无论走 Iris 世界光影舞台还是 GUI 舞台均同帧生效
        screen.tickCustomSubHits();

        float shake = screen.shakeStrength();

        // 星斗场全流程光影/舞台路由：
        // 1) 若客户端已装 Iris 且启用了光影包，本帧 3D 世界舞台（常规对峙 / 普通攻击 / 爆回 6 流光+7 击光点 /
        //    CA 19 段电影机位 + S01 飘带 + 12 流光 + 9 击光点 + 动态阴影 + 原生 Bloom）已由世界渲染层完成；
        //    GUI 层跳过背景模糊与 2D 假地台/假实体，直接叠加对应电影后期（CA）或全套星斗场交互 UI（常规/爆回）；
        // 2) 未装 Iris、关闭光影或下界有遮挡回退时，走原版实时模糊 + GUI 舞台（CA 走 3D 透视舞台，爆回同样含 3D 流光与 7 击光点）；
        // 3) 未装 GeckoLib 4 或资产未就绪时自动回退原版实体渲染。
        boolean caCinemaActive = false;
        boolean irisWorldStandard = false;
        boolean bakkai3dActive = false;
        float caElapsedSec = 0f;
        ArenaIrisBridge.WorldFrameResult irisFrame = ArenaIrisBridge.consumeWorldRenderedFrame();
        if (irisFrame != null) {
            if (irisFrame.caCinema()) {
                caCinemaActive = true;
                caElapsedSec = irisFrame.elapsedSec();
                ArenaCaCinematics cin = ArenaCaCinematics.get();
                if (cin != null) {
                    if (ArenaCaCinematics.isMonochromeShot(irisFrame.caCam())) {
                        g.flush();
                        boolean peakContrast = cin.isMonochromePeak(caElapsedSec, irisFrame.caCam());
                        ArenaCaPostFx.applyMonochrome(partial, peakContrast);
                    }
                    cin.drawCinematicOverlay(g, w, h, caElapsedSec, irisFrame.caCam());
                }
            } else {
                irisWorldStandard = true;
                bakkai3dActive = irisFrame.bakkaiActive();
            }
        } else {
            // 背景＝玩家当前视野 + 厚模糊（未开 Iris 光影或下界遮挡回退路径）
            renderLiveBlur(partial);

            if (ArenaView.KONGFU_LINE
                    && ArenaGeckoBridge.isCaAnim(S.attackAnimId)
                    && (!S.dodged || S.koiCounterBakkai)
                    && S.kongfuStartMs != 0L
                    && (S.phase == Phase.ATTACK || S.phase == Phase.WAIT_CHAIN || S.phase == Phase.CHASE
                            || S.phase == Phase.SETTLE || S.phase == Phase.DEATH || S.phase == Phase.FADE)
                    && screen.animationActor() instanceof AbstractClientPlayer atkPlayer
                    && ArenaGeckoBridge.isAvailable()) {
                caElapsedSec = Math.max(0f, (System.currentTimeMillis() - S.kongfuStartMs) / 1000f);
                // CA 结尾与三段扯喉阶段彻底禁用守方实体红闪（以 S08–S15 全屏黑白与 S15 终爆高反差黑白替代）
                boolean defHurtFlash = isCaDefenderHurtFlashing(S, caElapsedSec);
                g.fill(0, 0, w, h, 0x76000000);
                ArenaCaCinematics.CameraSample caCam = ArenaGeckoBridge.renderCaStage(
                        g, w, h, atkPlayer, screen.animationVictim(), caElapsedSec, defHurtFlash, shake);
                if (caCam != null) {
                    caCinemaActive = true;
                    ArenaCaCinematics cin = ArenaCaCinematics.get();
                    if (cin != null) {
                        if (ArenaCaCinematics.isMonochromeShot(caCam)) {
                            g.flush();
                            boolean peakContrast = cin.isMonochromePeak(caElapsedSec, caCam);
                            ArenaCaPostFx.applyMonochrome(partial, peakContrast);
                        }
                        cin.drawCinematicOverlay(g, w, h, caElapsedSec, caCam);
                    }
                }
            }
            if (!caCinemaActive) {
                com.besson.dice_game.combat.KongfuTrigger.AttackAnimSpec animSpec =
                        com.besson.dice_game.combat.KongfuTrigger.byId(S.attackAnimId);
                bakkai3dActive = ArenaView.KONGFU_LINE
                        && animSpec != null && animSpec.has3dTrailVfx()
                        && (!S.dodged || S.koiCounterBakkai)
                        && S.kongfuStartMs != 0L
                        && (S.phase == Phase.ATTACK || S.phase == Phase.WAIT_CHAIN || S.phase == Phase.CHASE
                                || S.phase == Phase.SETTLE || S.phase == Phase.DEATH || S.phase == Phase.FADE)
                        && screen.animationActor() instanceof AbstractClientPlayer
                        && ArenaGeckoBridge.isAvailable();
            }
        }

        PoseStack pose = g.pose();
        pose.pushPose();
        if (caCinemaActive) {
            // CA 电影舞台期间：0..9.18s 保持纯净全屏电影观感；9.18s 主伤害落地后显示血条与真实伤害浮字
            // （跳过红橙爆炸贴图 hit_fx.png，仅保留纯白描边真实伤害数字），
            // 9.98s S16 切回全彩全景后显示结算提示，绝不叠画旧 2D 地台/牌组/双份击飞实体。
            // ★ 时间点与 cinematics/ca.json 同源（finCin），不再硬编码 9.98f：
            //   flowSeconds = S16 切回全彩全景的时刻（血条兜底显示 / 结算提示）；
            //   ca.json 缺失时回退招式规格表 KongfuTrigger.CA.flowSeconds()（同为 9.98s）。
            ArenaCaCinematics finCin = ArenaCaCinematics.get();
            float caMainDamageSec = finCin != null ? finCin.mainDamageSeconds() : 9.18f;
            float caFlowSec = finCin != null ? finCin.flowSeconds()
                    : com.besson.dice_game.combat.KongfuTrigger.CA.flowSeconds();
            if (S.hitFxStart != 0L || caElapsedSec >= caFlowSec) {
                screen.drawPursuitResult(g);
            }
            if (caElapsedSec >= caFlowSec) {
                drawHint(g);
            }
            if (S.hitFxStart != 0L && (!S.dodged || S.koiCounterBakkai) && S.srvAppliedDamage >= 0) {
                view.drawHitFx(g, screen.shownDamage(), false);
            }
            // ★ CA 击杀守方终结演出：服务端权威 caKill + 已到 S15 最后一次扯喉主伤害节点 → 超大号「剧终」。
            //   画在黑白 PostChain / 电影黑边 / 血条 / 伤害数字之后，保证永远清晰不被遮挡，
            //   且 Iris 世界舞台与普通 GUI 舞台两条路径共用同一段代码。
            // （finCin / caMainDamageSec 已在上面按 ca.json 取出，两条舞台路径共用同一份时间点）
            ArenaCaFinisherOverlay.draw(g, w, h, S, caElapsedSec, caMainDamageSec);
        } else {
            if (!irisWorldStandard) {
                g.fill(0, 0, w, h, 0x5A000000);
            }
            if (shake > 0.01f) {
                pose.translate((float) Math.sin(System.nanoTime() / 1_000_000.0 * 0.9) * shake,
                        (float) Math.cos(System.nanoTime() / 1_000_000.0 * 1.13) * shake * 0.7f, 0f);
            }

            if (!irisWorldStandard) {
                ArenaPlatform.drawNetherCeiling(g, w, Math.max(24f, w * 0.045f));
                drawPlatforms(g);
                // 朝向偏向屏幕 34°（180° 侧面太像纸片，转一点才能看出是谁在打谁）
                // ★ 2026-12：守方反击爆回时被打飞的是攻方槽位，DEATH 期间由 drawDeath 负责飞行渲染
                boolean victimAtk = S.koiCounterBakkai;
                if (!(victimAtk && S.phase == Phase.DEATH)) {
                    drawEntityOrGhost(g, S.atkEntity, "atk", -56f);
                }
                if (victimAtk || (!S.defeated && S.phase != Phase.DEATH)) {
                    drawEntityOrGhost(g, S.defEntity, "def", 56f);
                }
                if (com.besson.dice_game.client.arena.ArenaMobAttackAnimator.isMobAttackWindow(S)) {
                    com.besson.dice_game.combat.MobAttackStyle mobStyle =
                            com.besson.dice_game.combat.MobAttackStyle.byId(S.attackAnimId);
                    if (mobStyle != null) {
                        float[] atkAnchor = geo.entityBase("atk", false);
                        float[] defAnchor = geo.entityBase("def", false);
                        float refH = Math.max(geo.entityHeight("atk"), geo.entityHeight("def"));
                        if (refH <= 0f) {
                            refH = h * 0.30f;
                        }
                        float pxPerBlock = Math.max(16f, refH / (1.8f * 1.12f));
                        float atkBbH = S.atkEntity != null ? S.atkEntity.getBbHeight() : 1.8f;
                        float defBbH = S.defEntity != null ? S.defEntity.getBbHeight() : 1.8f;
                        com.besson.dice_game.client.arena.ArenaMobProjectileRenderer.renderInGui(
                                g, mobStyle,
                                com.besson.dice_game.client.arena.ArenaMobAttackAnimator.activeElapsedSec(S),
                                atkAnchor[0], defAnchor[0], atkAnchor[1] + 2f, pxPerBlock, atkBbH, defBbH);
                    }
                }
                // H5：星斗场「投掷 / 蓄力投掷」武器 3D 回旋飞向目标（独立计时，允许延续至 DEATH/WAIT_CHAIN 播满 HIT_SEC+POST_SEC）
                float throwElapsed = S.attackElapsedSec();
                boolean hasCustomAnim = S.hasPlayerCustomAttackAnim() && ArenaGeckoBridge.isAvailable();
                if (com.besson.dice_game.client.arena.ArenaThrownWeaponRenderer.isActive(
                        S.originalAttack, screen.isThrowPhase(), throwElapsed, hasCustomAnim, S.koiCounterBakkai)) {
                    float[] atkAnchor = geo.entityBase("atk", false);
                    float[] defAnchor = geo.entityBase("def", false);
                    float refH = Math.max(geo.entityHeight("atk"), geo.entityHeight("def"));
                    if (refH <= 0f) {
                        refH = h * 0.30f;
                    }
                    float pxPerBlock = Math.max(16f, refH / (1.8f * 1.12f));
                    float atkBbH = S.atkEntity != null ? S.atkEntity.getBbHeight() : 1.8f;
                    float defBbH = S.defEntity != null ? S.defEntity.getBbHeight() : 1.8f;
                    com.besson.dice_game.client.arena.ArenaThrownWeaponRenderer.renderInGui(
                            g, S.originalAttack, throwElapsed, S.dodged,
                            atkAnchor[0], defAnchor[0], atkAnchor[1] + 2f, pxPerBlock,
                            atkBbH, defBbH, S.atkChipAnimMode, S.defChipAnimMode);
                }
                view.drawPursuit(g, screen.chaseFrame());
                g.flush();
                RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, false);
            } else if (S.crossDimension) {
                // 开光影的世界舞台此时画不出对手（本维度没有实体，也没有可用的预览实体）：
                // 在 GUI 层补一层跨维度剪影，保证「对手位置」绝不空着（世界舞台机位与 ArenaMetrics 1:1 对齐）
                if (!S.defeated && S.phase != Phase.DEATH) {
                    drawEntityOrGhost(g, S.defEntity, "def", 56f);
                }
            }
            drawBanner(g, "atk");
            drawBanner(g, "def");

            if (S.phase != Phase.PLAY && S.phase.compareTo(Phase.DICE_D) < 0) {
                drawTex(g, "ready_atk", screen.rect("ready_atk"), 1f);
                drawTex(g, "ready_def", screen.rect("ready_def"), 1f);
            }
            drawDice(g, "atk");
            drawDice(g, "def");
            // 网络骇客科幻框激活时，攻防环搬进框的左下圆环里、并画在框之上（由
            // NetHackerFrameHud 稳态段回调 ArenaScreen#renderHackerRings），这里跳过原位绘制，
            // 避免同一帧画两份。
            if (!com.besson.dice_game.client.arena.NetHackerFrameHud.isActive()) {
                hud.renderEnergyRing(g, w, h);
            }
            drawButton(g, mx, my);
            if (S.phase == Phase.PLAY) {
                drawHand(g, mx, my);
            }
            if (S.phase == Phase.CHOOSE && !S.playerIsAttacker) {
                drawChoiceButtons(g, mx, my);
            }
            drawHint(g);
            if (!com.besson.dice_game.client.arena.NetHackerFrameHud.isActive()) {
                drawCountdownRing(g, w, h, partial);
            }
            boolean hideHpForCa = ArenaGeckoBridge.isCaAnim(S.attackAnimId)
                    && (!S.dodged || S.koiCounterBakkai)
                    && S.phase.compareTo(Phase.ATTACK) >= 0;
            if (!hideHpForCa) {
                drawHp(g, "atk", S.atkHp);
                drawHp(g, "def", screen.defHpShown());
            }
            screen.drawPursuitResult(g);

            // 守方抉择结果：守方脚下提示（黑字白描边、加粗）
            //   ★ 2026-12：守方选了「反攻（爆回）」时改播「反攻成功！」/「反攻失败」。
            String footTxt = null;
            if (S.phase == Phase.DODGED) {
                footTxt = S.koiAttackMode > 0 ? "§l反攻成功！" : "§l闪避成功！";
            } else if (S.koiAttackMode > 0) {
                boolean inFlow = S.phase == Phase.SECOND || S.phase == Phase.RESOLVE
                        || S.phase == Phase.ATTACK || S.phase == Phase.WAIT_CHAIN || S.phase == Phase.SETTLE;
                if (S.koiCounterBakkai && inFlow) {
                    footTxt = "§l反攻成功！";
                } else if (S.dodgeFailed
                        && (inFlow || S.phase == Phase.FAILED)) {
                    footTxt = "§l反攻失败";
                }
            }
            if (footTxt != null) {
                float[] b = screen.entityBase("def", false);
                int tw = font.width(footTxt);
                int tx = (int) b[0] - tw / 2;
                int ty = (int) (b[1] + height * 0.06f);
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        if (dx != 0 || dy != 0) {
                            g.drawString(font, footTxt, tx + dx, ty + dy, 0xFFFFFFFF, false);
                        }
                    }
                }
                g.drawString(font, footTxt, tx, ty, 0xFF000000, false);
            }

            // H2：允许伤害浮字在 hitFxStart 置位后跨入 WAIT_CHAIN / CHASE / SETTLE / DEATH 完整播完 0.8~1.0s
            if ((S.phase == Phase.ATTACK
                    || (S.hitFxStart != 0L && (S.phase == Phase.WAIT_CHAIN || S.phase == Phase.CHASE
                            || S.phase == Phase.SETTLE || S.phase == Phase.DEATH)))
                    && (!S.dodged || S.koiCounterBakkai) && S.srvAppliedDamage >= 0) {
                view.drawHitFx(g, screen.shownDamage(), !bakkai3dActive);
            }
        }

        pose.popPose();
        if (!S.shockFx.isEmpty()) {
            long nowK = System.nanoTime();
            for (int i = S.shockFx.size() - 1; i >= 0; i--) {
                float[] sp = S.shockFx.get(i);
                float life = sp.length > 6 ? sp[6] : 0.45f;
                float age = (nowK - (long) sp[4]) / 1_000_000_000f;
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
                g.blit(T_STAR, Math.round(x - sz / 2), Math.round(y - sz / 2),
                        0f, 0f, Math.round(sz), Math.round(sz), Math.round(sz), Math.round(sz));
                g.setColor(1f, 1f, 1f, 1f);
            }
        }

        // 胜利彩带
        if (!S.confetti.isEmpty()) {
            long nowC = System.nanoTime();
            int[] colors = {0xFFFF78C8, 0xFF66E0FF, 0xFFFFE066, 0xFF8CFF99, 0xFFFF9B5C};
            for (int i = S.confetti.size() - 1; i >= 0; i--) {
                float[] cf = S.confetti.get(i);
                float age = (nowC - (long) cf[4]) / 1_000_000_000f;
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
                int col = colors[((int) cf[6]) % colors.length];
                g.setColor(((col >> 16) & 0xFF) / 255f, ((col >> 8) & 0xFF) / 255f, (col & 0xFF) / 255f, a);
                g.blit(T_STAR, Math.round(x - sz / 2), Math.round(y - sz / 2),
                        0f, 0f, Math.round(sz), Math.round(sz), Math.round(sz), Math.round(sz));
                g.setColor(1f, 1f, 1f, 1f);
            }
        }

        if (S.phase == Phase.DEATH && !caCinemaActive && !irisWorldStandard) {
            drawDeath(g);
        }
        if (S.phase == Phase.FADE) {
            float k = Math.min(1f, screen.pt() / T_FADE);
            g.fill(0, 0, w, h, ((int) (255 * k) << 24));
        }
        if (S.phase == Phase.INTRO) {
            float it = screen.pt();
            float veil = it < INTRO_GROW ? 1f : Math.max(0f, 1f - (it - INTRO_GROW) / INTRO_SHRINK);
            if (veil > 0.01f) {
                g.fill(0, 0, w, h, ((int) (255 * veil) << 24));
            }
            // 入场星星演出（回滚保留）
            drawIntro(g, it);
        }

    }

    /**
     * 判断 CA 当前帧守方是否触发短暂受击反馈：
     * 彻底屏蔽主命中 {@code hitFxStart} 结尾闪红及 S14a–S16（>= 8.50s）全部闪红，
     * 仅保留前/中段子打击极短的 0.11s 受击反馈（S08 起画面已由黑白 PostChain 统一去色）。
     */
    public static boolean isCaDefenderHurtFlashing(BattleState S, float caElapsedSec) {
        if (caElapsedSec >= 8.50f) {
            return false;
        }
        if ((!S.dodged || S.koiCounterBakkai) && S.phase == Phase.ATTACK && S.subHitFlashStartNs != 0L) {
            float se = (System.nanoTime() - S.subHitFlashStartNs) / 1_000_000_000f;
            if (se >= 0f && se < 0.11f) {
                return true;
            }
        }
        return false;
    }
    private void renderLiveBlur(float partial) {
        Minecraft mc = screen.minecraft();
        if (mc == null) {
            return;
        }
        try {
            RenderSystem.disableDepthTest();
            for (int i = 0; i < 3; i++) {
                mc.gameRenderer.processBlurEffect(partial);
            }
            mc.getMainRenderTarget().bindWrite(false);
        } catch (Exception ignored) {
        }
    }

    /** 双方脚下的方块平台 */
    private void drawPlatforms(GuiGraphics g) {
        // 一格 = 1 个方块，边长按「星斗场里玩家的像素身高 / 1.8 格」换算，和人物同一比例
        ArenaGeometry geo = screen.geo;
        int width = screen.width;
        int height = screen.height;
        float hA = geo.entityHeight("atk");
        float hD = geo.entityHeight("def");
        float ref = Math.max(hA, hD);
        if (ref <= 0f) {
            ref = height * 0.30f;
        }
        float px = Math.max(16f, ref / 1.8f);
        // 双方共用一条平台：只认布局基线，不跟实体移动/击飞
        float feetY = geo.entityBase("atk")[1] + 2f;
        ArenaPlatform.drawField(g, screen.S, feetY, px, width);
    }

    private void drawIntro(GuiGraphics g, float t) {
        screen.view.drawIntro(g, t);
    }

    private void drawDeath(GuiGraphics g) {
        screen.view.drawDeath(g);
    }

    // ------------------------------------------------------------------ 元素

    private void drawTex(GuiGraphics g, String key, float[] r, float alpha) {
        screen.view.drawTex(g, key, r, alpha, 1f);
    }

    private void drawBanner(GuiGraphics g, String who) {
        screen.view.drawBanner(g, who);
    }

    private void drawHp(GuiGraphics g, String who, int hp) {
        screen.view.drawHp(g, who, hp);
    }

    private void drawDice(GuiGraphics g, String who) {
        screen.view.drawDice(g, who);
    }

    private void drawHand(GuiGraphics g, int mx, int my) {
        screen.handView.drawHand(g, mx, my);
    }

    private void drawButton(GuiGraphics g, int mx, int my) {
        // ★ 2026-12：爆回改为「长按准备按钮」开启（原小按钮已删除），长按进度环直接画在准备按钮上。
        boolean koiBakkaiAvailable = screen.S.phase == Phase.PLAY && screen.isKoiThreePlusAttacker();
        float holdProg = 0f;
        if (screen.btnHeld && !screen.btnHoldTriggered && screen.btnHoldStartNs > 0L
                && (koiBakkaiAvailable || (screen.canAttackerThrow() && screen.S.throwStage < 2))) {
            holdProg = Math.min(1f, (System.nanoTime() - screen.btnHoldStartNs) / 1_000_000_000f);
        }
        screen.hud.renderButton(g, mx, my, screen.btnHeld ? screen.PRESS_SHRINK : 1f, holdProg,
                screen.S.throwStage, screen.S.koiBakkaiMode, koiBakkaiAvailable, screen.S.koiCaQueued);
        // ★ 爆回期间衔接 CA 的无文案按钮（原守方红色快捷出牌小按钮及抽屉已删除）
        screen.hud.renderKoiCaButton(g, mx, my, screen.canRequestKoiCa());
    }

    private void drawChoiceButtons(GuiGraphics g, int mx, int my) {
        // ★ 2026-12：守方反攻改为「长按闪避按钮 1.0s」触发（原下半圆「进攻」已删除）；
        //   满足条件且本场尚未用过爆回时给闪避按钮画金色描边。
        boolean koiCounter = screen.isKoiThreePlusDefender();
        float koiHold = 0f;
        if (koiCounter && screen.choiceHeld == 1 && !screen.koiAttackHoldTriggered
                && screen.koiAttackHoldStartNs > 0L) {
            koiHold = Math.min(1f, (System.nanoTime() - screen.koiAttackHoldStartNs) / 1_000_000_000f);
        }
        screen.hud.renderChoice(g, mx, my, screen.width, screen.height,
                screen.choiceHeld == 0 ? screen.PRESS_SHRINK : 1f,
                screen.choiceHeld == 1 ? screen.PRESS_SHRINK : 1f,
                koiCounter, koiHold);
    }
    private void drawHint(GuiGraphics g) {
        BattleState S = screen.S;
        // ★ 2026-12 重构：字幕播报从「硬编码 if/else 分支」改成表驱动注册表
        //   （client/arena/ArenaSubtitleRegistry），按 阶段 / 阵营 / 动作 逐条配置，扩展不再动渲染器。
        String text = com.besson.dice_game.client.arena.ArenaSubtitleRegistry.resolve(
                new com.besson.dice_game.client.arena.ArenaSubtitleRegistry.Ctx(
                        S, screen.opponentName(), screen.pt(), screen.focusK()));
        if (text == null) {
            return;
        }
        screen.hud.renderHint(g, text);
    }

    /**
     * A3 · v34：服务端权威倒计时圆环（右上角，固定青色，顺时针减少）。
     *
     * <p>只用服务端下发的绝对截止 tick（{@code confirmDeadlineTick} /
     * {@code choiceDeadlineTick}）减去本地游戏时钟（{@link ClientClock} + 帧间 {@code partial}），
     * 与服务端超时判定、3 秒加速及挂机惩罚严格同源，彻底消除旧版 7.7s 假条脱节问题。</p>
     */
    void drawCountdownRing(GuiGraphics g, int w, int h, float partial) {
        BattleState S = screen.S;
        long deadline = 0L;
        float totalTicks = 200f;
        String label = null;
        if (S.phase == Phase.PLAY || S.phase == Phase.READY || S.phase == Phase.INTRO) {
            if (screen.srvConfirmDeadline > 0L) {
                deadline = screen.srvConfirmDeadline;
                totalTicks = screen.srvConfirmTotalTicks;
                label = S.phase == Phase.READY ? "等待对手" : "确认";
            } else if (!S.playerIsAttacker && screen.srvChoiceDeadline > 0L) {
                // PvP 守方还在出牌时攻方已先确认：无缝衔接至守方抉择截止窗口
                deadline = screen.srvChoiceDeadline;
                totalTicks = screen.srvChoiceTotalTicks;
                label = "抉择";
            }
        } else if (S.phase == Phase.CHOOSE || S.phase == Phase.DICE_A) {
            deadline = screen.srvChoiceDeadline;
            totalTicks = screen.srvChoiceTotalTicks;
            label = S.playerIsAttacker ? "对手抉择" : "抉择";
        }
        if (deadline <= 0L) {
            return;
        }
        long nowTick = ClientClock.now();
        long leftTick = Math.max(0L, deadline - nowTick);
        // 向上取整到整秒：剩 2.3s 显示 3s，不提前显示 0s
        int sec = (int) ((leftTick + 19L) / 20L);
        // 帧间平滑插值（暂停时锁定在整数 tick 上避免抖动）
        Minecraft mc = screen.minecraft();
        float frac = (mc != null && !mc.isPaused()) ? Math.max(0f, Math.min(1f, partial)) : 0f;
        float leftSmooth = Math.max(0f, (float) (deadline - nowTick) - frac);
        float ratio = totalTicks > 0f ? Math.max(0f, Math.min(1f, leftSmooth / totalTicks)) : 0f;
        screen.hud.renderTimerRing(g, w, h, ratio, sec, label, screen.srvIdlePenalty);
    }

    // ------------------------------------------------------------------ 3D 角色

    private void drawEntity(GuiGraphics g, LivingEntity ent, String who, float yaw, float roll, float alpha) {
        screen.view.drawEntity(g, ent, who, yaw, roll, alpha);
    }

    /**
     * 有实体走正常 3D 渲染；跨维度拿不到实体（或对手是玩家 / 预览实体构造失败）时，
     * 用 {@code ArenaView} 的剪影占位绘制 —— 血条、名称、攻防数值不受影响。
     */
    private void drawEntityOrGhost(GuiGraphics g, LivingEntity ent, String who, float yaw) {
        if (ent != null) {
            drawEntity(g, ent, who, yaw, 0f, 1f);
            return;
        }
        if (screen.S.crossDimension) {
            screen.view.drawCrossDimensionGhost(g, who);
        }
    }

    /** arena2 贴图工具（仅本类初始化用，复制自 ArenaScreen 的 tex 语义）。 */
    private static final class RocketTex {
        static ResourceLocation tex(String p) {
            return ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, BASE + p + ".png");
        }

        static ResourceLocation star() {
            return tex("star");
        }
    }
}
