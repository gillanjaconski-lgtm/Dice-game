package com.besson.dice_game.client;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.battle.BattleState;
import com.besson.dice_game.battle.BattleState.Phase;

import net.minecraft.client.Minecraft;

/**
 * 星斗场战斗阶段状态机委托（ArenaScreen 拆分）。
 *
 * <p><b>纯搬移</b>：本类的 {@link #tick()} 方法体从 {@code ArenaScreen.tick()} 整块移出，
 * 每帧/每 tick 的执行顺序、早退逻辑、服务端兜底判定（攻击动画回执 / 阶段截止时间 /
 * choiceOverdue / confirmOverdue / hitAckOverdue 等）与拆分前逐字一致，行为完全等价。
 * 服务端兜底仍由服务端 {@code ArenaBattles} 负责，客户端不新增判定、不改时序。</p>
 *
 * <p>状态字段仍由 {@code ArenaScreen} 持有，本类只持有 {@link #screen} 引用访问。</p>
 */
public final class ArenaPhaseController {

    private final ArenaScreen screen;

    /**
     * 守方锦鲤「进攻」反击爆回：本轮真正出手的是守方。
     *
     * <p>★ 2026-12 方向修正：<b>不再对调攻/守槽位</b>（旧实现会把守方瞬移到攻方位置再播爆回，
     * 血条也跟着换位）。现在守方留在原位，由 {@code ArenaView} 以<b>镜像（从右往左）</b>播放爆回，
     * 与「自己作为攻方用爆回」时的从左往右完全对称。</p>
     */

    public ArenaPhaseController(ArenaScreen screen) {
        this.screen = screen;
    }

