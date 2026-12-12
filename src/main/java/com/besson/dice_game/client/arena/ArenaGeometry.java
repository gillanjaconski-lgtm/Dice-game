package com.besson.dice_game.client.arena;

import com.besson.dice_game.battle.BattleState;
import com.besson.dice_game.battle.BattleState.Phase;
import com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge;

import net.minecraft.client.player.AbstractClientPlayer;

/**
 * 星斗场几何：元素矩形、角色锚点、偏移、击飞位移、聚焦系数。
 *
 * <p>全部只读状态，供渲染与输入命中共用。</p>
 */
public final class ArenaGeometry {

    private static final float T_DEATH = 2.70f;
    /**
     * 爆回（Bakkai）动画本体在横版视角（yaw=0°）下已自带约 2 身位真实物理前冲
     * （0.48s 达 +1.55 格、1.78s Hit 7 身体达 +1.96 格 / 脚尖 +2.80 格），
     * 在星斗场攻方前移中扣除该自带位移，使 16:9 宽屏几乎零外加滑移、超宽屏仅补足余量。
     */
    private static final float BAKKAI_SELF_ADVANCE_BLOCKS = 1.85f;
    /** 爆回收招站稳（2.60~3.10s）时模型视觉中心相对原起手锚点的水平前移（格），供击杀特写精准居中。 */
    private static final float BAKKAI_END_OFFSET_BLOCKS = 1.63f;

    private final BattleState S;
    private final ArenaMetrics L;
    /** 由 Screen 注入的界面尺寸 */
    public int width;
    public int height;

    public ArenaGeometry(BattleState state, ArenaMetrics layout) {
        this.S = state;
        this.L = layout;
    }

    /** 当前阶段已过时间（秒） */
    private float pt() {
        return (System.nanoTime() - S.phaseStart) / 1_000_000_000f;
    }

    public float[] rect(String id) {
        float[] r = rawRect(id);
        // ★ 2026-11-23（用户要求 2）：剑/盾图标（banner_atk / banner_def）**强制不重叠**。
        //   统一在这里做，drawBannerInner 与 drawDice 都走 rect()，两者都受益。
        if (id != null && id.startsWith("banner_")) {
            String otherId = id.equals("banner_atk") ? "banner_def" : "banner_atk";
            float[] o = rawRect(otherId);
            boolean atk = id.equals("banner_atk");
            float halfSum = (r[2] + o[2]) / 2f + 8f;
            float dxCur = r[0] - o[0];
            if (Math.abs(dxCur) < halfSum) {
                float push = (halfSum - Math.abs(dxCur)) / 2f;
                r[0] += atk ? -push : push;
            }
        }
        return r;
    }

    /** 未做「防重叠」修正的原始矩形（banner 自己在 rect() 里会再调一次）。 */
    private float[] rawRect(String id) {
        ArenaMetrics.Metric e = L.metric(id);
        float[] r = L.px(id, width, height);
        if (e == null || e.bind() == null || e.bind().isEmpty()) {
            return r;
        }
        // ★ 2026-11-23（用户要求 1）：剑盾图标**不再跟随拉近**，而是**冻结在拉开后的位置**。
        //   之前用 applySep=false（回到 base）会让两条一起内移并重叠；这里改成「拉开度固定 1」。
        float sepK = S.contractStart != 0L ? 1f : currentSeparation();
        float[] base = entityBase(e.bind(), false, sepK);
        float ex = base[0];
        float ey = "head".equals(e.ref()) ? base[1] - entityHeight(e.bind()) : base[1];
        return new float[]{r[0] + ex, r[1] + ey, r[2], r[3]};
    }

    /** Same screen-normalized pursuit placement is consumed by GUI, world and shadow passes. */
    public ArenaChasePresentation.Frame placeChase(ArenaChasePresentation.Frame frame) {
        float[] a = entityBase("atk", false), k = entityBase("def", false);
        float direction = k[0] >= a[0] ? 1f : -1f;
        float offscreen = direction > 0 ? -width * .25f : width * 1.25f;
        float enter = frame.enterProgress();
        float x = offscreen + (a[0] - offscreen) * enter;
        if (frame.attacking()) {
            var spec = com.besson.dice_game.combat.KongfuTrigger.byId(frame.attack().animId());
            float pxPerBlock = entityHeight("atk") / (1.8f * 1.12f);
            float inherent = spec == null || !ArenaGeckoBridge.isAvailable() ? 0 : spec.selfAdvanceBlocks() * pxPerBlock;
            float advanceEnd = spec == null ? .20f : Math.max(.05f, spec.advanceEndSec());
            float progress = Math.min(1f, frame.elapsedSec() / advanceEnd);
            float gap = Math.max(0, Math.abs(k[0] - a[0]) - pxPerBlock * .8f - inherent);
            x += direction * gap * progress * progress * (3 - 2 * progress);
        }
        return frame.at(x / Math.max(1, width), a[1] / Math.max(1, height), direction < 0);
    }

