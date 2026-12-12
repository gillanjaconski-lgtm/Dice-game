package com.besson.dice_game.data;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 玩家星币（纯数据，无物品形态）。
 *
 * <p>初始 6，无上限。目前用玩家持久化 NBT 存储，后续可迁移到 Attachment。</p>
 *
 * <p>每次数值变化都会向客户端发送 {@code CoinStatePayload} 的权威余额和实际差额；
 * 仅非静默变化另发 {@code CoinDeltaPayload} 播放提示音。静默奖励仍会弹出余额变化提示。</p>
 * <p>需要延迟音效时使用 {@code addQuiet}/{@code takeQuiet}，再由 {@code CoinSoundQueue} 定时补发。</p>
 */
public final class Coins {

    private static final String KEY = "dice_game_coins";
    private static final String KEY_INIT = "dice_game_coins_initialized";
    public static final int INITIAL = 6;
    /** 负债下限（防止无限借） */
    public static final int MIN = -9999;

    private Coins() {
    }

    /**
     * 按技能卡等级把「获得的金币」放大（§135：四定位模板里的 110%）。
     *
     * <p>只用于击杀奖励 / 地块金币这类**产出**；转账与拾取不乘，避免刷钱。</p>
     */
    public static int scaled(ServerPlayer player, int amount) {
        if (amount <= 0) {
            return amount;
        }
        int pct = com.besson.dice_game.config.Skills.coinPercentOf(player);
        return pct == 100 ? amount : Math.max(0, (int) Math.round(amount * pct / 100.0D));
    }

    public static int get(Player player) {
        CompoundTag tag = player.getPersistentData();
        if (!tag.getBoolean(KEY_INIT)) {
            tag.putBoolean(KEY_INIT, true);
            tag.putInt(KEY, INITIAL);
            return INITIAL;
        }
        int value = tag.getInt(KEY);
        if (value < MIN) {
            tag.putInt(KEY, MIN);
            return MIN;
        }
        return value;
    }

