package com.besson.dice_game.client;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.client.chip.ChipClientState;
import com.besson.dice_game.client.chip.ChipStackClient;
import com.besson.dice_game.client.dice.DiceRollAnimation;
import com.besson.dice_game.client.shop.TransferScreen;
import com.besson.dice_game.client.target.TargetScreen;
import com.besson.dice_game.client.target.TargetSnapshotAssembler;
import com.besson.dice_game.client.tile.TileResultOverlay;
import com.besson.dice_game.net.NoticePayload;
import com.besson.dice_game.net.TargetPromptPayload;
import com.besson.dice_game.client.role.ChineseGirlBurstFx;
import com.besson.dice_game.net.ChineseGirlBurstPayload;
import com.besson.dice_game.net.CoinStatePayload;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.TextColor;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

/**
 * 客户端专属网络包处理辅助：将 {@code net.minecraft.client.*} 符号从共用类 {@code ModPayloads} 中隔离。
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class ClientPayloadHandlers {

    private static final TargetSnapshotAssembler TARGETS = new TargetSnapshotAssembler();

    private ClientPayloadHandlers() {
    }

    /** Network registration enters here on the client thread; fragments never reach a picker. */
    public static void handleTargetPrompt(TargetPromptPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null) {
            return;
        }
        TargetSnapshotAssembler.Metadata metadata = new TargetSnapshotAssembler.Metadata(
                payload.title(), payload.view(), payload.meta(), payload.source(), payload.serverViewDistance(),
                payload.scope(), payload.allowCrossDimension(), payload.allowDynamicTargets());
        TargetSnapshotAssembler.Update update = TARGETS.accept(new TargetSnapshotAssembler.Page(
                payload.id(), payload.snapshotId(), payload.pageIndex(), payload.complete(), metadata, payload.entries()));
        if (update.started() || update.status() == TargetSnapshotAssembler.Status.REJECTED) {
            TargetScreen.discardSelection();
        }
        if (update.status() == TargetSnapshotAssembler.Status.PUBLISHED) {
            TargetScreen.open(update.snapshot());
        }
    }

    public static boolean canConfirmTarget(int sessionId, long snapshotId) {
        return TARGETS.canConfirm(sessionId, snapshotId);
    }

    public static void finishTargetSelection(int sessionId, long snapshotId) {
        TARGETS.dismiss(sessionId, snapshotId);
    }

    /** 转账与能力配置共用余额。只收到金币变化时也要更新，不必再请求全量装配状态。 */
    public static void handleCoinState(CoinStatePayload payload) {
        if (payload == null) return;
        ChipClientState.coins = payload.balance();
        CoinBalanceHud.accept(payload);
    }

    /** 将中华娘延迟爆发时间线交给纯客户端特效。 */
    public static void handleChineseGirlBurst(ChineseGirlBurstPayload payload) {
        ChineseGirlBurstFx.handlePayload(payload);
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        TARGETS.reset();
        TargetScreen.discardSelection();
        TargetScreen.setServerViewDistance(0);
        ArenaScreen.onClientLogout();
        ChipClientState.clear();
        ChipStackClient.clear();
        TransferScreen.clear();
        TileResultOverlay.clear();
        DiceRollAnimation.clear();
    }

    /** 在客户端 action bar 展示服务端发来的本地化提示。 */
    public static void showNotice(NoticePayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.displayClientMessage(
                    payload.text().copy()
                            .withStyle(st -> st.withColor(TextColor.fromRgb(payload.color()))),
                    true);
        }
    }
}