    public float[] entityBase(String who) {
        return entityBase(who, true);
    }

    public float[] entityBase(String who, boolean applyFocus) {
        return entityBase(who, applyFocus, true);
    }

    public float[] entityBase(String who, boolean applyFocus, boolean applySep) {
        return entityBase(who, applyFocus, applySep ? currentSeparation() : 0f);
    }

    /** 显式给「拉开程度」0~1 的版本（0 = 不位移，1 = 完全拉开）。 */
    public float[] entityBase(String who, boolean applyFocus, float sepK) {
        boolean atk = "atk".equals(who);
        ArenaMetrics.Metric el = L.metric(atk ? "entity_atk" : "entity_def");
        float x = (el == null ? (atk ? 0.36f : 0.64f) : el.x()) * width;
        float feet = (el == null ? 0.63f : el.y()) * height;
        float sep = sepK * width * 0.06f;
        x += atk ? -sep : sep;
        if (atk && applyFocus && !S.koiCounterBakkai) {
            float at = pt();
            if (S.hasMobAttackAnim() && !S.dodged) {
                com.besson.dice_game.combat.MobAttackStyle mobStyle =
                        com.besson.dice_game.combat.MobAttackStyle.byId(S.attackAnimId);
                float mobElapsed = ArenaMobAttackAnimator.activeElapsedSec(S);
                if (mobStyle != null && mobStyle.motion() == com.besson.dice_game.combat.MobAttackStyle.Motion.WALK_MELEE) {
                    float fwd = mobElapsed >= 0f
                            ? ArenaMobAttackAnimator.meleeWalkProgress(mobStyle, mobElapsed, S.atkLunged)
                            : (S.atkLunged ? 1f : 0f);
                    if (fwd > 0f) {
                        float pxPerBlock = entityHeight(who) / 1.8f;
                        float atkW = (S.atkEntity != null) ? S.atkEntity.getBbWidth() : 0.6f;
                        float defW = (S.defEntity != null) ? S.defEntity.getBbWidth() : 0.6f;
                        ArenaMetrics.Metric ea = L.metric("entity_atk");
                        ArenaMetrics.Metric ed = L.metric("entity_def");
                        float ax = (ea == null ? 0.36f : ea.x()) * width;
                        float dxBase = ((ed == null ? 0.64f : ed.x()) * width) - ax;
                        float gap = dxBase - (atkW * 0.5f + defW * 0.5f) * pxPerBlock - 2f;
                        float fwdOffset = Math.max(0f, gap - pxPerBlock * 0.25f);
                        x += fwdOffset * fwd;
                    }
                } else if (mobStyle != null && mobStyle.motion() == com.besson.dice_game.combat.MobAttackStyle.Motion.ARC_SWOOP
                        && mobElapsed >= 0f) {
                    // 恼鬼沿优雅弧形轨迹飞掠穿过守方，在接触瞬间造成伤害
                    ArenaMobAttackAnimator.SwoopSample swoop = ArenaMobAttackAnimator.sampleVexSwoop(mobElapsed);
                    float pxPerBlock = entityHeight(who) / 1.8f;
                    ArenaMetrics.Metric ed = L.metric("entity_def");
                    float defX = (ed == null ? 0.64f : ed.x()) * width + sep;
                    x = x + (defX - x) * swoop.xProgress();
                    feet -= swoop.liftBlocks() * (1f - focusK()) * pxPerBlock;
                }
            } else if (S.hasPlayerCustomAttackAnim() || S.attackAnimDuration > 0.8f) {
                x += customAnimAdvancePx(who, at);
            } else if ((S.phase == Phase.ATTACK || S.phase == Phase.WAIT_CHAIN || S.phase == Phase.DEATH)
                    && S.attackElapsedSec() >= 0f && S.attackElapsedSec() < 0.30f
                    && !ArenaChipPoseScope.hasThreeDirt(S.atkChipAnimMode)
                    && !(S.originalAttack != null && S.originalAttack.throwStage() > 0)) {
                // H5：原版挥手（0.3s）的前冲使用独立计时，不因致死切 DEATH/WAIT_CHAIN 瞬间清零
                float sat = S.attackElapsedSec();
                float k;
                if (sat < 0.06f) {
                    k = sat / 0.06f;
                } else {
                    k = 1f - (sat - 0.06f) / 0.17f;
                }
                x += width * 0.12f * Math.max(0f, Math.min(1f, k));
            }
        }
        // ★ 2026-12：守方锦鲤反击爆回 —— 守方<b>不换位</b>，改为朝攻方（向左）做与攻方爆回对称的前冲。
        if (!atk && applyFocus && S.koiCounterBakkai && (!S.dodged || S.koiCounterBakkai)) {
            x -= customAnimAdvancePx("def", pt());
        }
        if (!atk && applyFocus && (!S.dodged || S.koiCounterBakkai) && !S.koiCounterBakkai
                && (S.phase == Phase.ATTACK
                        || S.phase == Phase.SETTLE
                        || S.phase == Phase.WAIT_CHAIN
                        || S.phase == Phase.CHASE)) {
            // H2：主命中受击后仰覆盖 WAIT_CHAIN / CHASE，跟随真实伤害到达时刻完整播完 0.24s 后仰
            float at;
            if (S.hasCustomAttackAnim() || S.attackAnimDuration > 0.8f || S.phase != Phase.ATTACK) {
                if (S.hitFxStart == 0L) {
                    at = -1f;   // 还没到主命中点，不做主受击后仰
                } else {
                    at = (System.nanoTime() - S.hitFxStart) / 1_000_000_000f + 0.09f;
                }
            } else {
                at = pt();
            }
            if (at > 0.09f && at < 0.33f) {
                float k = (at - 0.09f) / 0.24f;
                x += width * 0.02f * (float) Math.sin(Math.min(1f, k) * Math.PI);
            }
            // 2. 多段招式前段子打击轻量后仰 + 交替微抖（0.11s，纯视觉不改血量）
            if (S.phase == Phase.ATTACK && S.subHitFlashStartNs != 0L) {
                float se = (System.nanoTime() - S.subHitFlashStartNs) / 1_000_000_000f;
                if (se >= 0f && se < 0.11f) {
                    float sk = se / 0.11f;
                    float subRecoil = width * 0.011f * (float) Math.sin(sk * Math.PI);
                    float subJitter = width * 0.0035f * (1f - sk) * S.subHitShakeDir;
                    x += subRecoil + subJitter;
                }
            }
        }
        if (atk && applyFocus && !S.koiCounterBakkai) {
            float fk = focusK();
            if (fk > 0f) {
                float targetCenterX = width / 2f;
                com.besson.dice_game.combat.KongfuTrigger.AttackAnimSpec spec =
                        com.besson.dice_game.combat.KongfuTrigger.byId(S.attackAnimId);
                if (spec != null && spec.endOffsetBlocks() > 0f
                        && (!S.dodged || S.koiCounterBakkai) && animationActor() instanceof AbstractClientPlayer
                        && ArenaGeckoBridge.isAvailable() && S.kongfuStartMs != 0L) {
                    // 收招后人物视觉中心在原锚点右侧 +endOffsetBlocks 格，扣除该偏移让胜利特写精准居中
                    targetCenterX -= (entityHeight(who) / 1.8f) * spec.endOffsetBlocks();
                }
                x = x + (targetCenterX - x) * fk;
            }
        }
        return new float[]{x, feet};
    }

