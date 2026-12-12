package com.besson.dice_game.shop;

import com.besson.dice_game.util.Notify;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.api.card.CardKind;
import com.besson.dice_game.card.CardDef;
import com.besson.dice_game.card.CardDefs;
import com.besson.dice_game.config.Economy;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.net.ShopOpenPayload;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 商店会话（服务端权威）。
 *
 * <p>一次性：玩家退出界面就销毁，不能重新打开同一份商店。</p>
 */
public final class ShopManager {

    /** 一个服务端货架报价。count 是这一槽购买后一次交付的物品数量。 */
    public static final class Card {
        public final String id;
        public final int count;
        public int price;
        public boolean sold;
        /**
         * 是否由黑市掌权人（role_16）主动注入的卡。
         *
         * <p>只有这类卡被人购买时才给黑市 +1 赏金（被动来源 B）；商店自然刷出的卡购买不加赏金。</p>
         */
        public boolean blackMarket;
        /** 放入这张黑市卡的黑市玩家 UUID。 */
        public java.util.UUID ownerUuid;

        Card(String id, int price) {
            this(id, 1, price);
        }

        Card(String id, int count, int price) {
            this.id = id;
            this.count = count;
            this.price = price;
        }

        Card(String id, int price, boolean blackMarket) {
            this(id, price);
            this.blackMarket = blackMarket;
        }

        Card(String id, int price, boolean blackMarket, java.util.UUID ownerUuid) {
            this(id, price, blackMarket);
            this.ownerUuid = ownerUuid;
        }
    }

    private static final class Session {
        final java.util.UUID id = java.util.UUID.randomUUID();
        final List<Card> cards = new ArrayList<>();
        /** 会话截止时间：和筹码商店一样，界面开着人走开了也不会一直挂着 */
        long until;
        /** 贵宾卡折扣在报价时冻结，购买时以同一个最终报价扣款。 */
        boolean vip;
        /** §128：每次进店只能转账一次 */
        boolean transferred;
        /** 银行卡存储：与转账一致，每次进店最多存储一次 */
        boolean stored;
        /** A16：每次进店只允许请求一次全服金币表（重复请求直接丢弃，防无限拉取） */
        boolean transferInfoSent;
        /** 本次商店是否吃到了「大酬宾」加赠。 */
        boolean sale;
    }


    /** 一次商店会话的有效期（与客户端 {@code ShopCountdown.TIME_LIMIT} 统一为 75 秒） */
    private static final long SESSION_TICKS = 1500L;   // 75 秒

    /** 默认售价 */
    public static final int BASE_PRICE = 5;
    /**
     * 被动降价的<b>减免金额</b>（金币）：每张牌 60% 概率在基础价上减这么多。
     *
     * <p>2026-11-23 改版：原「30% 概率初始价格变为 3」改为「60% 概率减少 2 金币」，
     * 于是降价不再把价格钉死成某个绝对值，而是在基础价上做减法。</p>
     */
    public static final int DISCOUNT_AMOUNT = 2;
    /**
     * 潜能突破后的降价<b>减免金额</b>（金币）：40% 概率在基础价上减这么多。
     *
     * <p>2026-11-23 改版：原「30% 概率初始价格变为 1」改为「40% 概率减少 4 金币」。</p>
     */
    public static final int POTENTIAL_DISCOUNT_AMOUNT = 4;
    /** 被动降价的触发概率（百分比）：每张牌 60% 概率。 */
    public static final int DISCOUNT_CHANCE = 60;
    /** 潜能突破后的降价触发概率（百分比）：每张牌 40% 概率。 */
    public static final int POTENTIAL_DISCOUNT_CHANCE = 40;
    /** 老板娘每次进店获得的星币（文案：1 金币，受赏金加成）。 */
    public static final int LANDLADY_ENTRY_COINS = 1;

    /** 会话表：过期判定交给 {@link com.besson.dice_game.util.Sessions}（截止时刻在 Session.until） */
    private static final com.besson.dice_game.util.Sessions<UUID, Session> OPEN =
            new com.besson.dice_game.util.Sessions<>(s -> s.until, null);
    private static final Random RNG = new Random();

    /** 问号事件「大酬宾」剩余加赠次数（存玩家持久化 NBT） */
    private static final String KEY_SALE_BONUS = "dice_game_shop_sale_bonus";

