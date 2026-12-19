package com.besson.dice_game;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.besson.dice_game.affix.AffixMaterial;
import com.besson.dice_game.affix.AffixRegistry;
import com.besson.dice_game.affix.AffixTier;
import com.besson.dice_game.client.ClientPayloadHandlers;
import com.besson.dice_game.client.CoinBalanceHud;
import com.besson.dice_game.client.CoinPopupState;
import com.besson.dice_game.client.chip.ChipClientState;
import com.besson.dice_game.card.CraftRegression;
import com.besson.dice_game.net.AffixWorkshopResultPayload;
import com.besson.dice_game.net.CardCraftActionPayload;
import com.besson.dice_game.net.CardCraftOpenPayload;
import com.besson.dice_game.net.CardCraftResultPayload;
import com.besson.dice_game.net.ChipShopBuyPayload;
import com.besson.dice_game.net.ChipShopClosePayload;
import com.besson.dice_game.net.ChipShopPayload;
import com.besson.dice_game.net.ChipShopPurchasePayload;
import com.besson.dice_game.net.ChipShopRerollPayload;
import com.besson.dice_game.net.ChipShopShieldPayload;
import com.besson.dice_game.net.CoinStatePayload;
import com.besson.dice_game.net.LotteryOpenPayload;
import com.besson.dice_game.net.ShopClosedPayload;
import com.besson.dice_game.shop.ShopRegression;
import com.besson.dice_game.util.Sessions;
import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.locale.Language;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.FormattedCharSequence;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.network.connection.ConnectionType;

/** 不连接游戏服务器，回归会话规则、消息编解码及两种语言的词条。 */
public final class TradeRegression {
    private TradeRegression() {}

    public static void run() {
        // 组件编解码需要内建注册表；此入口没有 FML 扫描器或游戏世界。
        SharedConstants.tryDetectVersion();
        LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        Bootstrap.bootStrap();
        CraftRegression.run();
        clientBalance();
        ShopRegression.run();
        UUID id = new UUID(42, 81);
        Sessions<UUID, Long> sessions = Sessions.ofTicks();
        long until = 5_000_000_000L;
        sessions.put(id, until);
        check(sessions.isLive(id, until - 1) && !sessions.isLive(id, until) && sessions.isEmpty(),
                "截止游戏刻起会话应当失效");
        sessions.put(id, until);
        check(sessions.sweep(until - 1) == 0 && sessions.sweep(until) == 1 && sessions.sweep(until + 1) == 0,
                "定时清扫和即时过期应遵循相同期限");

        long shop = -8_000_000_001L;
        roundTrip(ChipShopPayload.STREAM_CODEC, new ChipShopPayload("apple|carrot", -37, 13, 2, 4,
                "MARK,HEAL", 8, 0, 12, 7, false, true, shop, 312, false, until));
        roundTrip(ChipShopPayload.STREAM_CODEC, new ChipShopPayload("", 14, 0, 0, 1,
                "", 3, 5, 9, 0, true, false, shop, 0, true, until - 100));
        roundTrip(ChipShopBuyPayload.STREAM_CODEC, new ChipShopBuyPayload(shop, 312, 1, "carrot"));
        roundTrip(ChipShopPurchasePayload.STREAM_CODEC, new ChipShopPurchasePayload(shop, 0, 19));
        roundTrip(ChipShopRerollPayload.STREAM_CODEC, new ChipShopRerollPayload(shop, 2, 10));
        roundTrip(ChipShopShieldPayload.STREAM_CODEC, new ChipShopShieldPayload(shop, 4, 1));
        roundTrip(ChipShopClosePayload.STREAM_CODEC, new ChipShopClosePayload(shop));
        roundTrip(ShopClosedPayload.STREAM_CODEC, new ShopClosedPayload(shop));
        roundTrip(LotteryOpenPayload.STREAM_CODEC, new LotteryOpenPayload(127, 10, 100));
        check(CoinPopupState.HOLD_TICKS == 60, "金币变化定格时长应为三秒");
        roundTrip(CardCraftOpenPayload.STREAM_CODEC, new CardCraftOpenPayload(id, -7));
        roundTrip(CardCraftActionPayload.STREAM_CODEC, new CardCraftActionPayload(id, 1, false, "attack"));
        roundTrip(CardCraftActionPayload.STREAM_CODEC, new CardCraftActionPayload(id, 0, true, ""));

        var craft = decode(CardCraftResultPayload.STREAM_CODEC, new CardCraftResultPayload(id, 1, false, true,
                Component.translatable("gui.dice_game.card_craft.missing", Component.literal("材料")), -3));
        check(id.equals(craft.sessionId()) && craft.requestId() == 1 && !craft.ok()
                && craft.sessionValid() && craft.newCoins() == -3, "合成屋反馈字段往返不一致");
        var workshop = decode(AffixWorkshopResultPayload.STREAM_CODEC, new AffixWorkshopResultPayload(false,
                Component.translatable("gui.dice_game.workshop.result.material_required",
                        AffixMaterial.MOONLIGHT_DUST.displayName(), 2), -7, false));
        check(!workshop.ok() && workshop.newCoins() == -7 && !workshop.highlightSuccess(), "工坊反馈字段往返不一致");
        check(AffixRegistry.all().size() == 36, "词条回归必须覆盖 36 条注册定义");

        checkLanguage("zh_cn", true, craft.message(), "缺少：材料", workshop.message(), "月光之尘不足，需要 2 个");
        checkLanguage("en_us", false, craft.message(), "Missing: 材料", workshop.message(),
                "Not enough Dust of Moonlight. Required: 2.");
        System.out.println("交易状态、货架、到期边界、消息往返与双语词条通过");
    }