    public void tick() {
        BattleState S = screen.S;

        // 统一由服务端权威倒计时（10s / 挂机折减 / 3s 加速）驱动，不再由客户端 7.7s 抢先自动提交。
        // 服务端触发 autoConfirm() / forceDefense() 下发对应结果包后，下面 PLAY / CHOOSE 分支即时无缝推进，
        // 并保留截止后 +15 tick（0.75s）的丢包兜底，确保绝不卡死。

        float t = screen.pt();

        // v30：入场动画结束后再等 0.3 秒才叠「额外攻击」，让人先看清局外数值
        if (screen.boostAtMillis > 0L && System.currentTimeMillis() >= screen.boostAtMillis) {
            screen.boostAtMillis = 0L;
            if (!screen.panelBoosted && screen.panel != null && screen.panel.length == 4) {
                screen.panelBoosted = true;
                // P1-1：这里只调 screen.readStats() 会把血量覆盖回「客户端同步的实体血量」，
                // 而 BattleRules.readStats() 只读 getHealth()、<b>不含黄心</b> ——
                // 带 4 点黄心进场（虚拟 24/24）会在入场动画结束 0.3 秒后跳成 20。
                // 面板攻防可以本地重读，血量必须立刻用服务端下发的那份盖回来。
                screen.readStats();
                screen.applyServerStats();
            }
        }

        if (screen.pressed && !screen.pressHandled && (System.nanoTime() - screen.pressTime) / 1_000_000_000f >= 0.12f) {
            screen.pressHandled = true;
            screen.go(Phase.READY);
        }
        // ★ 2026-12 爆回操作方式调整：原「爆回小按钮」已删除。
        //   1.0s 长按准备按钮：满足爆回条件（锦鲤 + 龙鳞 ≥ 3 + 本轮攻方）→ 开启爆回（开启后无法取消）；
        //   ★ 已开启爆回后<b>再次长按</b>（或继续按住到 2.0s）→ <b>预约 CA</b>：本轮只播 CA、不播爆回
        //   （服务端在判定时权威扣 18 方块值并直接下发 CA 动画）。
        //   开启爆回后<b>替换掉投掷功能</b>（长按不再切投掷 / 蓄力投掷）。
        boolean koiBakkaiAvailable = screen.isKoiThreePlusAttacker() && S.koiBakkaiMode <= 0;
        if (screen.btnHeld && screen.btnHoldStartNs > 0L && S.phase == Phase.PLAY) {
            long heldNs = System.nanoTime() - screen.btnHoldStartNs;
            if (!screen.btnHoldTriggered && heldNs >= 1_000_000_000L) {
                screen.btnHoldTriggered = true;
                if (koiBakkaiAvailable) {
                    ArenaScreen.playLongPressDing();
                    screen.sendKoiAction(com.besson.dice_game.net.ArenaKoiActionPayload.ARM);
                } else if (S.koiBakkaiMode > 0) {
                    // 已开启爆回后的「再次长按」→ 预约 CA（本轮只播 CA、不播爆回）
                    screen.btnHoldGoldTriggered = true;
                    ArenaScreen.playLongPressDing();
                    screen.sendKoiAction(com.besson.dice_game.net.ArenaKoiActionPayload.CA_AHEAD);
                } else if (S.koiBakkaiMode <= 0 && screen.canAttackerThrow()) {
                    int nextStage = Math.min(2, S.throwStage + 1);
                    if (nextStage != S.throwStage) {
                        ArenaScreen.playLongPressDing();
                        screen.requestThrowStage(nextStage);
                    }
                }
            } else if (screen.btnHoldTriggered && !screen.btnHoldGoldTriggered
                    && S.koiBakkaiMode > 0 && heldNs >= 2_000_000_000L) {
                // 继续按住到 2.0s：同样预约 CA（覆盖「一次按住不放」的玩家习惯）
                screen.btnHoldGoldTriggered = true;
                ArenaScreen.playLongPressDing();
                screen.sendKoiAction(com.besson.dice_game.net.ArenaKoiActionPayload.CA_AHEAD);
            }
        }
        // 1.0s 长按检测②：锦鲤守方（层数 ≥ 3 且本场尚未用过爆回）长按「闪避」按钮 → 触发守方反攻（爆回）
        //   ★ 2026-12：原「下半圆进攻」已删除，改为长按闪避按钮；短按仍是普通闪避。
        if (screen.choiceHeld == 1 && !screen.koiAttackHoldTriggered && screen.koiAttackHoldStartNs > 0L
                && S.phase == Phase.CHOOSE && screen.isKoiThreePlusDefender()) {
            if (System.nanoTime() - screen.koiAttackHoldStartNs >= 1_000_000_000L) {
                screen.koiAttackHoldTriggered = true;
                screen.choiceHeld = -1;
                screen.koiAttackHoldStartNs = 0L;
                ArenaScreen.playLongPressDing();
                screen.input.applyChoice(1, 1);
            }
        }
        // ★ 爆回 → CA 无缝衔接：爆回最后一击（1.78s）定格结束后切换为 CA 动画并重新起播
        //   ★ 2026-12：爆回已经击杀目标时不衔接 CA（服务端也会退还 18 方块值）。
        //   ★ 2026-12：只有「守方反击爆回」会走到这里；攻方预约 CA 时服务端直接下发 CA 动画
        //   （isBakkaiAnim() 为 false），不存在衔接这一步。
        switch (screen.S.phase) {
            case INTRO -> {
                if (t >= ArenaScreen.INTRO_GROW + ArenaScreen.INTRO_SHRINK) {
                    // v30：入场动画结束 → 0.3 秒后再把筹码/技能给的额外攻防叠上去
                    if (!screen.panelBoosted && screen.boostAtMillis == 0L && screen.panel != null && screen.panel.length == 4) {
                        screen.boostAtMillis = System.currentTimeMillis() + 300L;
                    }
                    screen.go(Phase.PLAY);
                }
            }
            case PLAY -> {
                // 1) 服务端已结束准备并下发攻方骰点（含 PvP 攻/守双方及 PvE），或已代判防御 → 立即推进
                if (screen.srvAtkDice >= 0) {
                    screen.confirmSent = true;
                    screen.go(Phase.READY);
                    break;
                }
                if (!screen.S.playerIsAttacker && screen.srvJudgeReady) {
                    screen.confirmSent = true;
                    screen.go(Phase.READY);
                    break;
                }
                // 2) 丢包兜底：超过服务端截止 0.75s 仍未收到推进包，客户端自动进入 READY 走超时保护链
                long activeDeadline = screen.srvConfirmDeadline > 0L
                        ? screen.srvConfirmDeadline
                        : (!screen.S.playerIsAttacker ? screen.srvChoiceDeadline : 0L);
                if (activeDeadline > 0L && !screen.pressed && ClientClock.now() >= activeDeadline + 15L) {
                    screen.pressed = true;
                    screen.pressTime = System.nanoTime();
                    screen.pressHandled = false;
                }
            }
            case READY -> {
                if (t >= ArenaScreen.T_READY) {
                    if (!screen.confirmSent) {
                        screen.confirmSent = true;
                        screen.waitStart = System.nanoTime();
                        // B2a：骰点由服务端掷，客户端只等
                        com.besson.dice_game.net.ClientNet.send(
                                new com.besson.dice_game.net.ArenaConfirmPayload(screen.activeSid));
                    }
                    // #4：PvP 一方先点准备等待对方 3 秒准备倒计时期间，不触发「服务端骰点超时」误关界面
                    if (screen.srvAtkDice < 0 && screen.srvConfirmDeadline > 0L
                            && ClientClock.now() < screen.srvConfirmDeadline + 100L) {
                        screen.waitStart = System.nanoTime();
                    }
                    if (screen.srvAtkDice < 0 && screen.waitExpired()) {
                        // 服务端没回包 = 会话已死。绝不本地伪造骰点（裁定 §六）：
                        // 伪造出来的 A 服务端不认，客户端会一直等判定，界面永远卡死。
                        DiceGameMod.LOGGER.warn("[星斗场] 服务端骰点超时，关闭界面");
                        screen.closeFromServer(screen.activeSid, "骰点超时");
                        return;
                    }
                    if (screen.srvAtkDice >= 0) {
                        screen.S.atkDice = screen.srvAtkDice;
                        // ArenaRollPayload 里的牌值永远是「攻方」的合计 —— 不管本端是攻还是守，
                        // 都应写进 atkCardBonus。守方自己的牌值由 ArenaJudgePayload 的
                        // defCardBonus 下发（以前这里写到 defCardBonus，导致守方界面少了攻方加成）。
                        screen.S.atkCardBonus = screen.srvCardBonus;
                        screen.S.sepStart = System.nanoTime();
                        screen.go(Phase.DICE_A);
                    }
                }
            }
            case DICE_A -> {
                if (!screen.S.sixPlayed && t >= ArenaScreen.DICE_ROLL) {
                    screen.S.sixPlayed = true;
                    ArenaSound.play(ArenaSound.Sfx.DICE_ROLL);
                    if (screen.S.atkDice == 6) {
                        DiceGameMod.LOGGER.info("[星斗场] 骰 6 音效 已绑定={} 实际音量={}",
                                ArenaSound.isBound(ArenaSound.Sfx.DICE_MAX),
                                ArenaSound.effectiveVolume(ArenaSound.Sfx.DICE_MAX));
                        ArenaSound.play(ArenaSound.Sfx.DICE_MAX);
                    }
                }
                // 攻方骰点结果出来后停留 0.5s，再进入守方选择
                if (t >= ArenaScreen.DICE_ROLL + 0.50f) {
                    screen.go(Phase.CHOOSE);
                }
            }
            case CHOOSE -> {
                if (screen.S.playerIsAttacker) {
                    // 生物守方：立刻抉择（小僵尸/蠹虫/骷髅闪避，其余防御）
                    screen.S.choiceDefense = screen.mobChoosesDefense();
                    screen.S.pendingDodgeSwitch = false;
                    screen.S.dodgeSwitched = true;
                    screen.sendChoice();
                    screen.go(Phase.CHOSEN);
                }
                // 玩家守方：等待点击「防御 / 闪避」；若服务端超时兜底已落地（srvJudgeReady）立即同步推进
                if (screen.srvJudgeReady) {
                    screen.S.choiceDefense = !(screen.srvDodged || screen.srvDodgeFailed);
                    screen.S.pendingDodgeSwitch = false;
                    screen.S.dodgeSwitched = true;
                    screen.choiceSent = true;
                    screen.go(Phase.CHOSEN);
                } else if (screen.srvChoiceDeadline > 0L && !screen.choiceSent
                        && ClientClock.now() >= screen.srvChoiceDeadline + 15L) {
                    screen.S.choiceDefense = true;
                    screen.S.pendingDodgeSwitch = false;
                    screen.S.dodgeSwitched = true;
                    screen.sendChoice();
                    screen.go(Phase.CHOSEN);
                }
            }
            case FAILED -> {
                if (t >= 0.50f) {
                    screen.go(Phase.SECOND);
                }
            }
            case DODGED -> {
                if (t >= 0.50f) {
                    screen.go(Phase.ATTACK);
                }
            }
            case CHOSEN -> {
                if (screen.S.playerIsAttacker && screen.S.pendingDodgeSwitch && !screen.S.dodgeSwitched && t >= 0.50f) {
                    screen.S.dodgeSwitched = true;
                    screen.S.choiceDefense = false;   // 切换为「选择了闪避」
                }
                float need = screen.S.pendingDodgeSwitch ? 1.00f : 0.50f;
                // 只在服务端判定到达后才继续。客户端不再伪造判定（会造成与服务端不一致）
                if (t >= need && screen.srvJudgeReady) {
                    // ★ 2026-11-23（用户要求 2/1）：字幕「XX 选择了防御/闪避！」已完整播 `need` 秒，
                    //   此刻才继续后续流程，并**在此刻开始拉近**（不会与字幕/攻击动画同时发生）。
                    if (screen.S.contractStart == 0L) {
                        screen.S.contractStart = System.nanoTime();
                    }
                    screen.go(Phase.DICE_D);
                } else if (t > need + JUDGE_WAIT_HARD_LIMIT_SEC) {
                    // ★ 2026-12 修复「守方选完闪避后直接退出星斗场、目标受伤、无后续动画」：
                    //   旧实现在 0.5s + 3s 等不到判定包就 closeFromServer()，界面一关就会发
                    //   ArenaCancelPayload，服务端 cancel() 立刻 forceDefense()+settle() 把挂起的
                    //   爆回伤害直接打在目标身上并结束会话 —— 表现为「直接退出 + 目标受伤 + 没动画」。
                    //   现在判定包迟到时**不再关界面**（服务端自己有 choiceOverdue → forceDefense
                    //   与 70s 安全阀兜底，一定会发关闭包），只保留一个很长的防卡死上限。
                    DiceGameMod.LOGGER.warn(
                            "[星斗场] 判定包超过 {}s 仍未到达，兜底关闭界面（正常应由服务端安全阀关闭）",
                            JUDGE_WAIT_HARD_LIMIT_SEC);
                    screen.closeFromServer(screen.activeSid, "判定超时");
                }
            }
            case DICE_D -> {
                if (!screen.S.sixPlayed && t >= ArenaScreen.DICE_ROLL) {
                    screen.S.sixPlayed = true;
                    ArenaSound.play(ArenaSound.Sfx.DICE_ROLL);
                    if (screen.S.defDice == 6) {
                        ArenaSound.play(ArenaSound.Sfx.DICE_MAX);
                    }
                }
                if (t >= ArenaScreen.DICE_ROLL + 0.30f) {
                    // B2a：闪避判定由服务端给出，客户端不再自己比大小
                    screen.S.defDice = screen.srvDefDice;
                    screen.S.dodged = screen.srvDodged;
                    // ★ 守方锦鲤「进攻」反击爆回：服务端的 dodged=true 只表示「守方免疫本次伤害」，
                    //   本轮真正出手的是守方（对攻方打爆回）。招式演出全部要求 !dodged，
                    //   这里放行，让流程走 SECOND → RESOLVE → ATTACK；守方留在原位、镜像播放。
                    if (isKoiCounterBakkai(screen)) {

                        screen.S.koiCounterBakkai = true;
                    }
                    if (screen.srvDodgeFailed) {
                        // 闪避失败：骰点直接归零，任何加成都不再生效
                        screen.S.defDice = 0;
                        screen.S.defCardBonus = 0;
                        screen.S.dodgeFailed = true;
                    }
                    if (screen.S.dodged && !screen.S.koiCounterBakkai) {
                        screen.S.lethal = false;
                        screen.go(Phase.DODGED);
                    } else if (screen.S.dodgeFailed) {
                        screen.go(Phase.FAILED);
                    } else {
                        screen.go(Phase.SECOND);
                    }
                }
            }
            case SECOND -> {
                if (t >= 0.40f) {
                    // v37：致死判定<b>不在这里做</b>了。
                    // 旧实现用 screen.srvDefHpAfter（= 当前血量 − 公式伤害的预测）判死，
                    // 一旦保护附魔/抗性让实际掉血变少，就会「播了击飞但怪还站着」；
                    // 反过来预测存活、实际致死时则一次击飞都不播。
                    // 现在只重置标记，等 ArenaVitalsPayload 带着实际血量到达后由
                    // sessionVitals() 置 lethalDecided，ATTACK 阶段据此分流。

                    screen.go(Phase.RESOLVE);
                }
            }
            case RESOLVE -> {
                if (t >= ArenaScreen.T_RESOLVE) {
                    screen.go(Phase.ATTACK);
                    // ★ 用户 2026-11-17 裁定：攻击动画开始的同一刻就请求伤害落地。
                    //   这样整个 0.75 秒动画期间都能收到服务端的实际伤害与实际血量，
                    //   致死判定也能改用实际值而不是预测值。
                    //   ⚠ 不再区分 lethal：致死也必须发回执，否则服务端 settle() 不触发，
                    //   伤害只能等 HIT_ACK_TIMEOUT_TICKS（120 tick ≈ 6 秒）超时兜底落地 ——
                    //   旧实现「打死了但击飞动画不播」的根因就在这里。
                    //   闪避成功（dodged）伤害为 0，不发。
                    if ((!screen.S.dodged || screen.S.koiCounterBakkai)) {
                        screen.requestHitSettle();
                    }
                }
            }
            case ATTACK -> {
                if (!screen.animStartSent) screen.beginCustomAttackAnim();
                screen.tickDeferredVitals();
                if (screen.S.phase == Phase.ATTACK && screen.mainPresentationFinished()) screen.enterChainWait();
            }
            case WAIT_CHAIN, CHASE -> screen.tickChainWait();
            case SETTLE -> {
                if (t >= 1.54f && isCustomAnimFinished(screen) && screen.roundComplete) {
                    if (!screen.counterDone && !screen.S.lethal && screen.canCounter()) {
                        screen.startCounter();
                    } else {
                        screen.go(Phase.FADE);
                    }
                }
            }
            case DEATH -> {
                boolean caActive = com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge
                        .isCaAnim(screen.S.attackAnimId)
                        && (!screen.S.dodged || screen.S.koiCounterBakkai)
                        && screen.S.kongfuStartMs != 0L
                        && com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.isCaReady();
                // H5：CA 动画仍在播满收尾（10.86s）期间，延后胜利彩带与欢呼，避免覆盖砸地与「劇終」淡出
                boolean caStillPlaying = caActive
                        && ((System.currentTimeMillis() - screen.S.kongfuStartMs) / 1000f)
                                < screen.customAttackAnimTotalSec();
                if (!caActive && screen.S.smokePos == null && t >= 0.55f) {
                    float[] base = screen.entityBase("def", false);
                    float ang = (float) Math.toRadians(-25);
                    float dx = (float) Math.cos(ang);
                    float dy = (float) Math.sin(ang);
                    float px = base[0];
                    float py = base[1];
                    // 沿击飞方向走到屏幕边缘（留 40px 边距）
                    float kx = dx > 0 ? (screen.width - 20f - px) / dx : Float.MAX_VALUE;
                    float ky = dy < 0 ? (20f - py) / dy : Float.MAX_VALUE;
                    float k = Math.max(0f, Math.min(kx, ky));
                    float ex = Math.max(20f, Math.min(screen.width - 20f, px + dx * k));
                    float ey = Math.max(20f, Math.min(screen.height - 20f, py + dy * k));
                    screen.S.smokePos = new float[]{ex, ey};
                    screen.S.smokeStart = System.nanoTime();
                    // 白色反方向冲击：朝击飞的反方向（左下）喷射
                    float back = (float) Math.toRadians(155);
                    for (int i = 0; i < 34; i++) {
                        // 角度、速度、位置、寿命全部随机
                        float spread = (float) ((Math.random() - 0.5) * Math.toRadians(46));
                        float a2 = back + spread;
                        float spd = 340f + (float) Math.random() * 720f;
                        float jx = (float) (Math.random() - 0.5) * 26f;
                        float jy = (float) (Math.random() - 0.5) * 26f;
                        float life = 0.26f + (float) Math.random() * 0.26f;
                        screen.S.shockFx.add(new float[]{
                                screen.S.smokePos[0] + jx, screen.S.smokePos[1] + jy,
                                (float) Math.cos(a2) * spd, (float) Math.sin(a2) * spd,
                                System.nanoTime(), 6f + (float) Math.random() * 20f, life});
                    }
                }
                if (!screen.S.confettiSpawned && t >= 1.30f && !caStillPlaying) {
                    screen.S.confettiSpawned = true;
                    screen.fx.spawnConfetti(screen.width);
                }
                // 落地震动 0.5s → 结果提醒 + 胜利欢呼 0.8s
                if (!screen.S.landPlayed && t >= 0.55f) {
                    screen.S.landPlayed = true;
                    if (!caActive) {
                        ArenaSound.play(ArenaSound.Sfx.LAND_SHAKE);
                    }
                }
                if (!screen.S.resultPlayed && t >= 1.35f && !caStillPlaying) {
                    screen.S.resultPlayed = true;
                    ArenaSound.play(ArenaSound.Sfx.RESULT);
                    ArenaSound.play(ArenaSound.Sfx.VICTORY);
                }
                if (t >= ArenaScreen.T_DEATH && isCustomAnimFinished(screen) && screen.roundComplete
                        && !screen.chase.busy() && screen.chase.now() >= screen.finalEndTick) {
                    screen.go(Phase.FADE);
                }
            }
            case FADE -> {
                if (t >= ArenaScreen.T_FADE
                        && (screen.pendingServerClose
                                || (screen.exitReady && screen.chase.now() >= screen.exitReadyEndTick)
                                || t >= ArenaScreen.T_FADE + 1.0f)) {
                    screen.finishFromFade();
                }
            }
            default -> {
            }
        }
    }