    /**
     * 卡牌商店格专属「稀有卡池」：碳酸饮料 / 雪糕 / 能量套餐（2026-11-23 用户要求，作为可购买卡牌）。
     *
     * <p><b>为什么不进 {@link CardDefs#RANDOM_POOL}</b>：随机池被抽奖（{@code lottery.Packs}）、
     * 地块奖励（{@code tile.TileEffects} / {@code event.TileEvents}）等共用，往里加会连带改掉那些系统；
     * 这里只在商店的掷卡入口（{@link #roll}）里叠加，公共池一行不动。</p>
     *
     * <p><b>概率口径</b>：每张 {@link #RARE_CARD_CHANCE}%（1%），三张合计 {@link #RARE_TOTAL_CHANCE}%（3%）；
     * 剩余 97% 仍由 {@link #pick(CardKind)} 从原有随机池按类型平分。</p>
     */
    private static final String[] SHOP_RARE_CARDS = {
            CardDefs.NS + "soda",
            CardDefs.NS + "icecream",
            CardDefs.NS + "energy_combo"
    };
    /** 稀有卡池里<b>每张</b>卡的刷出概率（百分比）：1%。 */
    public static final int RARE_CARD_CHANCE = 1;
    /** 稀有卡池合计概率（百分比）：3%（= 3 张 × 1%），其余 97% 走原有随机池。 */
    public static final int RARE_TOTAL_CHANCE = SHOP_RARE_CARDS.length * RARE_CARD_CHANCE;

    private ShopManager() {
    }

    /** §85：这个玩家现在是不是还开着卡牌商店（地块逐格结算要等玩家关掉界面） */
    public static boolean isOpen(ServerPlayer player) {
        return OPEN.live(player.getUUID(), player.level().getGameTime()) != null;
    }

    /** 打开商店：刷新卡牌并下发 */
    public static void open(ServerPlayer player) {
        Economy.ensureLoaded();
        Session s = new Session();
        // ---- 基础张数（§128：默认 3 件 = 效果 2 + 战斗 1，件数由 Economy.cardItemCount 决定）----
        // 效果牌优先占位，战斗牌吃剩下的，与旧代码「先效果后战斗」的加牌顺序一致。
        int total = Math.max(1, Economy.cardItemCount);
        int baseEffect = Math.min(2, total);
        int baseBattle = Math.min(1, total - baseEffect);
        // ---- 加赠张数（不计入 cardItemCount 上限，否则加赠永远看不见）----
        int bonusEffect = 0;
        int bonusBattle = 0;
        // 问号事件「大酬宾」：之后 N 次商店各多 1 效果牌 + 1 战斗牌（扣次数只在这里做一次）
        if (hasSaleBuff(player)) {
            bonusEffect++;
            bonusBattle++;
            s.sale = true;
            // 扣一次：读完立刻减（别在这里再读 hasSaleBuff，否则扣的是旧值）
            player.getPersistentData().putInt(KEY_SALE_BONUS, saleBonus(player) - 1);
        }
        // 老板娘被动（role_01）：全服任一在线玩家装备着就算，加 1 战斗牌 + 参与降价
        boolean landlady = landladyOnline(player);
        if (landlady) {
            bonusBattle++;
        }
        boolean discounted = landlady;
        // ---- 老板娘潜能（role_01）：两层，作用域不同，别混 ----
        // ① 降价档位是「被动效果」的一部分，而被动的作用域是「所有玩家的商店」，潜能改写的又是被动本身，
        //    所以只要<b>全服</b>有潜能老板娘在线，降价档位就对所有人都是「40% 概率减少 4 金币」。
        // ② 「自身进入商店时 1 张卡牌必定免费」只对<b>老板娘自己</b>生效（见下方 makeOneCardFree）。
        //    ★ 2026-11-23：原「自身商店卡牌初始价格变为 3」已<b>移除</b>，基础价不再因潜能变化。
        boolean selfLandlady = isLandlady(player);
        boolean potentialDiscount = landladyPotentialOnline(player);
        int basePrice = BASE_PRICE;
        int discountAmount = potentialDiscount ? POTENTIAL_DISCOUNT_AMOUNT : DISCOUNT_AMOUNT;
        int discountChance = potentialDiscount ? POTENTIAL_DISCOUNT_CHANCE : DISCOUNT_CHANCE;
        int effect = Math.min(baseEffect + bonusEffect, 4);
        int battle = Math.min(baseBattle + bonusBattle, 3);
        // ⚠ 历史缺陷（2026-11-17 修复）：原代码把「截断到 cardItemCount」放在所有加赠之后，
        // 而 cardItemCount 默认 3 恰好等于基础张数（效果 2 + 战斗 1），
        // 于是老板娘（role_01）的 +1 战斗牌与大酬宾的 +1 效果/+1 战斗
        // **全部被那一行截掉**，「额外出售」实际上从未生效过。
        // 现在改为：cardItemCount 只约束基础张数（上面 baseEffect/baseBattle 已算好），
        // 加赠张数不参与截断，只受 4 / 3 的硬上限约束。
        for (int i = 0; i < effect; i++) {
            s.cards.add(roll(player, s, CardKind.EFFECT, discounted, basePrice, discountAmount, discountChance));
        }
        for (int i = 0; i < battle; i++) {
            s.cards.add(roll(player, s, CardKind.ATTACK, discounted, basePrice, discountAmount, discountChance));
        }
        // 筹码「贵宾卡」gen_vip：额外出售一张**随机卡牌**（50% 效果 / 50% 战斗）。
        // 依据：素材\遗物对应效果.txt:53「蓝-会员推荐信-贵宾卡：商店卡牌售价-1金币，
        // 商店额外出售一张随机卡牌」—— 原文是「随机卡牌」，不是固定战斗牌，
        // 所以这里按类型各半随机，而不是照抄老板娘加战斗牌。
        // 与技能卡的 cardShop（卡牌商店格概率）无关，那是出图概率、这是商店内张数，两者不冲突。
        s.vip = com.besson.dice_game.chip.ChipLoadout.equippedIds(player).contains("gen_vip");
        if (s.vip) {
            s.cards.add(roll(player, s,
                    RNG.nextBoolean() ? CardKind.EFFECT : CardKind.ATTACK,
                    discounted, basePrice, discountAmount, discountChance));
        }
        long now = player.level().getGameTime();
        OPEN.sweep(now);   // 顺手清掉过期会话（统一由 SessionSweeper 兜底）
        // role_16 黑市掌权人主动：把别的玩家「注入」到本玩家商店的卡弹入本次会话，售价固定为 2。
        // 队列存在本玩家持久化 NBT（KEY_PENDING_SHOP_CARDS），开一次商店消费一次（读后清空）。
        injectPendingCards(player, s);

        // ---- 老板娘潜能（role_01）：自身进入商店时 1 张卡牌必定免费 ----
        // ★ 2026-11-23：替换掉已移除的「自身商店卡牌初始价格变为 3」。
        // 放在 injectPendingCards 之后：黑市注入卡也参与抽取（免费的是「本次商店里的 1 张牌」）。
        // 排除已售出 / 已被注入的黑市卡（黑市卡售价固定 2，不参与免费）。
        if (selfLandlady && hasLandladyPotential(player)) {
            makeOneCardFree(s);
        }
        s.until = now + SESSION_TICKS;
        OPEN.put(player.getUUID(), s);
        // 老板娘被动（role_01）：「老板娘每次进入商店获得 1 金币（受赏金加成）」。
        // ⚠ 判定的是「当前这个玩家自己装备着老板娘」，不是 landladyOnline（那是全服判定，给所有人加牌）。
        // 赏金加成走 BountyFormula（唯一公式入口），产出侧才乘，与转账/拾取无关。
        // ⚠ 必须在 send 之前加：send 会把 Coins.get(player) 一起下发，加晚了界面余额会少 1。
        if (selfLandlady) {
            int gain = com.besson.dice_game.data.BountyFormula.apply(player, LANDLADY_ENTRY_COINS);
            Coins.add(player, gain);
            DiceGameMod.LOGGER.info("[商店] 老板娘 {} 进店获得 {} 星币", player.getName().getString(), gain);
        }
        send(player, s);
        com.besson.dice_game.chip.ChipLoadout.sync(player);
        DiceGameMod.LOGGER.info("[商店] {} 打开商店：{} 张牌（效果 {} / 战斗 {}，贵宾卡加赠 {}）",
                player.getName().getString(), s.cards.size(), effect, battle, s.vip ? 1 : 0);
    }

