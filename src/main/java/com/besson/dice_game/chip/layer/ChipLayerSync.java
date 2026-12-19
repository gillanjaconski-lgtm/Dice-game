package com.besson.dice_game.chip.layer;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ChipCounters;
import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.net.ChipLayerPayload;

import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 层数 + 印记同步：把 {@link LayerStore} 的当前值与 {@code ChipSeals} 的印记推给客户端
 * HUD（协议 v23 起，v38 加入印记）。
 *
 * <p>调用点收敛在「层数 / 印记真的变了」的地方：{@link LayerStore#set}（所有增量写入口）、
 * {@link LayerStore#takeGrantRandom}（基础段被偷）、筹码装配变更、登录/重生，
 * 以及潮涌引擎的发印记（{@code ChipAbilities} 的 {@code tech_surge}）与
 * 消耗印记（{@code EffectCards.commitUse}）。不进 tick —— 没有变化就一个包都不发。</p>
 */
public final class ChipLayerSync {

    private ChipLayerSync() {
    }

    public static void push(ServerPlayer player) {
        if (player == null) {
            return;
        }
        // 发电跑轮的条件移速依赖「电量层数」：层数一变就要重挂属性修正器。
        // 挂在这里而不是 LayerStore#set，是因为 push 本来就是「层数真的变了」的唯一汇聚点
        // （set / takeGrantRandom / 装配变更 / 登录重生 都会走到这里），
        // 而 refreshTechWheel 是幂等的（先移除固定 id 再按需重挂），重复调用无副作用。
        com.besson.dice_game.chip.ability.ChipPassives.refreshTechWheel(player);
        // 手摇发电机的条件攻击力（电量 > 7 时 +2）同理：2026-11-17 从 S4B_ATTACK 的
        // ctx.addAttack(2) 改成原版 ATTACK_DAMAGE 修饰符，也要跟着层数重挂。
        com.besson.dice_game.chip.ability.ChipPassives.refreshTechCrank(player);
        try {
            int playerAtk = Math.max(1, (int) Math.ceil(readAttr(player, Attributes.ATTACK_DAMAGE, 1.0D)));
            int playerDef = Math.max(0, (int) Math.ceil(readAttr(player, Attributes.ARMOR, 0.0D)));
            int playerHp = Math.max(1, (int) Math.ceil(readAttr(player, Attributes.MAX_HEALTH, 20.0D)));
            PacketDistributor.sendToPlayer(player, new ChipLayerPayload(
                    LayerStore.get(player, LayerKind.HEAL),
                    LayerStore.get(player, LayerKind.BOUNTY),
                    LayerStore.get(player, LayerKind.CHARGE),
                    LayerStore.get(player, LayerKind.BLOCK),
                    Math.max(0, LayerStore.cap(player, LayerKind.BLOCK)),
                    // ★ 2026-12-04：反击层数（Counters）一起下发，HUD 用 stat_counter.png 显示。
                    com.besson.dice_game.data.Counters.get(player),
                    // 印记（v38）：语义名 → 层数，只含 > 0 的键。
                    // 跟层数同一个包发，客户端拿到的永远是「同一时刻的完整快照」。
                    //
                    // 2026-11-17 role_04 吸血鬼：改为走 SealDef.snapshot —— 它会按
                    // 每个印记的 SealDef.store 分别去 ChipSeals（玩家身上）/ RoleSeals
                    // （技能卡上）读值再合并。改这一行之前，技能卡印记（RoleSeals）
                    // 从来没被下发过，HUD 只画得出筹码印记。
                    com.besson.dice_game.seal.SealDef.snapshot(player),
                    com.besson.dice_game.event.EventStatus.hasDoubleDice(player)
                            || com.besson.dice_game.tile.DiceMods.isHurryPending(player),
                    playerAtk,
                    playerDef,
                    playerHp,
                    ChipLoadout.equippedIds(player).contains(ChipCounters.PLATE_ID)
                            ? ChipCounters.plateProgress(player) : -1));
        } catch (Exception e) {
            DiceGameMod.LOGGER.warn("[筹码] 层数同步失败：{}", e.toString());
        }
    }

    private static double readAttr(ServerPlayer player, Holder<Attribute> attr, double fallback) {
        if (player == null || attr == null) {
            return fallback;
        }
        AttributeInstance inst = player.getAttribute(attr);
        return inst != null ? inst.getValue() : fallback;
    }
}
