package com.besson.dice_game.card;

import java.util.UUID;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.net.CardCraftOpenPayload;
import com.besson.dice_game.shop.TradeAccess;
import com.besson.dice_game.util.Notify;
import com.besson.dice_game.util.Sessions;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;

/** 合成屋授权只在服务端主线程读写。到期、登出与关服同时由统一会话表兜底清理。 */
public final class CardCraftSessions {

    private static final long SESSION_TICKS = 1500L; // 与卡牌商店一致，每次打开有效 75 秒
    private static final double MAX_DISTANCE_SQR = 8.0D * 8.0D;
    private static final Sessions<UUID, Session> OPEN = new Sessions<>(s -> s.until);

    private static final class Session {
        final UUID id = UUID.randomUUID();
        final UUID playerId;
        final int entityId;
        final ResourceKey<Level> dimension;
        final BlockPos pos;
        final long until;
        int lastRequestId;

        Session(ServerPlayer sp, BlockPos pos) {
            this.playerId = sp.getUUID();
            this.entityId = sp.getId();
            this.dimension = sp.level().dimension();
            this.pos = pos.immutable();
            this.until = sp.level().getGameTime() + SESSION_TICKS;
        }
    }

    private CardCraftSessions() {
    }

    /** 仅由合成屋方块交互调用。一次新交互会取代旧会话。 */
    public static void open(ServerPlayer sp, BlockPos pos) {
        if (!TradeAccess.allowed(sp) || !atHouse(sp, pos)) {
            clear(sp);
            Notify.to(sp, "gui.dice_game.card_craft.unavailable", 0xFFFF6666);
            return;
        }
        Session session = new Session(sp, pos);
        OPEN.put(session.playerId, session);
        PacketDistributor.sendToPlayer(sp, new CardCraftOpenPayload(session.id, Coins.get(sp)));
    }

    private static boolean atHouse(ServerPlayer sp, BlockPos pos) {
        Level level = sp.level();
        return sp.distanceToSqr(pos.getCenter()) <= MAX_DISTANCE_SQR
                && level.hasChunkAt(pos) && level.getWorldBorder().isWithinBounds(pos)
                && level.getBlockState(pos).is(DiceGameMod.SYNTHESIS_HOUSE.get());
    }

    private static Session live(ServerPlayer sp) {
        Session session = OPEN.live(sp.getUUID(), sp.level().getGameTime());
        if (session != null && (session.entityId != sp.getId() || !session.dimension.equals(sp.level().dimension())
                || !atHouse(sp, session.pos))) {
            clear(sp);
            return null;
        }
        return session;
    }

    /** 先占用本次序号再结算。一次制作失败仍可用下一序号继续，重复包不能再扣一次。 */
    static boolean accept(ServerPlayer sp, UUID sessionId, int requestId) {
        Session session = live(sp);
        if (session == null || !isNextRequest(session.id, session.lastRequestId, sessionId, requestId)) {
            return false;
        }
        session.lastRequestId = requestId;
        return true;
    }

    static boolean isNextRequest(UUID active, int last, UUID requested, int next) {
        return active.equals(requested) && next > 0 && next == last + 1;
    }

    /** 离开设施即失效，走回原地需重新交互。 */
    public static void tick(ServerPlayer sp) {
        if (!OPEN.isEmpty() && live(sp) != null && !TradeAccess.allowed(sp)) {
            clear(sp);
        }
    }

    /** 客户端关闭旧界面的迟到包不能清理刚打开的界面。 */
    static void close(ServerPlayer sp, UUID sessionId) {
        Session session = OPEN.get(sp.getUUID());
        if (session != null && session.id.equals(sessionId)) {
            clear(sp);
        }
    }

    public static void clear(ServerPlayer sp) {
        OPEN.remove(sp.getUUID());
    }

    /** 同一刻拆除后在原址重放，也必须重新交互。 */
    public static void removeHouse(Level level, BlockPos pos) {
        for (Session session : OPEN.valuesSnapshot()) {
            if (session.dimension.equals(level.dimension()) && session.pos.equals(pos)) {
                OPEN.remove(session.playerId);
            }
        }
    }
}