    /** 退出界面：本次商店作废 */
    public static void close(ServerPlayer player) {
        if (OPEN.remove(player.getUUID())) {
            DiceGameMod.LOGGER.info("[商店] {} 关闭商店", player.getName().getString());
        }
    }

    /**
     * 单次开商店时，黑市注入卡最多展示 / 出售几张。
     *
     * <p>与主动「一次最多选 1~3 张」对齐（{@link com.besson.dice_game.data.role.BlackMarketBossAdapter#MAX_CARDS}）。
     * 若目标商店里累积了更多黑市卡（例如第一次给 3 张、第二次又给 2 张 = 5 张待注入），
     * 本次最多展示 {@code MAX_INJECTED_DISPLAY} 张，其余<b>随机保留</b>到待注入队列，下次开商店再弹。</p>
     */
    public static final int MAX_INJECTED_DISPLAY = com.besson.dice_game.data.role.BlackMarketBossAdapter.MAX_CARDS;

    /**
     * role_16 黑市掌权人主动：把目标玩家 NBT 里的待注入卡（{@code KEY_PENDING_SHOP_CARDS}）弹入本次商店会话，
     * 售价固定 {@link Economy} 之外的黑市固定价 2（不是 {@link #BASE_PRICE}）。
     *
     * <p><b>叠加</b>：队列是逗号追加（见 {@code BlackMarketBossAdapter#injectShop}），多次注入累加。</p>
     * <p><b>超上限随机</b>：若队列总数 &gt; {@link #MAX_INJECTED_DISPLAY}，随机挑这么多张展示，其余<b>随机保留</b>
     * 回写队列，下次开商店再弹（不丢弃）。</p>
     */
    private static void injectPendingCards(ServerPlayer player, Session s) {
        String raw = player.getPersistentData()
                .getString(com.besson.dice_game.data.role.BlackMarketBossAdapter.KEY_PENDING_SHOP_CARDS);
        if (raw == null || raw.isEmpty()) {
            return;
        }
        List<String> ids = new ArrayList<>();
        for (String id : raw.split(",")) {
            String cid = id.trim();
            if (!cid.isEmpty()) {
                ids.add(cid);
            }
        }
        if (ids.isEmpty()) {
            player.getPersistentData().remove(com.besson.dice_game.data.role.BlackMarketBossAdapter.KEY_PENDING_SHOP_CARDS);
            return;
        }
        // 超上限 → 随机挑一部分展示，其余随机保留到队列（下次再弹）
        List<String> keep = new ArrayList<>();
        if (ids.size() > MAX_INJECTED_DISPLAY) {
            // 洗牌后取前 MAX_INJECTED_DISPLAY 张展示，余下保留
            java.util.Collections.shuffle(ids, new java.util.Random(player.getRandom().nextLong()));
            while (ids.size() > MAX_INJECTED_DISPLAY) {
                keep.add(ids.remove(ids.size() - 1));
            }
        }
        int injected = 0;
        for (String cid : ids) {
            // 队列条目格式：cardId 或 cardId@ownerUuid（owner 用于「购买黑市卡给放卡黑市 +赏金」）。
            String cardId = cid;
            java.util.UUID owner = null;
            int at = cid.indexOf('@');
            if (at >= 0) {
                cardId = cid.substring(0, at);
                String uuidStr = cid.substring(at + 1).trim();
                try {
                    owner = java.util.UUID.fromString(uuidStr);
                } catch (IllegalArgumentException ignored) {
                    owner = null;   // 脏数据：当作来源未知
                }
            }
            if (cardId.isEmpty()) {
                continue;
            }
            s.cards.add(new Card(cardId,
                    com.besson.dice_game.data.role.BlackMarketBossAdapter.INJECT_PRICE, true, owner));
            injected++;
        }
        // 回写保留项（若有），否则清空队列
        if (keep.isEmpty()) {
            player.getPersistentData().remove(com.besson.dice_game.data.role.BlackMarketBossAdapter.KEY_PENDING_SHOP_CARDS);
        } else {
            player.getPersistentData().putString(
                    com.besson.dice_game.data.role.BlackMarketBossAdapter.KEY_PENDING_SHOP_CARDS,
                    String.join(",", keep));
        }
        if (injected > 0) {
            DiceGameMod.LOGGER.info("[商店] {} 的商店被注入了 {} 张黑市卡（价 {}），队列保留 {} 张待下次",
                    player.getName().getString(), injected,
                    com.besson.dice_game.data.role.BlackMarketBossAdapter.INJECT_PRICE, keep.size());
        }
    }

