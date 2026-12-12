package com.besson.dice_game.chip;

import java.util.List;

import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;
import com.besson.dice_game.data.BountyFormula;
import com.besson.dice_game.data.Coins;

import net.minecraft.server.level.ServerPlayer;

/**
 * 筹码与「转账 / 商店」的接线点。
 *
 * <p>转账是少数「两个玩家同时参与」的动作，所以单独一个类：
 * {@code ShopManager#transfer} 成功之后调一次，把三张筹码的效果一起落地。</p>
 */
public final class ChipTransfer {

    /** 「守护协议」层数（玩家 NBT，不是 buff —— 企划 §18） */
    public static final String KEY_PROTOCOL = "dice_game_guard_protocol";

    /** 转账下限（装不装资金终端都不能低于它；余额低于它时一律禁止转账） */
    public static final int TRANSFER_MIN = 5;

    /** 未装「资金终端」时，转账金额的档位步进（只能是 5 / 10 / 15 …） */
    public static final int TRANSFER_STEP = 5;

    /** 未装「银行卡」筹码时，单次转账额度占余额的基础百分比上限（10%） */
    public static final int TRANSFER_CAP_PERCENT = 10;

    /** 通用筹码「银行卡」ID（装备后转账上限 +50%，并解锁转账界面存储按钮） */
    public static final String CHIP_BANK_CARD = "gen_bank_card";

    /** 装备「银行卡」筹码时，转账上限的加算百分比加成（10% + 50% = 60%） */
    public static final int BANK_CARD_BONUS_PERCENT = 50;

    private ChipTransfer() {
    }

    /** 服务端判定：该玩家当前是否已装备「银行卡」筹码。 */
    public static boolean hasBankCard(ServerPlayer player) {
        return player != null && ChipLoadout.equippedIds(player).contains(CHIP_BANK_CARD);
    }

    /**
     * 转账额度上限（单参重载，默认未装银行卡，向后兼容）：
     * 转发 {@link #transferLimit(int, boolean)}（{@code hasBankCard = false}）。
     *
     * @param balance 付款方当前星币（负数按 0 处理）
     */
    public static int transferLimit(int balance) {
        return transferLimit(balance, false);
    }

    /**
     * 转账额度上限（服务端与客户端<b>共用同一套公式</b>，界面显示与实际扣款不会分叉）：
     * 有效比例为 {@code 10% + (hasBankCard ? 50% : 0%)}（即 10% 或 60%），
     * 按 {@code ceil(余额 × 比例 ÷ 5) × 5} 计算并夹在 {@code [TRANSFER_MIN, 余额]}；
     * 余额 &lt; {@link #TRANSFER_MIN} 时返回 0。
     *
     * @param balance     付款方当前星币（负数按 0 处理）
     * @param hasBankCard 是否已装备「银行卡」筹码
     */
    public static int transferLimit(int balance, boolean hasBankCard) {
        int own = Math.max(0, balance);
        if (own < TRANSFER_MIN) {
            return 0;
        }
        int percent = TRANSFER_CAP_PERCENT + (hasBankCard ? BANK_CARD_BONUS_PERCENT : 0);
        int cap = (int) Math.ceil(own * (percent / 100.0) / TRANSFER_STEP) * TRANSFER_STEP;
        return Math.max(TRANSFER_MIN, Math.min(own, cap));
    }

    /** 转账额度上限（服务端权威版本，自动读取余额与银行卡筹码装配状态）。 */
    public static int transferLimit(ServerPlayer player) {
        if (player == null) {
            return 0;
        }
        return transferLimit(Coins.get(player), hasBankCard(player));
    }

    /**
     * 校验一次转账/存储请求金额是否合法（双参重载，默认未装银行卡，向后兼容）。
     *
     * @param balance 付款方当前星币（负数按 0 处理）
     * @param amount  客户端请求的金额
     */
    public static boolean isValidTransferAmount(int balance, int amount) {
        return isValidTransferAmount(balance, false, amount);
    }

    /**
     * 校验一次转账/存储请求金额是否合法（服务端与客户端共用）：
     * <ul>
     *   <li>一律严禁贷款透支：{@code amount > 0 && own >= amount}；</li>
     *   <li>余额 &lt; {@link #TRANSFER_MIN} 时<b>任何</b>金额都不合法（不足 5 星币禁止转账/存储）；</li>
     *   <li>金额不得低于 {@link #TRANSFER_MIN}，须为 {@link #TRANSFER_STEP} 的整数倍，且不超过额度上限。</li>
     * </ul>
     *
     * @param balance     付款方当前星币（负数按 0 处理）
     * @param hasBankCard 是否已装备「银行卡」筹码
     * @param amount      客户端请求的金额
     */
    public static boolean isValidTransferAmount(int balance, boolean hasBankCard, int amount) {
        int own = Math.max(0, balance);
        if (amount < TRANSFER_MIN || own < TRANSFER_MIN || own < amount) {
            return false;
        }
        if (amount % TRANSFER_STEP != 0) {
            return false;
        }
        return amount <= transferLimit(own, hasBankCard);
    }

