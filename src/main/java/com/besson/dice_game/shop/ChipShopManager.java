package com.besson.dice_game.shop;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ChipDef;
import com.besson.dice_game.chip.ChipDefs;
import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.chip.ChipSystem;
import com.besson.dice_game.config.Economy;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.net.ChipShopPayload;
import com.besson.dice_game.net.ChipShopBuyPayload;
import com.besson.dice_game.net.ChipShopClosePayload;
import com.besson.dice_game.net.ChipShopPurchasePayload;
import com.besson.dice_game.net.ChipShopRerollPayload;
import com.besson.dice_game.net.ChipShopShieldPayload;
import com.besson.dice_game.net.ShopClosedPayload;
import com.besson.dice_game.net.NoticePayload;
import com.besson.dice_game.tile.TileApplyQueue;
import com.besson.dice_game.tile.TileEffects;
import com.besson.dice_game.util.Sessions;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 筹码商店（§134 改版：先进店 → 付款 → 刷新 / 选择）。
 *
 * <p>规则（用户《2026.11.3筹码.txt》+ m12003 / m12799 裁定）：</p>
 * <ul>
 *   <li>进店时<b>货架是空的</b>，右侧屏蔽面板常驻；屏蔽体系可以随意加减，加价累计。</li>
 *   <li>点「购买」才扣钱（基础价 + 屏蔽加价）并生成 {@link Economy#chipItemCount} 件筹码；
 *       之后「购买」消失，第 4 格变成刷新按钮，「选择!」出现。</li>
 *   <li>点「选择!」拿走选中的那件并<b>关闭商店</b>。</li>
 *   <li>意外换屏优先恢复原货架。到期或离开导致会话作废时，按最新货架第一枚交付一次。</li>
 *   <li>价格：筹码点数 &gt; {@link Economy#chipHighThreshold} 时 {@link Economy#chipHighPrice}，
 *       否则 {@link Economy#chipBasePrice}。</li>
 *   <li>屏蔽体系：累计总价 5/10/20/35/50，技能卡 5 级起前 N 个免费。</li>
 *   <li>重抽：付费价 5/10/20…（翻倍），付费上限 5 次；技能卡 4/6 级各给 1 次免费次数
 *       （每次进店重置为满，用不完不带走）。</li>
 *   <li>槽位抽签：全部筹码按 {@link Economy#slotWeights} 抽签，技能卡的「n 槽概率 +x%」
 *       在基础权重上直接增加 x 个百分点，末尾归一化（A5b 起，无等级保底）。</li>
 * </ul>
 */
public final class ChipShopManager {

    private static final Random RNG = new Random();

    /** 一次会话的有效期（与客户端倒计时统一为 75 秒） */
    public static final long SESSION_TICKS = 1500L;   // 75 秒
    /** 已付款但尚未领取的保底交付。与钱包一起存档，不保存交易权限或过期货架。 */
    private static final String KEY_PENDING_CHIP = "dice_game_chip_shop_pending";

    /** #16 筹码折扣事件：永久额外免费刷新次数（存在玩家 persistentData） */
    private static final String KEY_EXTRA_FREE_REROLLS = "dice_game_chip_extra_rerolls";
    /** #16 筹码折扣事件：待消耗的「下次购买总价 -5」次数（按次排队累加） */
    private static final String KEY_CHIP_DISCOUNT_QUEUE = "dice_game_chip_discount_queue";
    /** 每次筹码折扣减免金额 */
    private static final int DISCOUNT_AMOUNT = 5;

    private static final class Session {
        long id = UUID.randomUUID().getLeastSignificantBits();
        // 换屏只改变可见性，已付款货架在原期限内仍占用地块链。
        boolean visible = true;
        int revision;
        List<String> offers = List.of();
        final Set<ChipSystem> shields = EnumSet.noneOf(ChipSystem.class);
        int rerolls;
        int freeLeft;
        long until;
        /** 是否已付款（决定界面阶段） */
        boolean bought;
        /**
         * 本次进店「所有购买消耗降为 0」——role_06 售货员「优惠券」的效果。
         *
         * <p>进店时若玩家持有「优惠券」印记，消耗 1 层并置本标志为 {@code true}；
         * {@link #price(ServerPlayer)} 在它为真时返回 0。会话结束（关店 / 过期）即随之作废，
         * 天然做到「只免这一次进店」。</p>
         */
        boolean freeThisVisit;
    }

    private static final Sessions<UUID, Session> OPEN =
            new Sessions<>(s -> s.until, null);

    private ChipShopManager() {
    }

    public static boolean isOpen(ServerPlayer player) {
        Session s = OPEN.live(player.getUUID(), player.level().getGameTime());
        return s != null && s.visible;
    }

    /** 地块链等交易结束，不能把客户端 removed() 当成已选择。 */
    public static boolean hasSession(ServerPlayer player) {
        return OPEN.isLive(player.getUUID(), player.level().getGameTime());
    }

    /** 沿用商店的玩家 tick。死亡、旁观、决斗时暂缓恢复，清表后也能在重进时兑现。 */
    public static void tick(ServerPlayer player, long now) {
        if (!player.getPersistentData().contains(KEY_PENDING_CHIP)) return;
        Session s = OPEN.live(player.getUUID(), now);
        if (s != null && s.visible) return;
        if (!TradeAccess.allowed(player)) return;
        if (s == null) {
            settlePending(player);
        } else if (!TileApplyQueue.otherInteractionOpen(player)) {
            open(player); // 新会话号，原货架、刷新次数、截止时间均不变
        }
    }

    /** 每次操作只针对当时看到的报价。过期或失效请求不续期、不结算。 */
    private static Session current(ServerPlayer player, long id, int revision, boolean bought) {
        long now = player.level().getGameTime();
        Session s = OPEN.live(player.getUUID(), now);
        if (s == null || !s.visible || id != s.id) {
            PacketDistributor.sendToPlayer(player, new ShopClosedPayload(id));
            return null;
        }
        if (!TradeAccess.allowed(player)) {
            if (!s.bought) invalidateUnpaid(player);
            else sync(player, s, false);
            return null;
        }
        if (!matchesShelf(s.revision, s.bought, revision, bought)) {
            sync(player, s, false);
            return null;
        }
        return s;
    }

    /** 已付款只保留原来的领取期限，恢复正常状态后仍须核对最新货架。 */
    public static void invalidateUnpaid(ServerPlayer player) {
        Session s = OPEN.live(player.getUUID(), player.level().getGameTime());
        if (s == null) return;
        if (!s.bought) {
            OPEN.remove(player.getUUID());
        } else {
            s.visible = false;
            s.revision++;
        }
        PacketDistributor.sendToPlayer(player, new ShopClosedPayload(s.id));
    }

    /** 基础价格（不含屏蔽加价）；「优惠券」本次进店免单时为 0 */
    public static int price(ServerPlayer player) {
        // role_06 售货员「优惠券」：进店时消耗 1 层，本次商店所有购买消耗降为 0。
        Session live = OPEN.live(player.getUUID(), player.level().getGameTime());
        if (live != null && live.freeThisVisit) {
            return 0;
        }
        Economy.ensureLoaded();
        int points = ChipLoadout.pointsTotal(player);
        return points > Economy.chipHighThreshold ? Economy.chipHighPrice : Economy.chipBasePrice;
    }

    /** 已屏蔽体系的加价合计（前若干个可能免费） */
    public static int shieldTotal(ServerPlayer player, Session s) {
        Economy.ensureLoaded();
        int free = Skills.freeShields(RoleState.roleIndex(player), RoleState.level(player));
        int total = 0;
        for (int i = free; i < s.shields.size(); i++) {
            total += Economy.shieldCost(i);
        }
        return total;
    }

    public static int extraFreeRerolls(ServerPlayer player) {
        return player == null ? 0 : Math.max(0, player.getPersistentData().getInt(KEY_EXTRA_FREE_REROLLS));
    }

    public static int discountQueue(ServerPlayer player) {
        return player == null ? 0 : Math.max(0, player.getPersistentData().getInt(KEY_CHIP_DISCOUNT_QUEUE));
    }

    /** #16 筹码折扣事件：永久 +1 免费刷新次数，且下次购买总价 -5（按次排队） */
    public static void grantDiscountEvent(ServerPlayer player) {
        if (player == null) {
            return;
        }
        var data = player.getPersistentData();
        data.putInt(KEY_EXTRA_FREE_REROLLS, extraFreeRerolls(player) + 1);
        data.putInt(KEY_CHIP_DISCOUNT_QUEUE, discountQueue(player) + 1);
        Session s = OPEN.live(player.getUUID(), player.level().getGameTime());
        if (s != null) {
            s.freeLeft++;
            if (s.visible) sync(player, s);
        }
    }

    /** 本次购买应付总价（已计入优惠券与排队 -5 折扣，最低 0） */
    private static int payableTotal(ServerPlayer player, Session s) {
        if (s.freeThisVisit) {
            return 0;
        }
        int raw = price(player) + shieldTotal(player, s);
        if (discountQueue(player) > 0) {
            return Math.max(0, raw - DISCOUNT_AMOUNT);
        }
        return raw;
    }

    /** 打开筹码商店（货架空着，等玩家付款） */
    public static void open(ServerPlayer player) {
        if (!TradeAccess.allowed(player)) return;
        Economy.ensureLoaded();
        long now = player.level().getGameTime();
        OPEN.sweep(now);
        Session active = OPEN.get(player.getUUID());
        if (active != null && active.bought) {
            if (!active.visible) {
                active.id = UUID.randomUUID().getLeastSignificantBits();
                active.visible = true;
            }
            sync(player, active, true);
            return;
        }
        // 过期清扫和新地块可能落在同一 tick，先兑现上一笔，不能被下一笔覆盖。
        settlePending(player);
        Session s = new Session();
        s.freeLeft = Skills.freeRerolls(RoleState.roleIndex(player), RoleState.level(player))
                + extraFreeRerolls(player);
        s.until = now + SESSION_TICKS;
        // role_06 售货员「优惠券」：进入筹码商店时层数 -1，并使本次所有购买消耗降为 0。
        if (com.besson.dice_game.data.RoleSeals.get(player,
                com.besson.dice_game.data.RoleSeals.KEY_COUPON) > 0) {
            com.besson.dice_game.data.RoleSeals.clear(player,
                    com.besson.dice_game.data.RoleSeals.KEY_COUPON);
            s.freeThisVisit = true;
            com.besson.dice_game.chip.layer.ChipLayerSync.push(player);
            DiceGameMod.LOGGER.info("[筹码商店] {} 「优惠券」生效：本次进店消耗全部降为 0（层数已 -1）",
                    player.getName().getString());
        }
        OPEN.put(player.getUUID(), s);
        sync(player, s, true);
        DiceGameMod.LOGGER.info("[筹码商店] {} 打开：基础价 {}，免费重抽 {}",
                player.getName().getString(), price(player), s.freeLeft);
    }

    /** 付款并生成货架 */
    public static void purchase(ServerPlayer player, ChipShopPurchasePayload request) {
        Economy.ensureLoaded();
        Session s = current(player, request.sessionId(), request.revision(), false);
        if (s == null) return;
        // 用户 2026-11-17：所有购买消耗降为 0，包括屏蔽体系加价。
        // 「优惠券」本次进店免单时，筹码基础价与屏蔽加价一并免除，cost 直接为 0；
        // 「筹码折扣」排队减免时总价 -5，最低减至 0。
        int cost = payableTotal(player, s);
        if (request.quotedPrice() != cost) {
            sync(player, s, false);
            return;
        }
        if (!buyShelf(player, s, cost, "text.dice_game.chipshopmanager.2")) return;
        if (!s.freeThisVisit) {
            int q = discountQueue(player);
            if (q > 0) {
                player.getPersistentData().putInt(KEY_CHIP_DISCOUNT_QUEUE, q - 1);
            }
        }
        sync(player, s);
        DiceGameMod.LOGGER.info("[筹码商店] {} 付款 {}（屏蔽 {} 个体系），货架 {}，余额 {}",
                player.getName().getString(), cost, s.shields.size(), s.offers, Coins.get(player));
    }

    /** 重抽（先扣免费次数，再付星币） */
    public static void reroll(ServerPlayer player, ChipShopRerollPayload request) {
        Economy.ensureLoaded();
        Session s = current(player, request.sessionId(), request.revision(), true);
        if (s == null) return;
        int cost = s.freeLeft > 0 ? 0 : Economy.rerollCost(s.rerolls);
        if (request.quotedPrice() != cost) {
            sync(player, s, false);
            return;
        }
        if (s.freeLeft <= 0 && s.rerolls >= Economy.maxRerolls) {
            reject(player, s, "text.dice_game.chipshopmanager.3");
            return;
        }
        if (!buyShelf(player, s, cost, "text.dice_game.chipshopmanager.4")) return;
        if (s.freeLeft > 0) {
            s.freeLeft--;
            sync(player, s);
            DiceGameMod.LOGGER.info("[筹码商店] {} 免费重抽，剩余 {} 次",
                    player.getName().getString(), s.freeLeft);
            return;
        }
        s.rerolls++;
        sync(player, s);
        DiceGameMod.LOGGER.info("[筹码商店] {} 付费重抽 {}（第 {} 次），余额 {}",
                player.getName().getString(), cost, s.rerolls, Coins.get(player));
    }

    /** 屏蔽 / 取消屏蔽一个体系（只在付款前有效，费用在付款时一次性结算） */
    public static void shield(ServerPlayer player, ChipShopShieldPayload request) {
        Economy.ensureLoaded();
        Session s = current(player, request.sessionId(), request.revision(), false);
        if (s == null) return;
        int ordinal = request.ordinal();
        ChipSystem[] all = ChipSystem.values();
        if (ordinal < 0 || ordinal >= all.length || all[ordinal] == ChipSystem.NONE) {
            sync(player, s, false);
            return;
        }
        ChipSystem sys = all[ordinal];
        if (s.shields.contains(sys)) {
            s.shields.remove(sys);
        } else {
            if (s.shields.size() >= Economy.shieldCosts.length) {
                reject(player, s, "text.dice_game.chipshopmanager.5");
                return;
            }
            s.shields.add(sys);
        }
        sync(player, s);
        DiceGameMod.LOGGER.info("[筹码商店] {} 屏蔽列表 {}（加价 {}）",
                player.getName().getString(), s.shields, shieldTotal(player, s));
    }

    /** 选择并拿走货架上的第 index 件（拿完关店） */
    public static void choose(ServerPlayer player, ChipShopBuyPayload request) {
        Session s = current(player, request.sessionId(), request.revision(), true);
        if (s == null) return;
        if (!matchesOffer(s.offers, request.index(), request.chipId())) {
            sync(player, s, false);
            return;
        }
        String chipId = s.offers.get(request.index());
        if (!deliver(player, chipId)) {
            sync(player, s, false);
            return;
        }
        DiceGameMod.LOGGER.info("[筹码商店] {} 选择 {}，余额 {}",
                player.getName().getString(), chipId, Coins.get(player));
        // ★ 2026-11-22（用户要求 7）：去掉「已获得筹码：<key>」播报 ——
        //   ① 显示的是未翻译的英文 key；② 字幕被 GUI 盖住，退出界面才看得见。
        //   筹码已经进背包，界面也会立刻关闭，不需要额外提示。
        // 选完必须让客户端把界面关掉，否则玩家再点「选择!」就是白发一次包
        PacketDistributor.sendToPlayer(player, new ShopClosedPayload(s.id));
    }

    /** 选择和兜底共用同一交付点。先消费会话和待发记录，迟到的选择、关闭、巡检均不能再发。 */
    private static boolean deliver(ServerPlayer player, String chipId) {
        var holder = DiceGameMod.CHIPS.get(chipId);
        if (holder == null) return false;
        ItemStack chip = new ItemStack(holder.get());
        OPEN.remove(player.getUUID());
        player.getPersistentData().remove(KEY_PENDING_CHIP);
        TileEffects.give(player, chip);
        ChipLoadout.addBonus(player, 1);
        return true;
    }

    private static void settlePending(ServerPlayer player) {
        String chipId = player.getPersistentData().getString(KEY_PENDING_CHIP);
        if (!chipId.isEmpty() && deliver(player, chipId)) {
            DiceGameMod.LOGGER.info("[筹码商店] {} 已付款未选，补发 {}", player.getName().getString(), chipId);
        }
    }

    static boolean matchesShelf(int revision, boolean bought, int requestedRevision, boolean requestedBought) {
        return revision == requestedRevision && bought == requestedBought;
    }

    static boolean matchesOffer(List<String> offers, int index, String expected) {
        return index >= 0 && index < offers.size() && offers.get(index).equals(expected);
    }

    public static void close(ServerPlayer player, ChipShopClosePayload request) {
        Session s = OPEN.live(player.getUUID(), player.level().getGameTime());
        if (s == null || s.id != request.sessionId()) return;
        if (s.bought) s.visible = false;
        else close(player);
    }

    /** 离开时作废交易权限。已付款记录由下次允许交易的玩家 tick 兑现。 */
    public static void close(ServerPlayer player) {
        OPEN.remove(player.getUUID());
    }

    /** 直接发一枚随机筹码（不走商店、不扣币）；返回 id，失败 null */
    public static String grantRandomChip(ServerPlayer player) {
        String id = pickChip(0, EnumSet.noneOf(ChipSystem.class), new java.util.HashSet<>());
        if (id == null) {
            return null;
        }
        var holder = DiceGameMod.CHIPS.get(id);
        if (holder == null) {
            return null;
        }
        ItemStack st = new ItemStack(holder.get());
        // K2：统一走加固后的发物品方法（copy + 检查剩余量 + 清除拾取延迟）
        com.besson.dice_game.tile.TileEffects.give(player, st);
        return id;
    }

    // ---- 内部 ----

    /** 先确认有可发的货，再扣款并替换货架。失败不消耗折扣、刷新次数或上一批的待发记录。 */
    private static boolean buyShelf(ServerPlayer player, Session s, int cost, String failureKey) {
        List<String> offers = roll(player, s);
        if (offers.isEmpty() || !DiceGameMod.CHIPS.keySet().containsAll(offers)) {
            sync(player, s, false);
            return false;
        }
        if (cost > 0 && !Coins.pay(player, cost)) {
            reject(player, s, failureKey);
            return false;
        }
        s.bought = true;
        s.offers = offers;
        player.getPersistentData().putString(KEY_PENDING_CHIP, offers.getFirst());
        return true;
    }

    private static List<String> roll(ServerPlayer player, Session s) {
        List<String> offers = new ArrayList<>();
        int count = Math.max(1, Economy.chipItemCount);
        int level = RoleState.level(player);
        // 新批次：① 批内不重复（用户 m12475）；② 不与上一批重复，但再上一批可以回来（用户 m12586）
        Set<String> taken = new java.util.HashSet<>(s.offers);
        // §135：技能卡等级给的「2/3 槽筹码概率」与「偏爱体系」
        String kind = Skills.kindOf(RoleState.roleIndex(player));
        var totals = Skills.totals(kind, level);
        double bonus2 = Math.max(0, totals.chip2());
        double bonus3 = Math.max(0, totals.chip3());
        String easier = totals.easier() == null ? "" : totals.easier();
        // A5b：删除「等级保底」机制（原 1/2/3 级必出对应槽位）。
        // 现在三枚筹码全部走 rollCost 抽签，等级只通过 chip2/chip3 概率加成影响结果。
        while (offers.size() < count) {
            int cost = rollCost(bonus2, bonus3);
            String id = pickChip(cost, s.shields, taken, easier);
            if (id == null) {
                id = pickChip(0, s.shields, taken, easier);
            }
            if (id == null) {
                break;
            }
            offers.add(id);
            taken.add(id);
        }
        return offers;
    }

    /**
     * 槽位抽签：基础权重 90 / 9.6 / 0.4%。
     *
     * <p>A5b 语义修正：「n 槽筹码概率 +x%」= 在基础权重上<b>直接增加</b> x 个百分点
     * （{@code w[n-1] += x/100}），再由末尾归一化保证总和为 1。
     * 旧实现是从 1 槽权重里扣减（挪移），与文案「概率 +x%」不符。</p>
     *
     * <p><b>入参来源（2026-11-17 用户定稿）</b>：{@code bonus2} / {@code bonus3} 是
     * {@code Skills.totals(...)} 的累加结果（主输出 3 级 = 3+6+9 = 18 / 0.6+1+3 = 4.6），
     * 不是「最后一级的绝对值」。所以 3 级玩家的 2 槽权重是 {@code 0.096 + 0.18 = 0.276}，
     * 归一化后约 22.8%（1 槽被压到约 74.4%）。</p>
     *
     * <p>为什么累加到很大也不会溢出：这里做的是<b>归一化</b>而不是「概率上限判定」，
     * 权重总和大多少都只是按比例分配，永远落在 100% 以内。</p>
     */
    private static int rollCost(double bonus2, double bonus3) {
        double[] base = Economy.slotWeights;
        double[] w = new double[3];
        for (int i = 0; i < 3; i++) {
            w[i] = i < base.length ? Math.max(0, base[i]) : 0;
        }
        // 「n 槽筹码概率 +x%」= 在基础权重上直接增加 x 个百分点，末尾归一化
        w[1] += bonus2 / 100.0;
        w[2] += bonus3 / 100.0;
        double total = 0;
        for (double d : w) {
            total += Math.max(0, d);
        }
        if (total <= 0) {
            return 1;
        }
        double r = RNG.nextDouble() * total;
        for (int i = 0; i < w.length; i++) {
            r -= Math.max(0, w[i]);
            if (r <= 0) {
                return i + 1;
            }
        }
        return 1;
    }

    /** cost 为 0 时任意槽位；{@code taken} 里已有的 id 不会再抽到 */
    private static String pickChip(int cost, Set<ChipSystem> blocked, Set<String> taken) {
        return pickChip(cost, blocked, taken, "");
    }

    /**
     * @param easierSystem 偏爱体系的<b>配置 key</b>（{@code "mark"} / {@code "heal"} /
     *                     {@code "bounty"} / {@code "block"}，来自 {@code Skills.Level#easier}）；
     *                     非空时按 {@code Skills.easySystemPercent} 的概率优先只在它里面抽。
     *                     <b>不能拿 {@code ChipSystem.label()} 的中文来比</b>——那永远 false。
     */
    private static String pickChip(int cost, Set<ChipSystem> blocked, Set<String> taken,
                                   String easierSystem) {
        if (easierSystem != null && !easierSystem.isBlank()
                && RNG.nextDouble() * 100.0 < Skills.easySystemPercent) {
            ChipSystem favored = ChipSystem.byConfigKey(easierSystem);
            if (favored != null && !blocked.contains(favored)) {
                String id = pickFrom(cost, blocked, taken, favored);
                if (id != null) {
                    return id;
                }
            }
        }
        List<String> pool = new ArrayList<>();
        for (ChipDef d : ChipDefs.ALL) {
            if (blocked.contains(d.system())) {
                continue;
            }
            if (taken.contains(d.id())) {
                continue;
            }
            if (cost > 0 && d.cost() != cost) {
                continue;
            }
            pool.add(d.id());
        }
        if (pool.isEmpty()) {
            return null;
        }
        return pool.get(RNG.nextInt(pool.size()));
    }

    private static String pickFrom(int cost, Set<ChipSystem> blocked, Set<String> taken,
                                   ChipSystem only) {
        List<String> pool = new ArrayList<>();
        for (ChipDef d : ChipDefs.ALL) {
            if (d.system() != only || blocked.contains(d.system()) || taken.contains(d.id())) {
                continue;
            }
            if (cost > 0 && d.cost() != cost) {
                continue;
            }
            pool.add(d.id());
        }
        if (pool.isEmpty()) {
            return null;
        }
        return pool.get(RNG.nextInt(pool.size()));
    }

    private static String chipLabel(String id) {
        ChipDef d = ChipDefs.byId(id);
        return d == null ? id : d.label();
    }

    private static void sync(ServerPlayer player, Session s) {
        s.revision++;
        s.until = player.level().getGameTime() + SESSION_TICKS;
        sync(player, s, false);
    }

    private static void reject(ServerPlayer player, Session s, String key) {
        PacketDistributor.sendToPlayer(player, NoticePayload.key(key, 0xFFFF5555));
        sync(player, s, false);
    }

    private static void sync(ServerPlayer player, Session s, boolean opening) {
        StringBuilder offers = new StringBuilder();
        for (String id : s.offers) {
            if (offers.length() > 0) {
                offers.append('|');
            }
            offers.append(id);
        }
        StringBuilder shields = new StringBuilder();
        for (ChipSystem sys : s.shields) {
            if (shields.length() > 0) {
                shields.append(',');
            }
            shields.append(sys.name());
        }
        int nextShield = s.shields.size();
        int shieldCost = nextShield < Skills.freeShields(RoleState.roleIndex(player), RoleState.level(player))
                ? 0 : Economy.shieldCost(nextShield);
        int rerollCost = s.freeLeft > 0 ? 0 : Economy.rerollCost(s.rerolls);
        PacketDistributor.sendToPlayer(player, new ChipShopPayload(
                offers.toString(), Coins.get(player), payableTotal(player, s),
                s.rerolls, s.freeLeft, shields.toString(), shieldCost, rerollCost,
                ChipLoadout.pointsTotal(player), ChipLoadout.pointsUsed(player),
                s.shields.size() >= Economy.shieldCosts.length, s.bought, s.id, s.revision, opening, s.until));
    }
}