    /**
     * §128 转账：只能转给在线玩家，每次进店只能转一次。
     *
     * <p><b>★ 2026-11-21 手续费整体下线</b>（用户拍板）：转多少到多少；界面上原来显示手续费的
     * 那一行改成了「转账 / 存款」两栏。{@code Economy#transferFee} 等字段保留但不再被调用
     * （删字段会让旧 economy.json 解析报错）。</p>
     */
    public static void transfer(ServerPlayer player, String targetName, int amount) {
        Economy.ensureLoaded();
        Session s = OPEN.live(player.getUUID(), player.level().getGameTime());
        if (s == null) {
            Notify.to(player, "notice.dice_game.shop_closed", 0xFFFF5555);
            return;
        }
        if (s.transferred) {
            Notify.to(player, "notice.dice_game.transfer_once", 0xFFFF5555);
            return;
        }
        if (amount <= 0 || targetName == null || targetName.isEmpty()) {
            return;
        }
        // 额度规则统一由 ChipTransfer 判定（未装资金终端：5 的整数倍且不超过余额 10% 上限；
        // 装了资金终端：5..余额；两种情况余额 < 5 一律拒绝），双端共用同一套公式
        if (!com.besson.dice_game.chip.ChipTransfer.isValidTransferAmount(player, amount)) {
            DiceGameMod.LOGGER.warn("[商店] 拒绝 {} 的非法转账金额：{}（余额 {}）",
                    player.getName().getString(), amount, Coins.get(player));
            return;
        }
        ServerPlayer target = player.server.getPlayerList().getPlayerByName(targetName);
        if (target == null || target == player) {
            Notify.to(player, "notice.dice_game.transfer_online_only", 0xFFFF5555);
            return;
        }
        int own = Coins.get(player);
        // 严禁欠债转账（含女王 role_14：女王负余额购买特权仅限商店购物，绝不适用于转账）
        if (own < 0) {
            Notify.to(player, "notice.dice_game.transfer_in_debt", 0xFFFF5555);
            return;
        }
        // 额度 / 余额校验已在上方由 ChipTransfer.isValidTransferAmount 完成
        // （未装终端：5 的整数倍且 ≤ 余额 10% 上限；装了终端：5..余额；余额 < 5 一律拒绝）
        boolean crossDim = !player.level().dimension().equals(target.level().dimension());
        // ★ 2026-11-21（用户拍板）：手续费整体下线 —— 转多少到多少，不再算 fee。
        // 用 Coins.take 兜底扣款（绝不扣成负数），并按实际扣除量入账，杜绝任何透支印币路径。
        int paid = Coins.take(player, amount);
        if (paid <= 0) {
            return;
        }
        Coins.add(target, paid);
        s.transferred = true;
        // 筹码：资金终端（+1 赏金）/ 握手协议（双方 +2 疗愈）
        com.besson.dice_game.chip.ChipTransfer.onTransfer(player, target, paid);
        // #17 金币炸弹：转账发起方持有时将剩余时长转移给收款方，并记 lastOwner
        com.besson.dice_game.mobeffect.CoinBombTracker.onTransfer(player, target);
        DiceGameMod.LOGGER.info("[商店] {} 转账给 {}：{}（余额 {}）",
                player.getName().getString(), target.getName().getString(), paid, Coins.get(player));
        Notify.to(player, crossDim
                        ? "notice.dice_game.transfer_sent_free_cross"
                        : "notice.dice_game.transfer_sent_free",
                0xFF7FE3A0, paid);
        Notify.to(target, "notice.dice_game.transfer_received", 0xFF7FE3A0, paid);
        send(player, s);
        com.besson.dice_game.chip.ChipLoadout.sync(player);
    }

