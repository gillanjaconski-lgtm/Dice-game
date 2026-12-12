package com.besson.dice_game.card.effect;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.layer.ChipLayerSync;
import com.besson.dice_game.combat.ArenaBattles;
import com.besson.dice_game.combat.ArenaFreeze;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.combat.duel.DuelTag;
import com.besson.dice_game.data.role.YouthGirlSkillAdapter;
import com.besson.dice_game.entity.YouthMountEntity;
import com.besson.dice_game.net.NoticePayload;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 效果牌「呼啸摩托」（{@code howling_moto}）的效果实现（2026-11-18）。
 *
 * <h2>行为（用户 2026-11-18 定稿）</h2>
 * <ol>
 *   <li><b>已骑着摩托</b>（技能卡的 full 摩托 或 之前召唤的 lite 摩托）→ <b>不新召</b>，
 *       改为把现有坐骑剩余时长 +50s（{@link YouthMountEntity#extendLifetime(int)}，等量增加）。</li>
 *   <li><b>没骑</b> → 先清理该玩家可能仍处于下马保留期的旧摩托避免叠车，再召唤一只 lite 摩托
 *       （速度上限 1.0、无冲刺/跳跃/减伤、可进决斗、碰撞固定 3；+6 方块值上限归属青春少女被动，非青春少女无此加成），寿命 50s。</li>
 * </ol>
 *
 * <p>lite 寿命：{@code spawnFor(rider, true)} 内部已 {@code setLiteLifetime(50*20)}，
 * 这里不再重复设置（保持单一真源）。</p>
 */
public final class HowlingMotoEffect {

    /** 呼啸摩托坐骑持续 50s（= 1000 tick）。 */
    public static final int MOUNT_SECONDS = 50;

    private HowlingMotoEffect() {
    }

    /** 对自己使用：召唤 lite 摩托 50s；已骑着摩托则延长现有坐骑剩余时长 50s。返回 true = 已生效。 */
    public static boolean apply(ServerPlayer player) {
        if (player == null || player.isRemoved() || !player.isAlive()) {
            return false;
        }
        // M5：旁观模式拦截（不消耗卡牌）
        if (player.isSpectator()) {
            return false;
        }
        // M5：决斗中或星斗场冻结态拦截（不消耗卡牌，并提示玩家）
        if (ArenaBattles.get(player) != null
                || DuelTag.isDueling(player)
                || ArenaFreeze.isFrozen(player.getUUID())) {
            PacketDistributor.sendToPlayer(player, NoticePayload.key(
                    "notice.dice_game.howling_moto_blocked_duel", 0xFFFF7A7A));
            DiceGameMod.LOGGER.info("[呼啸摩托] {} 处于决斗/冻结状态，拦截使用",
                    player.getName().getString());
            return false;
        }
        // ① 已骑着坐骑（full 或 lite）→ 现有坐骑剩余时长 +50s，不新召。
        if (player.getVehicle() instanceof YouthMountEntity existing) {
            existing.extendLifetime(MOUNT_SECONDS * 20);
            if (!existing.isLite()) {
                RoleSkills.push(player);
            }
            PacketDistributor.sendToPlayer(player, NoticePayload.key(
                    "notice.dice_game.howling_moto", 0xFF7FD4FF, MOUNT_SECONDS));
            DiceGameMod.LOGGER.info("[呼啸摩托] {} 已骑乘，延长坐骑剩余时长 +{}s（lite={}）",
                    player.getName().getString(), MOUNT_SECONDS, existing.isLite());
            return true;
        }
        // ② 没骑 → M4：先销毁该玩家下马 5s 保留期内的旧车，防止叠出多辆摩托；再召唤 lite 摩托 50s。
        YouthGirlSkillAdapter.dismissOwnedMounts(player);
        YouthMountEntity mount = YouthMountEntity.spawnFor(player, true);
        if (mount == null) {
            return false;
        }
        player.getPersistentData().putString(
                YouthGirlSkillAdapter.KEY_MOUNT_UUID, mount.getUUID().toString());
        // 决策 2：骑上呼啸摩托后同步层数上限，青春少女被动 +6 方块值上限立即在 HUD 生效
        ChipLayerSync.push(player);
        DiceGameMod.LOGGER.info("[呼啸摩托] {} 召唤 lite 摩托 50s（实体 {}）",
                player.getName().getString(), mount.getUUID());
        return true;
    }
}
