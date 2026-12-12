package com.besson.dice_game.affix;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.chip.layer.LayerStore;

import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * 玩家已装配筹码的词条汇总快照：
 * <ul>
 *   <li>幂等摘挂 5 枚原版属性修饰符（固定攻击、百分比攻击、护甲、移速、挖掘速度）；</li>
 *   <li>缓存全部模组数值供 {@code EffectCards}、{@code ChipCooldowns}、{@code LayerStore}、
 *       {@code AffixEvents} 与主动技能冷却热路径零分配读取；</li>
 *   <li>注意：百分比攻击使用 {@code ADD_MULTIPLIED_BASE}，严守铁律不占用醉意唯一的
 *       {@code ATTACK_DAMAGE + ADD_MULTIPLIED_TOTAL} 通道。</li>
 * </ul>
 */
public final class AffixSnapshot {

    /** 受击加疗愈层数统一冷却：15 秒 = 300 tick */
    public static final long HIT_HEAL_COOLDOWN_TICKS = 300L;

    /** 减伤与冷却缩减安全上限（防止词条叠加至 100% 免疫或归零） */
    private static final double MAX_CD_REDUCE_PCT = 0.80D;
    private static final double MAX_DMG_REDUCE_PCT = 0.75D;

    private static final ResourceLocation ID_ATK_FLAT =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "affix_atk_flat");
    private static final ResourceLocation ID_ATK_PCT =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "affix_atk_pct");
    private static final ResourceLocation ID_ARMOR_FLAT =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "affix_armor_flat");
    private static final ResourceLocation ID_MOVE_SPEED =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "affix_move_speed");
    private static final ResourceLocation ID_MINE_SPEED =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "affix_mine_speed");

    private record Stats(
            int chipCdReduceSec,
            double skillCdReducePct,
            double cardCdReducePct,
            int cardDmgBonus,
            double cardRangeBonus,
            int bountyFlat,
            int flatDmgReduce,
            double pctDmgReduce,
            int hitHealLayers,
            int arenaMarkLayers,
            int arenaBountyTicks,
            int chargeMaxBonus,
            int wuxingFireCount,
            int wuxingWaterCount,
            int wuxingMetalCount,
            int wuxingWoodCount,
            int wuxingEarthCount) {

        static final Stats ZERO = new Stats(
                0, 0.0D, 0.0D, 0, 0.0D, 0, 0, 0.0D, 0, 0, 0, 0,
                0, 0, 0, 0, 0);
    }

    private static final Map<UUID, Stats> CACHE = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> HIT_HEAL_LAST_TICK = new ConcurrentHashMap<>();

    private AffixSnapshot() {
    }

    /**
     * 按当前已装配筹码重建词条快照并幂等重挂原版属性修饰符。
     */
    public static void rebuild(ServerPlayer player) {
        if (player == null) {
            return;
        }
        int atkFlat = 0;
        double atkPct = 0.0D;
        int armorFlat = 0;
        double moveSpeedPct = 0.0D;
        double mineSpeedPct = 0.0D;

        int chipCdReduceSec = 0;
        double skillCdReducePct = 0.0D;
        double cardCdReducePct = 0.0D;
        int cardDmgBonus = 0;
        double cardRangeBonus = 0.0D;
        int bountyFlat = 0;
        int flatDmgReduce = 0;
        double pctDmgReduce = 0.0D;
        int hitHealLayers = 0;
        int arenaMarkLayers = 0;
        int arenaBountyTicks = 0;
        int chargeMaxBonus = 0;

        int wuxingFireCount = 0;
        int wuxingWaterCount = 0;
        int wuxingMetalCount = 0;
        int wuxingWoodCount = 0;
        int wuxingEarthCount = 0;

        List<AffixComponent> components = ChipLoadout.equippedComponents(player);
        if (components != null) {
            for (AffixComponent comp : components) {
                if (comp == null || comp.isEmpty()) {
                    continue;
                }
                boolean hasFire = false;
                boolean hasWater = false;
                boolean hasMetal = false;
                boolean hasWood = false;
                boolean hasEarth = false;
                for (AffixEntry entry : comp.entries()) {
                    AffixDef def = AffixRegistry.byId(entry.affixId());
                    if (def == null || def.target() != AffixDef.Target.CHIP) {
                        continue;
                    }
                    AffixTier tier = entry.tier();
                    float roll = entry.roll();
                    switch (def.id()) {
                        case "chip_cd_flat" -> chipCdReduceSec += def.evalInt(tier, roll);
                        case "chip_atk_flat" -> atkFlat += def.evalInt(tier, roll);
                        case "chip_move_speed" -> moveSpeedPct += def.eval(tier, roll);
                        case "chip_dmg_reduce_flat" -> flatDmgReduce += def.evalInt(tier, roll);
                        case "chip_mine_speed" -> mineSpeedPct += def.eval(tier, roll);
                        case "chip_skill_cd_pct" -> skillCdReducePct += def.eval(tier, roll);
                        case "chip_card_cd_pct" -> cardCdReducePct += def.eval(tier, roll);
                        case "chip_card_dmg_flat" -> cardDmgBonus += def.evalInt(tier, roll);
                        case "chip_card_range_flat" -> cardRangeBonus += def.eval(tier, roll);
                        case "chip_bounty_flat" -> bountyFlat += def.evalInt(tier, roll);
                        case "chip_hit_heal" -> hitHealLayers += def.evalInt(tier, roll);
                        case "chip_arena_mark" -> arenaMarkLayers += def.evalInt(tier, roll);
                        case "chip_arena_bounty" -> arenaBountyTicks = Math.max(arenaBountyTicks,
                                Math.max(1, def.evalInt(tier, roll)) * 20);
                        case "chip_charge_max" -> chargeMaxBonus += def.evalInt(tier, roll);
                        case "chip_atk_pct" -> atkPct += def.eval(tier, roll);
                        case "chip_armor_flat" -> armorFlat += def.evalInt(tier, roll);
                        case "chip_dmg_reduce_pct" -> pctDmgReduce += def.eval(tier, roll);
                        case AffixRegistry.WUXING_FIRE -> hasFire = true;
                        case AffixRegistry.WUXING_WATER -> hasWater = true;
                        case AffixRegistry.WUXING_METAL -> hasMetal = true;
                        case AffixRegistry.WUXING_WOOD -> hasWood = true;
                        case AffixRegistry.WUXING_EARTH -> hasEarth = true;
                        default -> { }
                    }
                }
                if (hasFire) {
                    wuxingFireCount++;
                }
                if (hasWater) {
                    wuxingWaterCount++;
                }
                if (hasMetal) {
                    wuxingMetalCount++;
                }
                if (hasWood) {
                    wuxingWoodCount++;
                }
                if (hasEarth) {
                    wuxingEarthCount++;
                }
            }
        }

        applyModifier(player, Attributes.ATTACK_DAMAGE, ID_ATK_FLAT, atkFlat, AttributeModifier.Operation.ADD_VALUE);
        applyModifier(player, Attributes.ATTACK_DAMAGE, ID_ATK_PCT, atkPct,
                AttributeModifier.Operation.ADD_MULTIPLIED_BASE);
        applyModifier(player, Attributes.ARMOR, ID_ARMOR_FLAT, armorFlat, AttributeModifier.Operation.ADD_VALUE);
        applyModifier(player, Attributes.MOVEMENT_SPEED, ID_MOVE_SPEED, moveSpeedPct,
                AttributeModifier.Operation.ADD_MULTIPLIED_BASE);
        applyModifier(player, Attributes.BLOCK_BREAK_SPEED, ID_MINE_SPEED, mineSpeedPct,
                AttributeModifier.Operation.ADD_MULTIPLIED_BASE);

        Stats stats = new Stats(
                chipCdReduceSec,
                Math.min(MAX_CD_REDUCE_PCT, skillCdReducePct),
                Math.min(MAX_CD_REDUCE_PCT, cardCdReducePct),
                cardDmgBonus,
                cardRangeBonus,
                bountyFlat,
                flatDmgReduce,
                Math.min(MAX_DMG_REDUCE_PCT, pctDmgReduce),
                hitHealLayers,
                arenaMarkLayers,
                arenaBountyTicks,
                chargeMaxBonus,
                wuxingFireCount,
                wuxingWaterCount,
                wuxingMetalCount,
                wuxingWoodCount,
                wuxingEarthCount);
        CACHE.put(player.getUUID(), stats);
        // 土生金 / 火克金或充能上限词条变动后，立刻把超限的充能截断到新上限
        LayerStore.clampChargeToCap(player);
    }

    private static void applyModifier(ServerPlayer player,
                                      Holder<Attribute> attribute,
                                      ResourceLocation id,
                                      double amount,
                                      AttributeModifier.Operation op) {
        AttributeInstance inst = player.getAttribute(attribute);
        if (inst == null) {
            return;
        }
        inst.removeModifier(id);
        if (Math.abs(amount) > 1.0E-6D) {
            inst.addPermanentModifier(new AttributeModifier(id, amount, op));
        }
    }

    private static Stats statsOf(ServerPlayer sp) {
        if (sp == null) {
            return Stats.ZERO;
        }
        Stats s = CACHE.get(sp.getUUID());
        if (s == null) {
            rebuild(sp);
            s = CACHE.getOrDefault(sp.getUUID(), Stats.ZERO);
        }
        return s;
    }

    public static int chipCooldownReduceSec(ServerPlayer sp) {
        return statsOf(sp).chipCdReduceSec();
    }

    /** 主动技能冷却缩减小数比例（如 0.08 表示 -8%）。 */
    public static double activeSkillCdReducePct(ServerPlayer sp) {
        return statsOf(sp).skillCdReducePct();
    }

    /** 效果牌冷却缩减小数比例（如 0.18 表示 -18%）。 */
    public static double effectCardCdReducePct(ServerPlayer sp) {
        return statsOf(sp).cardCdReducePct();
    }

    public static int effectCardDamageBonus(ServerPlayer sp) {
        return statsOf(sp).cardDmgBonus();
    }

    public static double effectCardRangeBonus(ServerPlayer sp) {
        return statsOf(sp).cardRangeBonus();
    }

    public static int bountyFlatBonus(ServerPlayer sp) {
        return statsOf(sp).bountyFlat();
    }

    public static int flatDamageReduction(ServerPlayer sp) {
        return statsOf(sp).flatDmgReduce();
    }

    /** 受到伤害百分比减伤小数比例（如 0.09 表示 -9%）。 */
    public static double pctDamageReduction(ServerPlayer sp) {
        return statsOf(sp).pctDmgReduce();
    }

    public static int hitHealLayers(ServerPlayer sp) {
        return statsOf(sp).hitHealLayers();
    }

    public static int arenaStartMarkLayers(ServerPlayer sp) {
        return statsOf(sp).arenaMarkLayers();
    }

    public static int arenaStartBountyTicks(ServerPlayer sp) {
        return statsOf(sp).arenaBountyTicks();
    }

    public static int chargeMaxBonus(ServerPlayer sp) {
        return statsOf(sp).chargeMaxBonus();
    }

    /** 已装配含火五行词条的筹码枚数。 */
    public static int wuxingFireCount(ServerPlayer sp) {
        return statsOf(sp).wuxingFireCount();
    }

    /** 已装配含水五行词条的筹码枚数。 */
    public static int wuxingWaterCount(ServerPlayer sp) {
        return statsOf(sp).wuxingWaterCount();
    }

    /** 已装配含金五行词条的筹码枚数。 */
    public static int wuxingMetalCount(ServerPlayer sp) {
        return statsOf(sp).wuxingMetalCount();
    }

    /** 已装配含木五行词条的筹码枚数。 */
    public static int wuxingWoodCount(ServerPlayer sp) {
        return statsOf(sp).wuxingWoodCount();
    }

    /** 已装配含土五行词条的筹码枚数。 */
    public static int wuxingEarthCount(ServerPlayer sp) {
        return statsOf(sp).wuxingEarthCount();
    }

    /**
     * 尝试触发受击加疗愈层数（内置 15s = 300 tick 统一冷却）；冷却中或无词条返回 0。
     */
    public static int tryTriggerHitHeal(ServerPlayer sp) {
        if (sp == null) {
            return 0;
        }
        int layers = hitHealLayers(sp);
        if (layers <= 0) {
            return 0;
        }
        long now = sp.level().getGameTime();
        UUID id = sp.getUUID();
        Long last = HIT_HEAL_LAST_TICK.get(id);
        if (last != null && now >= last && (now - last) < HIT_HEAL_COOLDOWN_TICKS) {
            return 0;
        }
        HIT_HEAL_LAST_TICK.put(id, now);
        return layers;
    }

    /** 清理离线玩家的快照与受击冷却记录。 */
    public static void clearPlayer(UUID id) {
        if (id == null) {
            return;
        }
        CACHE.remove(id);
        HIT_HEAL_LAST_TICK.remove(id);
    }

    /** 停服时清空全表，防止跨存档残留。 */
    public static void clearAll() {
        CACHE.clear();
        HIT_HEAL_LAST_TICK.clear();
    }
}