    /**
     * 本轮 ATTACK 阶段应持续多久（秒）：以服务端下发的 {@code S.attackAnimDuration} 为准
     * （原版 0.75s；爆回 1.78s 命中后即推进后续流程）。
     */
    private static float attackDuration(ArenaScreen screen) {
        return screen.S.attackAnimDuration > 0f ? screen.S.attackAnimDuration : ArenaScreen.T_ATTACK;
    }

    /**
     * ★ 2026-12：招式自己的「已播秒数」时钟。
     *
     * <p>平时就是 ATTACK 阶段时钟 {@code t}；一旦爆回 → CA 无缝衔接（{@code S.koiCaChained}），
     * 招式时钟必须改成「CA 从 {@code S.kongfuStartMs} 起播到现在」—— 否则用阶段时钟去比 CA 的
     * flow 会提前约 2 秒触发「结果敲铃 + 推进」，CA 动画还没播完就响铃并被状态机掐掉。</p>
     *
     * <p>★ 2026-12：<b>攻方直出 CA</b>（服务端在判定包里直接下发 CA 动画）同样必须用招式时钟：
     * CA 的 flow 是 9.98s，而 ATTACK 阶段时钟从 0 起算，两者在「CA 起播那一刻」就已经对齐，
     * 但只要客户端晚启动动画（{@code kongfuStartMs} 晚于阶段起点）就会提前敲铃，
     * 所以这里对「CA 动画 + 已起播」一律改用招式自己的已播秒数。</p>
     */
    private static float flowClock(ArenaScreen screen, float phaseT) {
        BattleState S = screen.S;
        boolean caPlaying = (S.koiCaChained
                || com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge
                        .isCaAnim(S.attackAnimId))
                && S.kongfuStartMs != 0L;
        if (caPlaying) {
            return Math.max(0f, (System.currentTimeMillis() - S.kongfuStartMs) / 1000f);
        }
        return phaseT;
    }

