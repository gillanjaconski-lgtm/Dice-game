package com.besson.dice_game.client;

import com.besson.dice_game.battle.BattleState;
import com.besson.dice_game.battle.BattleState.Phase;

import org.lwjgl.glfw.GLFW;

/**
 * 星斗场战斗界面输入委托（ArenaScreen 拆分）。
 *
 * <p><b>纯搬移</b>：本类方法从 {@code ArenaScreen} 的 {@code keyPressed} /
 * {@code mouseClicked} / {@code mouseDragged} / {@code mouseReleased} /
 * {@code applyChoice} / {@code inDropZone} / {@code handIndexAt} / {@code playCard}
 * 整块移出；方法体与调用顺序与拆分前逐字一致，行为完全等价。</p>
 *
 * <p>所有状态字段仍由 {@code ArenaScreen} 持有 —— 本类只持有 {@code ArenaScreen} 引用，
 * 通过 {@link #screen} 访问，保证字段访问语义不变。</p>
 */
public final class ArenaInput {

    private final ArenaScreen screen;

    public ArenaInput(ArenaScreen screen) {
        this.screen = screen;
    }

    // ==================================================================
    // 键盘
    // ==================================================================

    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        BattleState S = screen.S;
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            screen.openPauseMenu();
            return true;
        }
        if ((keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_SPACE) && S.phase == Phase.PLAY) {
            screen.pressed = true;
            screen.pressTime = System.nanoTime();
            screen.pressHandled = false;
            return true;
        }
        return screen.superKeyPressed(keyCode, scanCode, modifiers);
    }

    // ==================================================================
    // 鼠标
    // ==================================================================

    public boolean mouseClicked(double mx, double my, int button) {
        BattleState S = screen.S;
        // ★ 爆回动画期间的「衔接 CA」无文案按钮（消耗 18 方块值，服务端权威校验）
        if (button == 0 && screen.canRequestKoiCa()
                && screen.hud.isOverKoiBakkaiButton(mx, my)) {
            screen.sendKoiAction(com.besson.dice_game.net.ArenaKoiActionPayload.CA);
            ArenaSound.play(ArenaSound.Sfx.CARD_SELECT);
            return true;
        }
        // ★ 2026-12：原「准备按钮左侧的锦鲤爆回小按钮」已删除 —— 改为长按准备按钮开启爆回
        //   （见 ArenaPhaseController 的 1.0s 长按检测），开启后无法取消。
        if (button == 0 && S.phase == Phase.PLAY) {
            if (screen.hud.isOverConfirmButton(mx, my)) {
                screen.btnHeld = true;            // 按住：立刻缩小
                screen.btnHoldStartNs = System.nanoTime();
                screen.btnHoldTriggered = false;
                screen.btnHoldGoldTriggered = false;
                return true;
            }
        }
        if (S.phase == Phase.CHOOSE && !S.playerIsAttacker && button == 0) {
            float[] b = screen.choiceButtons();
            if (com.besson.dice_game.client.arena.ArenaHud.isOverChoiceButton(mx, my, b[0], b[1], b[4])) {
                screen.choiceHeld = 0;            // 防御：按住缩小
                return true;
            }
            if (com.besson.dice_game.client.arena.ArenaHud.isOverChoiceButton(mx, my, b[2], b[3], b[4])) {
                screen.choiceHeld = 1;        // 闪避（★ 2026-12：原下半圆「进攻」已删除）
                if (screen.isKoiThreePlusDefender()) {
                    // ★ 2026-12：守方反攻（爆回）改为「长按闪避按钮 1.0s」触发
                    screen.koiAttackHoldStartNs = System.nanoTime();
                    screen.koiAttackHoldTriggered = false;
                }
                return true;
            }
        }
        if (S.phase == Phase.PLAY && button == 0) {
            int idx = handIndexAt(mx, my);
            if (idx >= 0) {
                // 爆回已改为单次伤害结算，允许同时拖出战斗牌
                if (!screen.hand.canAfford(idx)) {
                    return true;   // 点数不足，不能拖出
                }
                S.dragIdx = idx;
                S.dragX = mx;
                S.dragY = my;
                return true;
            }
        }
        return screen.superMouseClicked(mx, my, button);
    }

    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        BattleState S = screen.S;
        if (S.dragIdx >= 0) {
            S.dragX = mx;
            S.dragY = my;
            return true;
        }
        return screen.superMouseDragged(mx, my, button, dx, dy);
    }

    public boolean mouseReleased(double mx, double my, int button) {
        BattleState S = screen.S;
        if (button == 0 && screen.btnHeld) {
            boolean triggered = screen.btnHoldTriggered;
            screen.btnHeld = false;
            screen.btnHoldStartNs = 0L;
            screen.btnHoldTriggered = false;
            screen.btnHoldGoldTriggered = false;
            if (!triggered && screen.hud.isOverConfirmButton(mx, my) && S.phase == Phase.PLAY) {
                screen.go(Phase.READY);   // 短按松开即确认（长按已切换状态时不立即提交）
            }
            return true;
        }
        if (button == 0 && screen.choiceHeld >= 0) {
            float[] b = screen.choiceButtons();
            boolean onDef = com.besson.dice_game.client.arena.ArenaHud.isOverChoiceButton(mx, my, b[0], b[1], b[4]);
            boolean onDodge = com.besson.dice_game.client.arena.ArenaHud.isOverChoiceButton(mx, my, b[2], b[3], b[4]);
            int which = screen.choiceHeld;
            boolean koiHeldTrig = screen.koiAttackHoldTriggered;
            screen.choiceHeld = -1;
            screen.koiAttackHoldStartNs = 0L;
            screen.koiAttackHoldTriggered = false;
            if (which == 0 && onDef) {
                applyChoice(0, 0);
            } else if (which == 1 && onDodge && !koiHeldTrig) {
                // 短按闪避：普通闪避（长按 1.0s 已在 ArenaPhaseController 里触发反攻并上报）
                applyChoice(1, 0);
            }
            return true;
        }
        // ★ 2026-12：长按标记必须无条件复位 —— 长按触发时 choiceHeld 已被置 -1，
        //   旧实现只在 choiceHeld >= 0 分支里复位，残留的 koiAttackHoldTriggered = true
        //   会让下一轮的「长按闪避触发反攻」永远不生效。
        if (button == 0) {
            screen.koiAttackHoldStartNs = 0L;
            screen.koiAttackHoldTriggered = false;
        }
        if (S.dragIdx >= 0) {
            if (inDropZone(mx, my)) {
                playCard(S.dragIdx, mx, my);
            }
            S.dragIdx = -1;
            return true;
        }
        return screen.superMouseReleased(mx, my, button);
    }

    // ==================================================================
    // 抉择 / 出牌
    // ==================================================================

    /** 应用守方抉择（0=防御 1=闪避），回弹动画结束后调用 */
    public void applyChoice(int which) {
        applyChoice(which, 0);
    }

    public void applyChoice(int which, int koiMode) {
        BattleState S = screen.S;
        S.choiceDefense = which == 0;
        S.koiAttackMode = koiMode;
        S.pendingDodgeSwitch = false;
        S.dodgeSwitched = true;
        ArenaSound.play(ArenaSound.Sfx.CARD_SELECT);
        screen.sendChoice(koiMode);
        screen.go(Phase.CHOSEN);
    }

    /** 屏幕中央的打出区域 */
    private boolean inDropZone(double mx, double my) {
        int width = screen.width;
        int height = screen.height;
        return mx >= width * 0.30 && mx <= width * 0.70
                && my >= height * 0.30 && my <= height * 0.72;
    }

    /** 打出一张牌（界面层包装：调用规则并补音效/粒子） */
    private void playCard(int idx, double mx, double my) {
        BattleState S = screen.S;
        float[] geo = screen.cardCenter(idx, screen.hand.size());
        var def = screen.hand.card(idx).def;
        if (!screen.hand.play(idx, mx, my, geo[3])) {
            return;
        }
        // 消耗与蓄力赠牌都交给服务端：客户端只发「打了哪张牌」
        com.besson.dice_game.net.ClientNet.send(
                new com.besson.dice_game.net.ArenaPlayCardPayload(ArenaScreen.activeSid, def.id()));
        if (def.isBuiltin("charge")) {
            screen.hand.grantFullPower(net.minecraft.client.Minecraft.getInstance().player);   // 仅补本地显示
        }
        screen.fx.spawnSparks((float) mx, (float) my);
        ArenaSound.play(ArenaSound.Sfx.CARD_PLAY);
    }

    private int handIndexAt(double mx, double my) {
        return screen.handView.handIndexAt(mx, my);
    }
}