    /**
     * 银行卡存储：装备通用筹码「银行卡」（{@code gen_bank_card}）的玩家在转账界面将金币存入银行卡物品。
     *
     * <p>无需选中其他在线玩家（单人可用），金额规则与转账共用 {@link com.besson.dice_game.chip.ChipTransfer}
     * （60% 上限、最小 5、步进 5、严禁透支）。扣币后通过 {@code ChipLoadout.sync} 刷新客户端余额与滑块区间，
     * 不主动下发 {@code ShopOpenPayload} 以保持玩家停留在转账界面。</p>
     */
    public static void storeToBankCard(ServerPlayer player, int amount) {
        Economy.ensureLoaded();
        Session s = OPEN.live(player.getUUID(), player.level().getGameTime());
        if (s == null) {
            Notify.to(player, "notice.dice_game.shop_closed", 0xFFFF5555);
            return;
        }
        if (s.stored) {
            Notify.to(player, "notice.dice_game.bank_card_store_once", 0xFFFF5555);
            return;
        }
        if (!com.besson.dice_game.chip.ChipTransfer.hasBankCard(player)) {
            Notify.to(player, "notice.dice_game.bank_card_required", 0xFFFF5555);
            return;
        }
        if (amount <= 0) {
            return;
        }
        int own = Coins.get(player);
        // 严禁欠债存钱（与转账口径一致，杜绝透支印币）
        if (own < 0) {
            Notify.to(player, "notice.dice_game.transfer_in_debt", 0xFFFF5555);
            return;
        }
        if (!com.besson.dice_game.chip.ChipTransfer.isValidTransferAmount(player, amount)) {
            DiceGameMod.LOGGER.warn("[商店] 拒绝 {} 的非法银行卡存储金额：{}（余额 {}）",
                    player.getName().getString(), amount, own);
            return;
        }
        int paid = Coins.take(player, amount);
        if (paid <= 0) {
            return;
        }
        s.stored = true;
        ItemStack card = com.besson.dice_game.item.BankCardItem.create(paid);
        com.besson.dice_game.tile.TileEffects.give(player, card);
        send(player, s);
        com.besson.dice_game.chip.ChipLoadout.sync(player);
        DiceGameMod.LOGGER.info("[商店] {} 存储 {} 金币至银行卡（余额 {}）",
                player.getName().getString(), paid, Coins.get(player));
        Notify.to(player, "notice.dice_game.bank_card_stored", 0xFF7FE3A0, paid);
    }

    /** 技能卡「商人」的下标（{@link com.besson.dice_game.data.RoleCards#NAMES} 第 1 条） */
    public static final int MERCHANT_ROLE_INDEX = 1;