    /** 登录/重同步快照：只校准客户端余额，不产生变化弹窗或音效。 */
    public static void syncSnapshot(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player,
                new com.besson.dice_game.net.CoinStatePayload(get(player), 0L, true));
    }

    /** 写值并通知客户端同步余额、弹出变化提示及播放提示音 */
    public static void set(Player player, int value) {
        set(player, value, true);
    }

    /** 写值，可选择是否播放提示音；静默写入仍同步真实余额差并正常弹窗。 */
    public static void set(Player player, int value, boolean notify) {
        setLong(player, value, notify);
    }

    /**
     * 写值并按夹限后的实际差额同步。§126 允许负数，只夹 {@link #MIN} 下限。
     */
    private static void setLong(Player player, long value, boolean playSound) {
        CompoundTag tag = player.getPersistentData();
        int before = tag.getBoolean(KEY_INIT) ? tag.getInt(KEY) : INITIAL;
        before = Math.max(MIN, before);
        int after = (int) Math.max(MIN, Math.min((long) Integer.MAX_VALUE, value));
        tag.putBoolean(KEY_INIT, true);
        tag.putInt(KEY, after);
        long actualDelta = (long) after - (long) before;
        if (actualDelta == 0L || !(player instanceof ServerPlayer sp)) {
            return;
        }
        PacketDistributor.sendToPlayer(sp,
                new com.besson.dice_game.net.CoinStatePayload(after, actualDelta, false));
        if (playSound) {
            int soundDelta = (int) Math.max(Integer.MIN_VALUE,
                    Math.min((long) Integer.MAX_VALUE, actualDelta));
            if (soundDelta != 0) {
                PacketDistributor.sendToPlayersTrackingEntityAndSelf(sp,
                        new com.besson.dice_game.net.CoinDeltaPayload(sp.getId(), soundDelta));
            }
        }
    }

    public static void add(Player player, int amount) {
        setLong(player, (long) get(player) + (long) amount, true);
    }

    /** 加币但不播放音效；真实余额差仍同步并弹窗。 */
    public static void addQuiet(Player player, int amount) {
        setLong(player, (long) get(player) + (long) amount, false);
    }

    /** 扣除，返回实际扣除数量（不足时扣光；负数余额不扣款也不改写原债务） */
    public static int take(Player player, int amount) {
        int raw = get(player);
        int have = Math.max(0, raw);
        int taken = Math.min(have, Math.max(0, amount));
        if (taken <= 0) {
            return 0;
        }
        setLong(player, (long) raw - (long) taken, true);
        return taken;
    }

    /** 扣除但不播放音效（负数余额不扣款也不改写原债务）；真实余额差仍弹窗。 */
    public static int takeQuiet(Player player, int amount) {
        int raw = get(player);
        int have = Math.max(0, raw);
        int taken = Math.min(have, Math.max(0, amount));
        if (taken <= 0) {
            return 0;
        }
        setLong(player, (long) raw - (long) taken, false);
        return taken;
    }


    // ------------------------------------------------------------------
    // §126 贷款（隐藏机制）：金币不足以支付时允许变负
    // ------------------------------------------------------------------

    /**
     * role_14 女王被动：金币为负时仍可购买，下限 -100。
     *
     * <p>文案 {@code 角色升级文案.txt:144}：「自身金币为负时仍然可以购买，下限-100。」
     * 其他玩家保持原口径（金币为负即禁止购买）；只有装备着女王技能卡的玩家，
     * 购买下限放宽到 {@link #QUEEN_FLOOR}（-100）——金币可以被扣到 -100，但不能再更低。</p>
     */
    public static final int QUEEN_FLOOR = -100;

    /** role_14 女王在 {@code RoleCards} 里的编号（1 起算）。 */
    public static final int ROLE_QUEEN = 14;

    /** 是否装备着 role_14 女王技能卡。 */
    public static boolean isQueen(Player player) {
        return player instanceof ServerPlayer sp
                && RoleState.roleIndex(sp) == ROLE_QUEEN;
    }

    /**
     * 统一支付能力判定（纯数值，供双端同源调用）：
     * <ul>
     *   <li>{@code cost <= 0}：免费，恒可支付；</li>
     *   <li>{@code coins > 0}：允许本次超额支付（买完可变负）；</li>
     *   <li>{@code coins <= 0}：仅女王（{@code isQueen == true}）在扣完不低于 {@link #QUEEN_FLOOR}（-100）时可继续支付。</li>
     * </ul>
     */
    public static boolean canPay(int coins, int cost, boolean isQueen) {
        if (cost <= 0) {
            return true;
        }
        if (coins > 0) {
            return true;
        }
        return isQueen && (long) coins - (long) cost >= QUEEN_FLOOR;
    }

    /**
     * 界面按钮是否应高亮（纯数值，供客户端 UI 同源调用）：
     * <ul>
     *   <li>{@code cost <= 0} 或 {@code coins >= cost}：余额足够，亮起；</li>
     *   <li>女王在 {@code coins - cost >= QUEEN_FLOOR} 范围内亮起；</li>
     *   <li>普通玩家 {@code 0 < coins < cost} 虽允许点击超额支付，但按钮保持暗色提示。</li>
     * </ul>
     */
    public static boolean isButtonLit(int coins, int cost, boolean isQueen) {
        if (cost <= 0) {
            return true;
        }
        if (coins >= cost) {
            return true;
        }
        return isQueen && (long) coins - (long) cost >= QUEEN_FLOOR;
    }

    /** 玩家是否可支付 {@code cost} 金币（统一超额支付与女王 -100 下限口径）。 */
    public static boolean canPay(Player player, int cost) {
        if (cost <= 0) {
            return true;
        }
        if (player == null) {
            return false;
        }
        return canPay(get(player), cost, isQueen(player));
    }

    /**
     * 玩家现在还能不能主动买东西（不指定具体金额的粗判）。
     *
     * <p>规则：普通玩家金币严格 {@code > 0} 时允许超额购买；女王放宽至余额严格高于 {@link #QUEEN_FLOOR}（-100）。</p>
     */
    public static boolean canBuy(Player player) {
        if (player == null) {
            return false;
        }
        return isQueen(player) ? get(player) > QUEEN_FLOOR : get(player) > 0;
    }

    /**
     * 付款：余额足够则正常扣款；不足时按统一超额支付规则扣成负数。
     *
     * @return 是否成功（不满足 {@link #canPay(Player, int)} 时直接失败且不改动余额）
     */
    public static boolean pay(ServerPlayer player, int amount) {
        return payInternal(player, amount, true);
    }

    /** 静默版 {@link #pay(ServerPlayer, int)}（不播收/花钱音，由调用方自己调度）。 */
    public static boolean payQuiet(ServerPlayer player, int amount) {
        return payInternal(player, amount, false);
    }

    private static boolean payInternal(ServerPlayer player, int amount, boolean playSound) {
        if (amount <= 0) {
            return true;
        }
        if (player == null || !canPay(player, amount)) {
            return false;
        }
        setLong(player, (long) get(player) - (long) amount, playSound);
        return true;
    }
}