    /**
     * CHOSEN 阶段等判定包的<b>兜底</b>上限（秒）。
     *
     * <p>★ 2026-12：判定包迟到时不再立刻关界面（关界面会发 cancel → 服务端当场结算挂起伤害，
     * 表现为「直接退出星斗场 + 目标受伤 + 无后续动画」）。服务端自己有 choiceOverdue →
     * forceDefense 与 70 秒安全阀兜底，一定会发关闭包，这里只防「服务端整个没了」的卡死。</p>
     */
    private static final float JUDGE_WAIT_HARD_LIMIT_SEC = 45.0f;

    /**
     * 当前自定义攻击动画是否已播满完整总时长（如爆回 3.10s）。
     * 未装 GeckoLib 4 或未播放自定义动画时恒为 {@code true}，绝不阻塞流程。
     */
    private static boolean isCustomAnimFinished(ArenaScreen screen) {
        if (!screen.S.hasCustomAttackAnim() || (screen.S.dodged && !screen.S.koiCounterBakkai) || screen.S.kongfuStartMs == 0L) {
            return true;
        }
        com.besson.dice_game.combat.MobAttackStyle mobStyle =
                com.besson.dice_game.combat.MobAttackStyle.byId(screen.S.attackAnimId);
        if (mobStyle != null) {
            float elapsed = (System.currentTimeMillis() - screen.S.kongfuStartMs) / 1000f;
            return elapsed >= mobStyle.totalSeconds();
        }
        if (!(screen.animationActor() instanceof net.minecraft.client.player.AbstractClientPlayer)) {
            return true;
        }
        if (!com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.isAvailable()) {
            return true;
        }
        if (com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.isCaAnim(screen.S.attackAnimId)
                && !com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge.isCaReady()) {
            return true;
        }
        float elapsed = (System.currentTimeMillis() - screen.S.kongfuStartMs) / 1000f;
        return elapsed >= screen.customAttackAnimTotalSec();
    }

