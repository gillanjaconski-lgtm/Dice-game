package com.besson.dice_game.chip.ability;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * 只在这一场决斗里有效的临时属性。
 *
 * <p>「九全大补丸 +等于疗愈层数的攻击」「破损金币袋 +金币×30% 攻击」这类效果
 * 必须在 {@code ArenaStats.capture()} 之前进属性，否则快照读不到；
 * 所以用**transient 修正器**（不进 NBT、不掉线残留），战斗结束由
 * {@link #clear(ServerPlayer)} 统一摘掉。</p>
 */
public final class ChipBattleBuffs {

    private static final ResourceLocation ID_BATTLE_ATTACK =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "chip_battle_attack");

    private ChipBattleBuffs() {
    }

    /** 设本场临时攻击加成（重复调用是幂等的） */
    public static void setBattleAttack(ServerPlayer player, double amount) {
        AttributeInstance inst = player.getAttribute(Attributes.ATTACK_DAMAGE);
        if (inst == null) {
            return;
        }
        inst.removeModifier(ID_BATTLE_ATTACK);
        if (Math.abs(amount) > 1.0E-6D) {
            inst.addTransientModifier(
                    new AttributeModifier(ID_BATTLE_ATTACK, amount, AttributeModifier.Operation.ADD_VALUE));
        }
    }

    public static int battleAttack(ServerPlayer player) {
        AttributeInstance inst = player.getAttribute(Attributes.ATTACK_DAMAGE);
        if (inst == null) {
            return 0;
        }
        AttributeModifier mod = inst.getModifier(ID_BATTLE_ATTACK);
        return mod == null ? 0 : (int) Math.round(mod.amount());
    }

    /** 战斗结束 / 退出决斗 / 掉线都要清 */
    public static void clear(ServerPlayer player) {
        AttributeInstance inst = player.getAttribute(Attributes.ATTACK_DAMAGE);
        if (inst != null) {
            inst.removeModifier(ID_BATTLE_ATTACK);
        }
    }

    /** 十全大补丸的常驻加成（决斗内外都生效，所以不随战斗结束清除） */
    private static final ResourceLocation ID_TONIC_TEN =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "chip_tonic_ten");

    /**
     * 刷新「十全大补丸」的常驻攻击加成：装备时按当前疗愈层数挂上，卸下/层数变化时重算。
     *
     * <p>决斗内数值固定靠的是「进场快照」——这条加成在 capture 之前就已经在属性上，
     * 所以和九全的临时加成会一起进快照，两者同时装备就是两倍疗愈层数。</p>
     */
    public static void refreshTonicTen(net.minecraft.server.level.ServerPlayer player) {
        AttributeInstance inst = player.getAttribute(Attributes.ATTACK_DAMAGE);
        if (inst == null) {
            return;
        }
        inst.removeModifier(ID_TONIC_TEN);
        if (!com.besson.dice_game.chip.ChipLoadout.equippedIds(player).contains("heal_tonic_ten")) {
            return;
        }
        int layers = com.besson.dice_game.chip.layer.LayerStore.get(
                player, com.besson.dice_game.chip.layer.LayerKind.HEAL);
        if (layers > 0) {
            inst.addTransientModifier(
                    new AttributeModifier(ID_TONIC_TEN, layers, AttributeModifier.Operation.ADD_VALUE));
        }
    }
}