    /**
     * §135 隐藏机制：装备技能卡「商人」时，转账界面多显示一列「当前金币」。
     *
     * <p>只有商人能拿到这份数据，其他玩家收到空串（客户端据此决定是否画金币列）。</p>
     */
    public static void sendTransferInfo(ServerPlayer player) {
        // A16：必须持有有效的商店会话（对照 transfer() 第一行），否则一律不发
        Session s = OPEN.live(player.getUUID(), player.level().getGameTime());
        if (s == null) {
            return;
        }
        // 同步最新金币与筹码装配状态，确保转账界面的银行卡按钮与上限实时准确
        com.besson.dice_game.chip.ChipLoadout.sync(player);
        boolean merchant = com.besson.dice_game.data.RoleState.roleIndex(player)
                == MERCHANT_ROLE_INDEX;
        String data = "";
        if (merchant) {
            // A16：每次进店只允许请求一次，重复请求直接丢弃（不发包）
            if (s.transferInfoSent) {
                return;
            }
            s.transferInfoSent = true;
            // A15：边拼边判长度，序列化上限 4096，这里留安全余量，超限即截断并加省略标记
            final int limit = 1900;
            StringBuilder sb = new StringBuilder();
            boolean truncated = false;
            for (ServerPlayer p : player.server.getPlayerList().getPlayers()) {
                if (p == player) {
                    continue;
                }
                String seg = p.getName().getString() + ":" + Coins.get(p);
                int add = (sb.length() > 0 ? 1 : 0) + seg.length();
                if (sb.length() + add > limit) {
                    truncated = true;
                    break;
                }
                if (sb.length() > 0) {
                    sb.append('|');
                }
                sb.append(seg);
            }
            if (truncated) {
                sb.append("|...");
            }
            data = sb.toString();
        }
        PacketDistributor.sendToPlayer(player,
                new com.besson.dice_game.net.TransferInfoPayload(data));
    }



    /** 以服务端保存的报价完成单槽购买。 */
    public static void buy(ServerPlayer player, java.util.UUID sessionId, int slot) {
        if (sessionId == null || slot < 0) {
            return;
        }
        Session s = OPEN.live(player.getUUID(), player.level().getGameTime());
        if (s == null || !s.id.equals(sessionId)) {
            PacketDistributor.sendToPlayer(player,
                    new com.besson.dice_game.net.NoticePayload(
                            com.besson.dice_game.data.Lang.t("text.dice_game.shopmanager.1"), 0xFFFF5555));
            return;
        }
        if (slot >= s.cards.size()) {
            send(player, s);
            return;
        }
        Card card = s.cards.get(slot);
        if (card.sold || card.count <= 0 || card.price < 0) {
            send(player, s);
            return;
        }
        ItemStack purchase = purchaseStack(card);
        if (purchase.isEmpty()) {
            DiceGameMod.LOGGER.warn("[商店] 拒绝无法交付的商品 {}", card.id);
            send(player, s);
            return;
        }
        int total = Math.max(0, card.price - (s.vip ? 1 : 0));
        int have = Coins.get(player);
        // 统一超额支付与女王 -100 下限口径（转账 / 银行卡存币不走这里）
        if (!Coins.canPay(player, total)) {
            DiceGameMod.LOGGER.info("[商店] {} 无法支付 {} 星币（余额 {}），拒绝购买",
                    player.getName().getString(), total, have);
            send(player, s);
            return;
        }
        if (!Coins.pay(player, total)) {
            send(player, s);
            return;
        }
        // TileEffects.give 保证满包时把完整剩余栈掉到玩家脚边。
        com.besson.dice_game.tile.TileEffects.give(player, purchase);
        card.sold = true;
        if (card.blackMarket) {
            com.besson.dice_game.data.role.BlackMarketBossAdapter.onShopCardPurchased(card.ownerUuid);
        }
        DiceGameMod.LOGGER.info("[商店] {} 购买槽位 {}（{} ×{}，花费 {}，余额 {}）",
                player.getName().getString(), slot, card.id, card.count, total, Coins.get(player));
        send(player, s);
        com.besson.dice_game.chip.ChipLoadout.sync(player);
    }

    private static ItemStack purchaseStack(Card card) {
        if (CardDefs.NS.concat("blank_card").equals(card.id)) {
            net.minecraft.resources.ResourceLocation id = net.minecraft.resources.ResourceLocation.tryParse(card.id);
            if (id == null) {
                return ItemStack.EMPTY;
            }
            net.minecraft.world.item.Item item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(id);
            return item == net.minecraft.world.item.Items.AIR
                    ? ItemStack.EMPTY : new ItemStack(item, card.count);
        }
        if (CardDefs.byId(card.id) == null) {
            return ItemStack.EMPTY;
        }
        var holder = DiceGameMod.cardItem(card.id);
        return holder == null ? ItemStack.EMPTY : new ItemStack(holder.get(), card.count);
    }