    /** 校验一次转账/存储请求金额是否合法（服务端权威版本，自动读取余额与银行卡筹码装配状态）。 */
    public static boolean isValidTransferAmount(ServerPlayer player, int amount) {
        if (player == null) {
            return false;
        }
        return isValidTransferAmount(Coins.get(player), hasBankCard(player), amount);
    }

    /**
     * 转账成功之后的效果。
     *
     * <ul>
     *   <li>村庄英雄（原资金终端 {@code bounty_terminal}）：转账者 +1 赏金并获得 1 金币（受赏金加成）；
     *       <b>收款方也装着时，收款方同样 +1 赏金并获得 1 金币（受赏金加成）</b></li>
     *   <li>友情蛋糕（原握手协议 {@code heal_handshake}）：双方都装着 → 各 +2 疗愈 +1 层守护协议</li>
     *   <li>老板娘潜能（role_01）：转账金额每累计 50 → 技能卡上 +1 层「人身保险」</li>
     * </ul>
     */
    public static void onTransfer(ServerPlayer from, ServerPlayer to, int amount) {
        if (from == null || to == null || amount <= 0) {
            return;
        }
        // 老板娘潜能③（role_01）：转账金额每累计 50 得 1 层「人身保险」（存在她的技能卡上）。
        // 只认付款方，与筹码无关，所以放在最前面——即使没装任何筹码也要走这条。
        com.besson.dice_game.data.role.LandladyPotential.onTransfer(from, amount);
        List<String> ids = ChipLoadout.equippedIds(from);
        if (ids.contains("bounty_terminal")) {
            LayerStore.add(from, LayerKind.BOUNTY, 1);
            Coins.add(from, BountyFormula.apply(from, 1));
        }
        // 村庄英雄（原资金终端）：先加 1 赏金，再按最新赏金层数结算 1 金币（受赏金加成）；
        // 收款方也持有时独立结算（与付款方各自生效，不互斥）。
        if (ChipLoadout.equippedIds(to).contains("bounty_terminal")) {
            LayerStore.add(to, LayerKind.BOUNTY, 1);
            Coins.add(to, BountyFormula.apply(to, 1));
        }
        if (ids.contains("heal_handshake")
                && ChipLoadout.equippedIds(to).contains("heal_handshake")) {
            LayerStore.add(from, LayerKind.HEAL, 2);
            LayerStore.add(to, LayerKind.HEAL, 2);
            addProtocol(from);
            addProtocol(to);
        }
    }

    /** 守护协议 +1（上限 99） */
    public static void addProtocol(ServerPlayer player) {
        var data = player.getPersistentData();
        int now = data.getInt(KEY_PROTOCOL);
        data.putInt(KEY_PROTOCOL, Math.min(99, now + 1));
    }

    public static int protocol(ServerPlayer player) {
        return Math.max(0, player.getPersistentData().getInt(KEY_PROTOCOL));
    }

    /**
     * 握手协议：治疗**其他玩家**时也触发（新文案：转账或治疗其他玩家）。
     *
     * <p>条件是双方都装着握手协议；各自 +2 疗愈 +1 守护协议。</p>
     */
    public static void onHealOther(net.minecraft.server.level.ServerPlayer healer,
                                   net.minecraft.server.level.ServerPlayer target) {
        if (healer == null || target == null || healer == target) {
            return;
        }
        if (!com.besson.dice_game.chip.ChipLoadout.equippedIds(healer).contains("heal_handshake")) {
            return;
        }
        if (!com.besson.dice_game.chip.ChipLoadout.equippedIds(target).contains("heal_handshake")) {
            return;
        }
        com.besson.dice_game.chip.layer.LayerStore.add(healer,
                com.besson.dice_game.chip.layer.LayerKind.HEAL, 2);
        addProtocol(healer);
        com.besson.dice_game.chip.layer.LayerStore.add(target,
                com.besson.dice_game.chip.layer.LayerKind.HEAL, 2);
        addProtocol(target);
    }

    /**
     * 批量入口：一次治疗多名玩家时用它，逐人走 {@link #onHealOther}。
     *
     * <p>以后新增「治疗他人」的效果（事件回血、范围治疗等）只要在这里调一行，
     * 不必各自复制握手判定。</p>
     */
    public static void healOthers(net.minecraft.server.level.ServerPlayer healer,
                                  Iterable<? extends net.minecraft.server.level.ServerPlayer> targets) {
        if (healer == null || targets == null) {
            return;
        }
        for (net.minecraft.server.level.ServerPlayer t : targets) {
            onHealOther(healer, t);
        }
    }
}
