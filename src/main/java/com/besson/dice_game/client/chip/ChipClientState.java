package com.besson.dice_game.client.chip;

import java.util.ArrayList;
import java.util.List;

import com.besson.dice_game.net.ChipStatePayload;

/**
 * 客户端持有的筹码界面状态（由 {@link ChipStatePayload} 刷新）。
 */
public final class ChipClientState {

    public static List<String> equipped = List.of();
    public static int coins;
    public static int pointsTotal;
    public static int pointsUsed;
    public static int roleId;
    public static int roleLevel = 1;
    public static int roleExp;
    public static int rolePotential;
    public static int needExp;
    public static int needCoins;
    /** 是否已装备技能卡（§135）。 */
    public static boolean equippedCard;
    /** 是否已收到服务端权威三围快照（由 ChipStatePayload / ChipLayerPayload 共同更新）。 */
    public static boolean hasServerStats;
    public static int playerAtk;
    public static int playerDef;
    public static int playerHp;

    private ChipClientState() {
    }

    public static void apply(ChipStatePayload p) {
        equipped = new ArrayList<>(p.equipped());
        coins = p.coins();
        pointsTotal = p.pointsTotal();
        pointsUsed = p.pointsUsed();
        roleId = p.roleId();
        roleLevel = Math.max(1, p.roleLevel());
        roleExp = p.roleExp();
        rolePotential = p.rolePotential();
        needExp = p.needExp();
        needCoins = p.needCoins();
        equippedCard = p.cardEquipped();
        applyServerStats(p.playerAtk(), p.playerDef(), p.playerHp());
    }

    /** 更新服务端下发的真实三围快照（ChipStatePayload 与 ChipLayerPayload 均会刷新）。 */
    public static void applyServerStats(int atk, int def, int hp) {
        hasServerStats = true;
        playerAtk = Math.max(1, atk);
        playerDef = Math.max(0, def);
        playerHp = Math.max(1, hp);
    }

    /** 退出世界 / 切服时重置全部客户端筹码与角色状态，防止残留上一服数据。 */
    public static void clear() {
        equipped = List.of();
        coins = 0;
        pointsTotal = 0;
        pointsUsed = 0;
        roleId = 0;
        roleLevel = 1;
        roleExp = 0;
        rolePotential = 0;
        needExp = 0;
        needCoins = 0;
        equippedCard = false;
        hasServerStats = false;
        playerAtk = 0;
        playerDef = 0;
        playerHp = 0;
    }

    /** 有没有装备技能卡（没装备时筹码装配页不能进角色属性页）。 */
    public static boolean equipped() {
        return equippedCard;
    }

    /** 剩余可用筹码点数（有符号：超容时为负数）。 */
    public static int pointsFree() {
        return pointsTotal - pointsUsed;
    }

    /** 当前是否已装备女王技能卡（#14）。 */
    public static boolean isQueen() {
        return equippedCard && roleId == com.besson.dice_game.data.Coins.ROLE_QUEEN;
    }

    /** 当前是否处于超容状态（已装配总点数 > 当前上限）。 */
    public static boolean isOverCapacity() {
        return pointsUsed > pointsTotal;
    }
}