    /**
     * 掷一张卡的价格。
     *
     * <p>2026-11-23 改版后的口径：基础价恒为 {@link #BASE_PRICE}，
     * 老板娘被动「每张牌降价」= 按 {@code discountChance}% 概率在基础价上<b>减</b> {@code discountAmount} 金币
     * （普通 60% / 减 2；潜能 40% / 减 4），价格最低钳到 0。</p>
     *
     * @param discounted     老板娘是否在线（全服判定，决定这次降价掷不掷）
     * @param basePrice      本次会话的基础价
     * @param discountAmount 本次会话的降价减免金额（普通 2 / 潜能 4）
     * @param discountChance 本次会话的降价概率（百分比，普通 60 / 潜能 40）
     */
    private static Card roll(ServerPlayer player, Session session, CardKind type, boolean discounted,
                             int basePrice, int discountAmount, int discountChance) {
        String id;
        int count = 1;
        if (type == CardKind.EFFECT) {
            List<CardDef> effects = CardDefs.shopEffectPool();
            int selected = RNG.nextInt(effects.size() + 1);
            if (selected == effects.size()) {
                id = CardDefs.NS + "blank_card";
                count = 3;
            } else {
                id = effects.get(selected).id();
            }
        } else {
            id = pick(type).id();
        }
        int price = basePrice;
        if (discounted && RNG.nextInt(100) < discountChance) {
            price = Math.max(0, price - discountAmount);
        }
        return new Card(id, count, price);
    }

    /**
     * 老板娘潜能（role_01）：<b>自身</b>进入商店时，本次会话里<b>必定有 1 张卡牌免费</b>（价格设为 0）。
     *
     * <p>★ 2026-11-23：替换掉已移除的「自身商店卡牌初始价格变为 3」。
     * 选牌口径：按商店现有规则从本次会话里<b>随机</b>抽 1 张未售出、且不是黑市注入（售价固定 2）的卡，
     * 把它的价格直接设为 0。抽不到（会话里没有合格卡）时什么都不做，不报错。</p>
     *
     * @return 是否真的免掉了 1 张（false = 没有合格卡）
     */
    private static boolean makeOneCardFree(Session s) {
        List<Card> pool = new ArrayList<>();
        for (Card c : s.cards) {
            if (!c.sold && !c.blackMarket) {
                pool.add(c);
            }
        }
        if (pool.isEmpty()) {
            return false;
        }
        Card free = pool.get(RNG.nextInt(pool.size()));
        free.price = 0;
        DiceGameMod.LOGGER.info("[商店] 老板娘潜能：本次商店 1 张卡牌免费（{}）", free.id);
        return true;
    }

    private static CardDef pick(CardKind type) {        List<CardDef> pool = new ArrayList<>();
        for (CardDef d : CardDefs.randomPool()) {
            if (d.type() == type) {
                pool.add(d);
            }
        }
        if (pool.isEmpty()) {
            pool = new ArrayList<>(CardDefs.randomPool());
        }
        return pool.get(RNG.nextInt(pool.size()));
    }

    /**
     * 掷商店专属稀有卡（碳酸饮料 / 雪糕 / 能量套餐）。
     *
     * <p>用<b>一次</b> {@code nextInt(100)} 定档：落在 {@code [0, RARE_TOTAL_CHANCE)} 内按下标取卡，
     * 每张恰好 {@link #RARE_CARD_CHANCE}%（1%）、合计 3%；落在外面（97%）返回 {@code null}，
     * 由调用方回落原有随机池。用单次取模而不是「逐张连掷」，避免后掷的卡被前面吃掉概率。</p>
     *
     * <p>价格口径与其它卡完全一致：本方法只换一张 {@link CardDef}，基础价 / 老板娘降价（60% 减 2）/
     * 潜能降价（40% 减 4）/ 1 张免费都照旧走 {@link #roll} 与 {@link #makeOneCardFree} 同一条路。</p>
     *
     * @return 稀有卡的定义；本次没掷中（或 id 查不到）时返回 {@code null}
     */
    private static CardDef pickRareCard() {
        int r = RNG.nextInt(100);
        if (r >= RARE_TOTAL_CHANCE) {
            return null;
        }
        return CardDefs.byId(SHOP_RARE_CARDS[r / RARE_CARD_CHANCE]);
    }

    private static void give(ServerPlayer player, String cardId) {
        var holder = DiceGameMod.cardItem(cardId);
        if (holder == null) {
            return;
        }
        ItemStack st = new ItemStack(holder.get());
        // K2：统一走加固后的发物品方法（copy + 检查剩余量 + 清除拾取延迟）
        com.besson.dice_game.tile.TileEffects.give(player, st);
        // ⚠ role_16 黑市被动不在这里触发：赏金只对「黑市注入卡被购买」计（见 buy() 里的 blackMarketBought 累加），
        //   商店自然刷出的卡购买不加赏金。
    }

    /** 下发服务端会话与完整报价。 */
    private static void send(ServerPlayer player, Session s) {
        List<com.besson.dice_game.net.ShopOpenPayload.Quote> quotes = new ArrayList<>(s.cards.size());
        for (Card card : s.cards) {
            int price = Math.max(0, card.price - (s.vip ? 1 : 0));
            quotes.add(new com.besson.dice_game.net.ShopOpenPayload.Quote(
                    card.id, card.count, price, card.sold));
        }
        PacketDistributor.sendToPlayer(player,
                new ShopOpenPayload(s.id, quotes, Coins.get(player), s.sale));
    }