    /**
     * 自定义招式（爆回 / 常规武器普攻）出手方贴身的水平位移（像素，<b>正值 = 朝对手方向</b>）。
     *
     * <p>守方反击爆回时由调用方取负号，得到与攻方爆回对称的「从右往左」前冲。</p>
     */
    private float customAnimAdvancePx(String who, float at) {
        com.besson.dice_game.combat.KongfuTrigger.AttackAnimSpec spec =
                com.besson.dice_game.combat.KongfuTrigger.byId(S.attackAnimId);
        float advStart = spec != null ? spec.advanceStartSec() : 0.25f;
        float advEnd = spec != null ? spec.advanceEndSec() : 0.50f;
        float advSpan = Math.max(0.05f, advEnd - advStart);
        float elapsed = S.kongfuStartMs != 0L
                ? Math.max(0f, (System.currentTimeMillis() - S.kongfuStartMs) / 1000f)
                : at;
        // ★ 2026-11-23（用户要求 3）：**未击杀时不再瞬移回原位** ——
        //   伤害一旦落地就把「已贴身」记为持久状态，之后任何阶段都保持在贴身位置。
        float fwd;
        if (S.atkLunged) {
            fwd = 1f;
        } else if (S.phase == Phase.ATTACK) {
            float k = elapsed >= advStart ? Math.min(1f, (elapsed - advStart) / advSpan) : 0f;
            fwd = k * k * (3f - 2f * k);
        } else {
            fwd = 0f;
        }
        if (fwd <= 0f) {
            return 0f;
        }
        // 守方体积大时会把攻方挡住 → 位移距离按「双方本体宽度」动态算，贴到守方边缘就停。
        float pxPerBlock = entityHeight(who) / 1.8f;
        float atkW = (S.atkEntity != null) ? S.atkEntity.getBbWidth() : 0.6f;
        float defW = (S.defEntity != null) ? S.defEntity.getBbWidth() : 0.6f;
        ArenaMetrics.Metric ea = L.metric("entity_atk");
        ArenaMetrics.Metric ed = L.metric("entity_def");
        float ax = (ea == null ? 0.36f : ea.x()) * width;
        float dxBase = ((ed == null ? 0.64f : ed.x()) * width) - ax;
        float gap = dxBase - (atkW * 0.5f + defW * 0.5f) * pxPerBlock - 2f;
        float fwdOffset = Math.max(0f, gap - pxPerBlock * 0.5f);   // 再后退半格
        boolean actorIsPlayer = ("def".equals(who) ? S.defEntity : S.atkEntity) instanceof AbstractClientPlayer;
        if (spec != null && spec.selfAdvanceBlocks() > 0f
                && (!S.dodged || S.koiCounterBakkai) && actorIsPlayer
                && ArenaGeckoBridge.isAvailable()) {
            // 扣除动画本体自带跨步与武器前伸覆盖距离，避免冲穿对手
            fwdOffset = Math.max(0f, fwdOffset - pxPerBlock * spec.selfAdvanceBlocks());
        }
        return fwdOffset * fwd;
    }
    /** 返回当前帧怪物攻方相对地面的额外垂直抬升高度（格，供 Iris 3D 世界舞台与恼鬼弧线俯冲 1:1 同步）。 */
    public float mobAtkLiftBlocks() {
        if (!S.hasMobAttackAnim() || S.dodged) {
            return 0f;
        }
        com.besson.dice_game.combat.MobAttackStyle style =
                com.besson.dice_game.combat.MobAttackStyle.byId(S.attackAnimId);
        if (style == null || style.motion() != com.besson.dice_game.combat.MobAttackStyle.Motion.ARC_SWOOP) {
            return 0f;
        }
        float elapsed = ArenaMobAttackAnimator.activeElapsedSec(S);
        if (elapsed < 0f) {
            return 0f;
        }
        return ArenaMobAttackAnimator.sampleVexSwoop(elapsed).liftBlocks() * (1f - focusK());
    }

