package com.besson.dice_game.battle;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import com.besson.dice_game.api.card.CardKind;
import com.besson.dice_game.card.CardDef;
import com.besson.dice_game.card.CardItem;
import com.besson.dice_game.DiceGameMod;

/**
 * 手牌逻辑（收集 / 点数 / 打出 / 锁定加成）。
 *
 * <p>只做数据与规则，不负责绘制与音效；界面层读取 {@link #cards} 与 {@link #fading}。</p>
 */
public final class BattleHand {

    /** 一张手牌 */
    public static final class HandCard {
        public final ItemStack stack;
        public final CardDef def;
        public final long born;

        public HandCard(ItemStack stack) {
            this(stack, System.nanoTime());
        }

        public HandCard(ItemStack stack, long born) {
            this.stack = stack;
            this.def = ((CardItem) stack.getItem()).def();
            this.born = born;
        }
    }

    /** 打出后渐隐的卡牌 */
    public static final class FadingCard {
        public final ItemStack stack;
        public final CardDef def;
        public final float x;
        public final float y;
        public final float w;
        public final float h;
        public final long start;

        public FadingCard(ItemStack stack, CardDef def, float x, float y, float w, float h, long start) {
            this.stack = stack == null ? ItemStack.EMPTY : stack;
            this.def = def;
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
            this.start = start;
        }

        public FadingCard(CardDef def, float x, float y, float w, float h, long start) {
            this(ItemStack.EMPTY, def, x, y, w, h, start);
        }
    }

    public static final int POINTS_MAX = 6;
    public static final int MAX_CARDS = 11;

    private final BattleState S;
    private Player owner;
    public final List<HandCard> cards = new ArrayList<>();
    public final List<FadingCard> fading = new ArrayList<>();

    public BattleHand(BattleState state) {
        this.S = state;
    }

    public int size() {
        return cards.size();
    }

    public HandCard card(int idx) {
        return cards.get(idx);
    }

    /** 从背包收集对应类型的战斗牌 */
    public void build(Player player, boolean attacker) {
        this.owner = player;
        cards.clear();
        fading.clear();
        S.usedPoints = 0;
        S.atkCardBonus = 0;
        S.playedMin = 0;
        S.playedMax = 0;
        S.played.clear();
        S.defCardBonus = 0;
        S.defPlayedMin = 0;
        S.defPlayedMax = 0;
        S.defPlayed.clear();
        S.fullPower = false;
        S.noCounter = false;
        S.cardsLocked = false;
        S.dodged = false;
        S.dodgeFailed = false;
        S.damageApplied = false;
        S.damageScheduled = false;
        S.pendingDodgeSwitch = false;
        S.dodgeSwitched = false;
        S.choiceDefense = true;
        S.dragIdx = -1;
        S.dealStart = 0L;
        S.pickStart = 0L;

        if (player == null) {
            return;
        }
        CardKind want = attacker ? CardKind.ATTACK : CardKind.DEFENSE;
        for (ItemStack st : player.getInventory().items) {
            if (st.getItem() instanceof CardItem ci && ci.def().type() == want) {
                cards.add(new HandCard(st.copy(), 0L));
                if (cards.size() >= MAX_CARDS) {
                    break;
                }
            }
        }
        DiceGameMod.LOGGER.info("[星斗场] 手牌 {} 张（{}）", cards.size(), attacker ? "攻" : "守");
    }

    public int pointsUsed() {
        return S.usedPoints;
    }

    /** 计算指定卡牌对当前手牌持有者的实际能量消耗。 */
    public int cardCost(CardDef def) {
        return com.besson.dice_game.data.RoleBonuses.battleCardCost(owner, def);
    }

    public boolean canAfford(int idx) {
        if (idx < 0 || idx >= cards.size()) {
            return false;
        }
        return S.usedPoints + cardCost(cards.get(idx).def) <= S.pointsMax;
    }

    /**
     * 打出一张牌。
     *
     * @param mx     落点 X（用于渐隐起点）
     * @param my     落点 Y
     * @param cardH  当前卡面高度（渐隐起点尺寸）
     * @return 是否成功打出
     */
    public boolean play(int idx, double mx, double my, float cardH) {
        if (S.cardsLocked || !canAfford(idx)) {
            return false;
        }
        HandCard c = cards.remove(idx);
        int cost = cardCost(c.def);
        int before = S.usedPoints;
        S.usedPoints += cost;
        if (S.playerIsAttacker) {
            S.playedMin += c.def.min();
            S.playedMax += c.def.max();
            S.played.add(c.def);
        } else {
            S.defPlayedMin += c.def.min();
            S.defPlayedMax += c.def.max();
            S.defPlayed.add(c.def);
        }

        long now = System.nanoTime();
        for (int i = 0; i < cost; i++) {
            S.pipFx.add(new float[]{before + i, now});
        }
        float w = cardH * (88f / 128f);
        fading.add(new FadingCard(c.stack, c.def, (float) mx, (float) my, w * 1.24f, cardH * 1.24f, now));

        // 全力攻击：最终总和 ×1.5（多张只生效一次）
        // P1-A：id 是完整串，改走 isBuiltin(path) —— 旧写法 "blast".equals(c.def.id())
        // 会恒为 false，导致内置三张牌的特效静默失效。
        if (c.def.isBuiltin("blast")) {
            S.fullPower = true;
        }
        // 暗影突袭：本场无法被反击
        if (c.def.isBuiltin("shadow_kill")) {
            S.noCounter = true;
        }
        // 蓄力：立刻获得一张全力攻击
        if (c.def.isBuiltin("charge")) {
            return true;
        }
        return true;
    }

    /** 蓄力：给一张「全力攻击」 */
    public ItemStack grantFullPower(Player player) {
        var holder = DiceGameMod.CARDS.get(DiceGameMod.CARDS_KEY_BLAST);
        if (holder == null) {
            return null;
        }
        ItemStack bonus = new ItemStack(holder.get());
        // 物品由服务端发放（ArenaBattle.playCard），这里只补本地手牌显示
        if (cards.size() < MAX_CARDS) {
            cards.add(new HandCard(new ItemStack(holder.get())));
        }
        return bonus;
    }

    /** 按下搞定：只锁定手牌。牌值由服务端 roll 后随 ArenaRollPayload 下发（B2b-2）。 */
    public void lockCards() {
        S.cardsLocked = true;
    }

}