    /**
     * 大酬宾：玩家身上是否还有「大酬宾」加赠次数。
     *
     * <p>大酬宾的落点就是问号事件 {@link com.besson.dice_game.event.TileEvents.Type#SALE}
     * → {@link #grantSaleBonus}，状态存在玩家持久化 NBT 的
     * {@link #KEY_SALE_BONUS} 里（{@code EventStatus} 只管急行/红温，没有大酬宾状态）。</p>
     *
     * <p>本方法是<b>纯读</b>，用于给客户端发界面上的「大酬宾」标记；扣次数只在
     * {@link #open} 里做一次，别在这里扣。</p>
     */
    private static boolean hasSaleBuff(ServerPlayer player) {
        return saleBonus(player) > 0;
    }

    /** 玩家还有几次「大酬宾」加赠 */
    private static int saleBonus(ServerPlayer player) {
        return Math.max(0, player.getPersistentData().getInt(KEY_SALE_BONUS));
    }

    /** 问号事件「大酬宾」：让玩家之后 {@code times} 次打开商店各多给 1 效果牌 1 战斗牌 */
    public static void grantSaleBonus(ServerPlayer player, int times) {
        int now = saleBonus(player);
        player.getPersistentData().putInt(KEY_SALE_BONUS, now + Math.max(0, times));
        DiceGameMod.LOGGER.info("[商店] {} 获得大酬宾 {} 次（累计 {}）",
                player.getName().getString(), times, now + times);
    }

    /**
     * 在线玩家里是否有装备着「老板娘」（{@code role_01} → 1 起算编号 1）技能卡的人。
     *
     * <p>老板娘被动（{@code role.dice_game.role_01.skill.2}）：所有玩家的商店额外出售
     * 1 张战斗牌，且每张牌有 30% 概率初始价格变为 3。所以判定的是<b>全服</b>在线玩家，
     * 不区分是不是自己——包括发起者本人。</p>
     *
     * <p>用 {@link com.besson.dice_game.data.RoleState#roleIndex} 读装备附件里那张卡的
     * 编号（1 起算，0 = 未装备），与 {@link #MERCHANT_ROLE_INDEX} 同一口径。</p>
     */
    private static boolean landladyOnline(ServerPlayer player) {
        if (player == null || player.server == null) {
            return false;
        }
        for (ServerPlayer p : player.server.getPlayerList().getPlayers()) {
            if (isLandlady(p)) {
                return true;
            }
        }
        return false;
    }

    /**
     * <b>这个玩家自己</b>是不是装备着「老板娘」（{@code role_01}）技能卡。
     *
     * <p>与 {@link #landladyOnline} 的区别是关键：</p>
     * <ul>
     *   <li>{@code landladyOnline(player)} = <b>全服任一</b>在线玩家装备就算 → 用于「所有玩家的商店 +1 战斗牌」；</li>
     *   <li>{@code isLandlady(player)} = <b>当前这个玩家自己</b>装备 → 用于「老板娘进店得 1 金币」与潜能初始价 3。</li>
     * </ul>
     *
     * <p>把两者混用会让「A 是老板娘」时「B 进店也拿金币」，与文案不符。</p>
     */
    public static boolean isLandlady(ServerPlayer player) {
        return player != null
                && com.besson.dice_game.data.RoleState.roleIndex(player) == MERCHANT_ROLE_INDEX;
    }

    /**
     * 这个玩家的老板娘技能卡是否已潜能突破。
     *
     * <p>数据在卡上（{@code RoleCardData.potential}），所以卡被取下、换给别人，突破状态跟着卡走。
     * 未装备任何卡时 {@link com.besson.dice_game.data.RoleState#potential} 读的是
     * {@code RoleCardData.DEFAULT}（false），不会误判。</p>
     */
    public static boolean hasLandladyPotential(ServerPlayer player) {
        return player != null && com.besson.dice_game.data.RoleState.potential(player);
    }

    /**
     * <b>全服</b>在线玩家里，是否有「老板娘且已潜能突破」的人。
     *
     * <p>用于降价档位：被动的作用域是「所有玩家的商店」，潜能改写的又是被动本身，
     * 所以潜能老板娘在线时，所有人的降价价都从 3 变 1。</p>
     */
    private static boolean landladyPotentialOnline(ServerPlayer player) {
        if (player == null || player.server == null) {
            return false;
        }
        for (ServerPlayer p : player.server.getPlayerList().getPlayers()) {
            if (isLandlady(p) && hasLandladyPotential(p)) {
                return true;
            }
        }
        return false;
    }
}