    /** 本轮真正出手播动画的实体（守方反击爆回/CA 时为守方）。 */
    private net.minecraft.world.entity.LivingEntity animationActor() {
        return S.koiCounterBakkai ? S.defEntity : S.atkEntity;
    }

    /** 当前出手方是否正在播放自带真实物理前冲的 GeckoLib「爆回」动画。 */
    private boolean isBakkaiSelfAdvancing() {
        return ArenaGeckoBridge.ANIM_BAKKAI.equals(S.attackAnimId)
                && (!S.dodged || S.koiCounterBakkai)
                && animationActor() instanceof AbstractClientPlayer
                && ArenaGeckoBridge.isAvailable();
    }

    public float entityHeight(String who) {
        ArenaMetrics.Metric el = L.metric("entity_" + who);
        return (el == null ? 0.30f : el.h()) * height;
    }

    public float currentSeparation() {
        // ★ 2026-11-23（用户要求 1）：守方抉择后「拉近」——严格复刻开场「拉开」（同 0.10s、同系数），
        //   把 0→1 反过来播成 1→0，位移方向相反。
        if (S.contractStart != 0L) {
            float k = (System.nanoTime() - S.contractStart) / 1_000_000_000f / 0.10f;
            return Math.max(0f, 1f - Math.min(1f, Math.max(0f, k)));
        }
        if (S.sepStart == 0L) {
            return 0f;
        }
        float k = (System.nanoTime() - S.sepStart) / 1_000_000_000f / 0.10f;
        return Math.min(1f, Math.max(0f, k));
    }

    public float[] defFly() {
        if (!S.defeated || S.phase != Phase.DEATH) {
            return new float[]{0f, 0f, 0f};
        }
        float t = pt();
        // A pursuit/counter death is a real hit even when the original main attack was dodged.
        float freeze = 0.11f;
        if (t <= freeze) {
            return new float[]{0f, 0f, 0f};
        }
        float k = Math.min(1f, (t - freeze) / 0.60f);
        float dist = (float) Math.hypot(width, height) * 1.2f * k * k;
        float dx = (float) (dist * Math.cos(Math.toRadians(-25)));
        float dy = (float) (dist * Math.sin(Math.toRadians(-25)));
        // ★ 2026-12：守方反击爆回时被打飞的是<b>攻方槽位</b>，击飞方向随之镜像（向左上）
        if (S.koiCounterBakkai) {
            dx = -dx;
        }
        return new float[]{dx, dy, -65f * k};
    }

    public float focusK() {
        if (!S.defeated || (S.phase != Phase.DEATH && S.phase != Phase.FADE)) {
            return 0f;
        }
        float t = S.phase == Phase.DEATH ? pt() : T_DEATH + pt();
        float k = (t - 1.05f) / 0.20f;
        return Math.min(1f, Math.max(0f, k));
    }
}