    // ------------------------------------------------------------------
    // 守方锦鲤「进攻」反击爆回：攻/守槽位适配
    // ------------------------------------------------------------------

    /**
     * 本轮是否为「守方锦鲤选『进攻』→ 反击爆回」。
     *
     * <p>服务端此时下发 {@code dodged = true}（守方免疫本次伤害）+ 爆回动画 ID + 守方进攻模式；
     * 真正出手的是<b>守方</b>（对攻方打爆回多段）。注意攻方主动爆回时 {@code koiAttackMode == 0}
     * 且 {@code dodged == false}，不会被误判。</p>
     */
    private static boolean isKoiCounterBakkai(ArenaScreen screen) {
        return screen.srvJudgeReady
                && screen.srvDodged
                && screen.S.koiAttackMode > 0
                && com.besson.dice_game.combat.KongfuTrigger.BAKKAI.id().equals(screen.S.attackAnimId);
    }

    /**
     * 本轮招式是否为「CA 月牙醉崩」动画（服务端判定包直接下发 CA，或爆回 → CA 衔接后切换）。
     */
    private static boolean isCaAnim(ArenaScreen screen) {
        return com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge
                .isCaAnim(screen.S.attackAnimId);
    }

    // ★ 2026-12：旧实现的 applyKoiCounterSwap / restoreKoiCounterSwap / swapSides 已删除 ——
    //   守方反击爆回不再瞬移到攻方位置，改为留在守方位置镜像（从右往左）播放，
    //   攻/守槽位与血条全程保持服务端口径，迟到包也不会再把血量写反。
}