    private static void clientBalance() {
        try {
            ClientPayloadHandlers.handleCoinState(new CoinStatePayload(301, 0, true));
            check(ChipClientState.coins == 301 && !CoinPopupState.isActive(), "初始余额只同步，不弹提示");
            ClientPayloadHandlers.handleCoinState(new CoinStatePayload(286, -15, false));
            check(ChipClientState.coins == 286 && CoinPopupState.amount() == -15,
                    "筹码付款后，转账与能力配置应立即使用服务端余额");
            CoinBalanceHud.reset();
            ClientPayloadHandlers.handleCoinState(new CoinStatePayload(-7, 0, true));
            check(ChipClientState.coins == -7 && !CoinPopupState.isActive(), "负余额应原样同步");
        } finally {
            CoinBalanceHud.reset();
            ChipClientState.clear();
        }
    }

    private static void checkLanguage(String id, boolean chinese, Component craft, String expectedCraft,
                                      Component workshop, String expectedWorkshop) {
        Map<String, String> strings = loadLanguage(id);
        check(!strings.getOrDefault("subtitles.dice_game.skill_ready", "").isBlank(), id + " 缺少技能就绪字幕");
        Language prior = Language.getInstance();
        Language.inject(new Language() {
            @Override public String getOrDefault(String key, String fallback) { return strings.getOrDefault(key, fallback); }
            @Override public boolean has(String key) { return strings.containsKey(key); }
            @Override public boolean isDefaultRightToLeft() { return false; }
            @Override public FormattedCharSequence getVisualOrder(FormattedText text) { return prior.getVisualOrder(text); }
        });
        try {
            check(craft.getString().equals(expectedCraft), id + " 合成屋译文：" + craft.getString());
            check(workshop.getString().equals(expectedWorkshop), id + " 工坊译文：" + workshop.getString());
            for (var def : AffixRegistry.all()) {
                String key = "affix.dice_game." + def.id();
                check(strings.containsKey(key), id + " 缺少 " + key);
                for (var tier : AffixTier.values()) {
                    for (float roll : new float[]{0f, 0.5f, 1f, Float.NaN}) {
                        String text = def.formatComponent(tier, roll).getString();
                        check(!text.isBlank() && !text.contains("%s") && !text.contains("%%") && !text.equals(key),
                                id + " 词条显示异常：" + text);
                        if (chinese) check(text.equals(def.formatText(tier, roll)), "词条数值或文案变化：" + text);
                    }
                }
            }
        } finally {
            Language.inject(prior);
        }
    }

    private static Map<String, String> loadLanguage(String id) {
        Map<String, String> values = new HashMap<>();
        try (var stream = TradeRegression.class.getResourceAsStream("/assets/dice_game/lang/" + id + ".json")) {
            check(stream != null, "找不到语言资源 " + id);
            Language.loadFromJson(stream, values::put);
        } catch (IOException e) {
            throw new AssertionError("读取语言资源失败：" + id, e);
        }
        return values;
    }

    private static <T> void roundTrip(StreamCodec<RegistryFriendlyByteBuf, T> codec, T value) {
        check(value.equals(decode(codec, value)), "消息往返不一致：" + value);
    }

    private static <T> T decode(StreamCodec<RegistryFriendlyByteBuf, T> codec, T value) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        try {
            codec.encode(buffer, value);
            T decoded = codec.decode(buffer);
            check(!buffer.isReadable(), "消息还有未读取的字段：" + value);
            return decoded;
        } finally {
            buffer.release();
        }
    }

    private static void check(boolean passed, String failure) {
        if (!passed) throw new AssertionError(failure);
    }
}
