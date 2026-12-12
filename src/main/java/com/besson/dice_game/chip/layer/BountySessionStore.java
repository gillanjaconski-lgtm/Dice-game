package com.besson.dice_game.chip.layer;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

/**
 * 赏金（bounty）状态的<b>会话级</b>结构化存储。
 *
 * <h2>为什么不再写玩家 NBT</h2>
 * <p>旧实现把赏金状态散落在玩家 {@code persistentData} 的两处：</p>
 * <ul>
 *   <li>{@code dice_game_bounty_layers}（增量段）——而且被<b>两套语义不同的写入口</b>同时读写：
 *       {@link LayerStore} 写的是「增量段」（显示值 = 筹码基础段 + 增量段），
 *       {@code chip.ChipStats} 写的是「绝对值」且夹到 999，语义冲突（串台）；</li>
 *   <li>{@code dice_game_chip_grant_offset}（某条筹码自带层数被偷掉的偏移）——与上者一样跟着存档走，
 *       上一局 / 上一次登录偷剩的偏移会原样带进下一局（跨局残留）。</li>
 * </ul>
 *
 * <p>现在两段状态都收进本类，按玩家 UUID 存成<b>结构化</b>的两张表：</p>
 * <ul>
 *   <li>{@link #volatileLayers} —— 事件累计出来的增量段；</li>
 *   <li>{@link #grantOffset} —— 每条赏金筹码自带层数的负偏移（面具偷层）。</li>
 * </ul>
 * 读写入口仍然只有 {@link LayerStore}（本类只做存储，不做上限 / 广播 / 派发），所有调用方零改动。
 *
 * <h2>会话级 = 不落盘</h2>
 * <p>玩家下线（{@link PlayerEvent.PlayerLoggedOutEvent}）清掉自己的条目、关服
 * （{@link ServerStoppingEvent}）整表丢弃，所以不会有任何跨局 / 跨登录残留；
 * 同一会话内死亡 / 重生 / 换维度 UUID 不变，状态照常保留。</p>
 *
 * <h2>旧 NBT 键</h2>
 * <p>{@link #LEGACY_KEY_LAYERS} / {@link #LEGACY_KEY_GRANT_OFFSET} 已彻底不再被读取；
 * 登录时顺手把老存档里残留的这两个键删掉，避免它们继续躺在 NBT 里被别的代码（或附属模组）误读。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class BountySessionStore {

    /** 旧增量段 NBT 键（已废弃：只用于登录时清理，不再读写）。 */
    public static final String LEGACY_KEY_LAYERS = "dice_game_bounty_layers";

    /** 旧「筹码自带层数被偷偏移」NBT 键（已废弃：只用于登录时清理，不再读写）。 */
    public static final String LEGACY_KEY_GRANT_OFFSET = "dice_game_chip_grant_offset";

    /** 玩家 UUID → 增量段 */
    private static final Map<UUID, Integer> VOLATILE = new ConcurrentHashMap<>();

    /** 玩家 UUID → （筹码 id → 非正偏移） */
    private static final Map<UUID, Map<String, Integer>> GRANT_OFFSETS = new ConcurrentHashMap<>();

    private BountySessionStore() {
    }

    /* ---------------- 增量段 ---------------- */

    /** 事件累计出来的增量（不落盘；无记录 = 0）。 */
    public static int volatileLayers(ServerPlayer player) {
        return player == null ? 0 : VOLATILE.getOrDefault(player.getUUID(), 0);
    }

    /** 写增量段（写 0 = 删条目，保持表干净）。 */
    public static void setVolatileLayers(ServerPlayer player, int value) {
        if (player == null) {
            return;
        }
        if (value == 0) {
            VOLATILE.remove(player.getUUID());
        } else {
            VOLATILE.put(player.getUUID(), value);
        }
    }

    /* ---------------- 筹码自带层数的负偏移（面具偷层） ---------------- */

    /** 该筹码自带的层数被偷掉了多少（恒 ≤ 0）。 */
    public static int grantOffset(ServerPlayer player, String chipId) {
        if (player == null || chipId == null) {
            return 0;
        }
        Map<String, Integer> offsets = GRANT_OFFSETS.get(player.getUUID());
        if (offsets == null) {
            return 0;
        }
        return Math.min(0, offsets.getOrDefault(chipId, 0));
    }

    /** 偏移再扣 / 退回 {@code delta}（结果恒 ≤ 0；回到 0 就删键）。 */
    public static void bumpGrantOffset(ServerPlayer player, String chipId, int delta) {
        if (player == null || chipId == null || delta == 0) {
            return;
        }
        UUID id = player.getUUID();
        Map<String, Integer> offsets = GRANT_OFFSETS.computeIfAbsent(id, k -> new HashMap<>());
        int next = Math.min(0, offsets.getOrDefault(chipId, 0) + delta);
        if (next == 0) {
            offsets.remove(chipId);
            if (offsets.isEmpty()) {
                GRANT_OFFSETS.remove(id);
            }
        } else {
            offsets.put(chipId, next);
        }
    }

    /* ---------------- 会话清理 ---------------- */

    /** 清掉一个玩家的全部赏金会话状态（下线 / 登录重开）。 */
    public static void clear(ServerPlayer player) {
        if (player == null) {
            return;
        }
        VOLATILE.remove(player.getUUID());
        GRANT_OFFSETS.remove(player.getUUID());
    }

    /** 清空整表（关服 / 切档）。 */
    public static void clearAll() {
        VOLATILE.clear();
        GRANT_OFFSETS.clear();
    }

    /**
     * 删掉老存档里残留的两个旧 NBT 键。
     *
     * <p>不再读取它们；删除只是为了不留下「看起来像赏金状态」的死数据。</p>
     */
    public static void purgeLegacyNbt(ServerPlayer player) {
        if (player == null) {
            return;
        }
        var data = player.getPersistentData();
        data.remove(LEGACY_KEY_LAYERS);
        data.remove(LEGACY_KEY_GRANT_OFFSET);
    }

    /* ---------------- 事件 ---------------- */

    /** 登录：新会话从 0 开始，并清掉旧 NBT 键。 */
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            clear(player);
            purgeLegacyNbt(player);
        }
    }

    /** 下线：会话结束，状态不跨登录保留。 */
    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            clear(player);
        }
    }

    /** 关服：整表丢弃（纯内存静态字段，重启后必然是空的，这里只是显式收尾）。 */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        clearAll();
    }
}
