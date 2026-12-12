package com.besson.dice_game.data.role;

import java.util.List;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ChipDef;
import com.besson.dice_game.chip.ChipDefs;
import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.chip.layer.ChipLayerSync;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * role_14 女王 · 主动技能的「不占点数 + 90s 后自动卸下」临时方块筹码。
 *
 * <h2>机制（文案「该筹码不占用点数，持续时间90s」）</h2>
 *
 * <p>「不占点数」没有一个现成的「免费槽」概念（{@link ChipLoadout} 里点数是
 * {@code pointsTotal = BASE_POINTS + bonus + skillSlotPoints}，占用是
 * {@code pointsUsed = Σ cost}）。所以本类用<b>「临时抬升点数上限」</b>来实现「不占点数」：</p>
 *
 * <ol>
 *   <li>装筹码时：直接把它加进 {@code dice_game_chip_loadout}（绕过 {@code canEquip} 的点数检查），
 *       同时 {@link ChipLoadout#addBonus} 加 {@code +cost}，让 {@code pointsTotal} 恰好高出它占用的点数
 *       —— 于是对玩家而言「其余筹码点数一分没少」，等于这枚筹码不占点数。</li>
 *   <li>到时（90s）卸下：从 loadout 移除该 id，同时 {@code addBonus(-cost)} 抵消。
 *       <b>不返还筹码物品</b>（这是限时加成，不是奖励），因此不会刷出免费筹码。</li>
 * </ol>
 *
 * <h2>为什么用 {@link ChipLoadout#setEquippedIds} 而不是 equipFromInventory</h2>
 *
 * <p>{@code equipFromInventory} 要求筹码物品真的在背包里、且过 {@code canEquip}（含点数校验）。
 * 临时筹码既不在背包、也不该被点数卡住，所以直接改 id 列表 ——
 * {@code setEquippedIds} 是唯一写入口，内部会重算常驻属性（{@code ChipEngine.onLoadoutChanged}）
 * 并同步客户端，所以临时筹码的属性加成会真的生效（如方块系筹码的攻击/护甲等）。</p>
 *
 * <h2>持久化</h2>
 *
 * <p>写在玩家 {@code persistentData}：{@code dice_game_queen_temp_chip}（id）、
 * {@code dice_game_queen_temp_until}（到期 gameTime）、{@code dice_game_queen_temp_bonus}（加的 bonus 数）。
 * 玩家下线再上线时，若已过期，由 {@link #onServerTick} 的惰性检查补卸（不在登录钩子里强依赖）。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class QueenTempChip {

    /** 空闲自停：没有临时筹码时连 tick 回调都直接 return（到期判定逻辑本身不变）。 */
    private static final com.besson.dice_game.util.TickGate GATE =
            new com.besson.dice_game.util.TickGate("queen-temp-chip");

    public static final String KEY_CHIP = "dice_game_queen_temp_chip";
    public static final String KEY_UNTIL = "dice_game_queen_temp_until";
    public static final String KEY_BONUS = "dice_game_queen_temp_bonus";

    private QueenTempChip() {
    }

    /**
     * 随机装一个方块体系筹码（不占点数，90s 后自动卸下）。
     *
     * <h2>重复开启语义（{@code 2026-11-17 修正}）</h2>
     *
     * <p>「星愿之力」等卡能让技能冷却立刻好，玩家可能在 90s 临时筹码<b>未到期</b>时再次开主动。
     * 此情形下按设计<b>只加牌、不加筹码</b>：保留旧的临时筹码继续跑完它的 90s，本方法直接返回
     * {@code null}（{@code onActive} 据此跳过装配，3 张随机卡照给）。</p>
     *
     * <p>需区分两种「已有临时筹码」：</p>
     * <ul>
     *   <li><b>未到期</b>（{@code until > 当前 gameTime} 且 {@code KEY_CHIP} 存在）→ 跳过，返回 {@code null}；</li>
     *   <li><b>已过期残留</b>（惰性清理还没来得及跑，{@code until <= 当前 gameTime}）→ 先清理旧残留，再装新的。</li>
     * </ul>
     *
     * @return 装配的筹码 id；未到期（只加牌）或没有可用方块筹码时返回 {@code null}
     */
    public static String equipRandomBlockChip(ServerPlayer player) {
        if (player == null) {
            return null;
        }
        var data = player.getPersistentData();
        long until = data.getLong(KEY_UNTIL);
        long now = player.level().getGameTime();

        // ★ 未到期：保留旧临时筹码继续跑完 90s，本次不加筹码（只加牌）。
        if (until > now && data.contains(KEY_CHIP)) {
            return null;
        }
        // ★ 已过期残留（惰性清理可能还没跑到）：先清掉再装新的。
        if (data.contains(KEY_CHIP)) {
            removeTempChip(player, "过期残留清理后重装");
        }

        String id = QueenSkillAdapter.pickRandomBlockChip(player);
        if (id == null) {
            return null;
        }
        ChipDef def = ChipDefs.byId(id);
        if (def == null) {
            return null;
        }
        int cost = def.cost();

        // ① 直接加进装配列表（绕过点数/体系校验——这是技能给的临时筹码）
        List<String> ids = ChipLoadout.equippedIds(player);
        if (!ids.contains(id)) {
            ids.add(id);
            ChipLoadout.setEquippedIds(player, ids);
        }
        // ② 抬升点数上限 cost，抵消它占用的点数 → 「不占点数」
        ChipLoadout.addBonus(player, cost);

        // ③ 记录到期信息（now 已在方法开头取过）
        until = now + (long) QueenSkillAdapter.TEMP_CHIP_SECONDS * 20L;
        player.getPersistentData().putString(KEY_CHIP, id);
        player.getPersistentData().putLong(KEY_UNTIL, until);
        player.getPersistentData().putInt(KEY_BONUS, cost);
        ChipLayerSync.push(player);
        // 有活来了：把到期检查闸门叫醒
        GATE.arm();

        DiceGameMod.LOGGER.info("[女王] {} 临时装配方块筹码 {}（cost={} 不占点数，到期 gameTime={}）",
                player.getName().getString(), id, cost, until);
        return id;
    }

    /** 判断指定筹码 id 当前是否为该玩家身上生效的女王临时筹码（禁止通用卸下将其变成永久物品）。 */
    public static boolean isTempChip(ServerPlayer player, String id) {
        if (player == null || id == null || id.isEmpty()) {
            return false;
        }
        String tempId = player.getPersistentData().getString(KEY_CHIP);
        return id.equals(tempId);
    }

    /**
     * 卸下当前临时筹码（若存在），并抵消当时抬升的点数上限。
     *
     * <p>幂等：没有临时筹码时什么都不做。</p>
     */
    public static void removeTempChip(ServerPlayer player, String why) {
        if (player == null) {
            return;
        }
        var data = player.getPersistentData();
        String id = data.getString(KEY_CHIP);
        if (id == null || id.isEmpty()) {
            return;
        }
        int bonusBack = Math.max(0, data.getInt(KEY_BONUS));

        // ① 从装配列表移除（用 setEquippedIds 触发属性重算 + 同步）
        List<String> ids = ChipLoadout.equippedIds(player);
        if (ids.remove(id)) {
            ChipLoadout.setEquippedIds(player, ids);
        }
        // ② 抵消抬升的点数上限
        if (bonusBack > 0) {
            ChipLoadout.addBonus(player, -bonusBack);
        }
        // ③ 清持久化
        data.remove(KEY_CHIP);
        data.remove(KEY_UNTIL);
        data.remove(KEY_BONUS);
        ChipLayerSync.push(player);

        DiceGameMod.LOGGER.info("[女王] {} 临时方块筹码 {} 已卸下（原因：{}，返还点数上限 {}）",
                player.getName().getString(), id, why, bonusBack);
    }

    /**
     * 每 tick 惰性检查：到期的临时筹码自动卸下。
     *
     * <p>不遍历全服玩家、不额外维护集合：只在 {@code ServerTickEvent.Post} 里
     * 遍历在线玩家并比对各有临时筹码者的到期时间。玩家数量很小（对局规模），开销可忽略；
     * 且没有临时筹码的玩家只读一次空 String（{@code getString}）即返回。</p>
     */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (GATE.asleep()) {
            return;
        }
        long now = event.getServer().overworld().getGameTime();
        boolean hasActive = false;
        for (ServerPlayer p : event.getServer().getPlayerList().getPlayers()) {
            String id = p.getPersistentData().getString(KEY_CHIP);
            if (id == null || id.isEmpty()) {
                continue;
            }
            long until = p.getPersistentData().getLong(KEY_UNTIL);
            if (now >= until) {
                removeTempChip(p, "90s 到期");
            } else {
                hasActive = true;
            }
        }
        GATE.finish(hasActive);
    }

    /** 登录时若身上已有未处理的临时筹码，把闸门叫醒，确保到期检查继续跑（避免闸门睡死漏卸）。 */
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer p
                && p.getPersistentData().contains(KEY_CHIP)) {
            GATE.arm();
        }
    }
}
