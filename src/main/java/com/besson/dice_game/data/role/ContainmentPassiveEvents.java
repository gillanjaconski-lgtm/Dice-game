package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.duel.ArenaEndEvent;
import com.besson.dice_game.combat.duel.ArenaPreStartEvent;
import com.besson.dice_game.data.RoleState;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

/**
 * role_29 收容生物 · 被动 / 随机属性的属性与事件接线（2026-11-19，从零实装）。
 *
 * <h2>文案（{@code 角色升级文案.txt} 收容生物段 + lang role_29）</h2>
 * <pre>
 * 主动：立刻将被动效果的属性变为最大值。
 * 被动：攻击力+1，护甲值+2。每次进入星斗场都会随机一次属性：攻击力±2，护甲值±2。
 * 潜能突破：骰点为1时获得一层印记，上限1。第一轮骰点为6时，将目标防御属性强制为0。
 *          开启主动技能时立刻获得一层印记。
 * 印记：该角色专属，持有时星斗场中作为攻方时第一轮骰点必为6，之后层数-1。
 * </pre>
 *
 * <h2>本类负责什么</h2>
 *
 * <ol>
 *   <li><b>被动基础</b>「攻+1 / 护甲+2」：常驻属性修饰符（ADD_VALUE），
 *       由 {@link #refresh} 挂到 {@code ATTACK_DAMAGE} / {@code ARMOR}，卸卡由 {@link #clear} 摘掉。
 *       挂/摘时机照抄 {@link JiaolongPassiveEvents}：装卡 / 登录 / 重生 / 升级 / 突破 →
 *       {@code RoleBonuses#refresh} 末尾转调 {@link #refresh}；卸卡 → {@code RoleBonuses#clear} 末尾转调 {@link #clear}。</li>
 *   <li><b>随机 ±2</b>「每次进入星斗场随机一次」：进决斗的唯一汇聚点 {@link ArenaStartEvent}
 *       里摇一次，写进玩家 persistentData（{@link #KEY_ATK_OFF} / {@link #KEY_ARMOR_OFF}）。
 *       <b>绝不在 ArenaStartEvent 里挂属性修饰符</b> —— {@code ArenaStats.capture} 在事件之前执行，
 *       此时挂属性本场快照读不到（参照 {@link QueenPassiveEvents} / {@link AnonymousDetectivePassiveEvents}
 *       的 persistentData 定格范式）。读取点见 {@link #randomAtkOffset} / {@link #randomArmorOffset}，
 *       由 {@code ArenaBattle#applyChipBuffs} 累进面板攻防。决斗结束（{@link ArenaEndEvent}）清键。</li>
 * </ol>
 *
 * <h2>主动「属性拉满」怎么实现</h2>
 *
 * <p>「立刻将被动效果的属性变为最大值」= 把随机偏移直接定格为最大值（攻 +2、护甲 +2），
 * 由 {@link ContainmentSkillAdapter#onActive} 调 {@link #maxOut} 写入同样的两个键。
 * 决斗中（computeDamage 读到 +2/+2），或决斗外在面板/下次决斗读到的都是拉满值；
 * 下一次进入星斗场 {@link #onArenaStart} 重新随机时再被覆盖成新的随机值（符合「每次进入随机一次」）。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ContainmentPassiveEvents {

    /** role_29 收容生物在 {@code RoleCards} 里的编号（<b>1 起算</b>）。 */
    public static final int ROLE_CONTAINMENT = 29;

    /** 玩家 NBT：本次的随机攻击力偏移（-2..+2）。computeDamage 实时读。 */
    public static final String KEY_ATK_OFF = "dice_game_contain_atk";

    /** 玩家 NBT：本次的随机护甲值偏移（-2..+2）。computeDamage 实时读。 */
    public static final String KEY_ARMOR_OFF = "dice_game_contain_armor";

    /** 随机偏移的一半幅度：攻 / 甲各在 [-2, +2]（含端点）内均匀随机。 */
    public static final int RANDOM_RANGE = 2;

    /** 「属性拉满」的目标值：随机偏移的最大值（攻 +2、护甲 +2）。 */
    public static final int MAX_OFFSET = 2;

    /** 被动基础：攻击力 +1（常驻 ADD_VALUE）。 */
    public static final double PASSIVE_ATK = 1.0D;

    /** 被动基础：护甲值 +2（常驻 ADD_VALUE）。 */
    public static final double PASSIVE_ARMOR = 2.0D;

    private static final ResourceLocation ID_ATK =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "contain_passive_attack");
    private static final ResourceLocation ID_ARMOR =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "contain_passive_armor");

    private ContainmentPassiveEvents() {
    }

    // ------------------------------------------------------------------
    // 被动基础（攻 +1 / 护甲 +2，常驻属性修饰符）
    // ------------------------------------------------------------------

    /**
     * 按当前卡状态重算被动基础修饰符（幂等，先摘后挂）。
     *
     * <p>非收容生物只摘不挂；收容生物挂 {@code ATTACK_DAMAGE +1}、{@code ARMOR +2}。</p>
     */
    public static void refresh(ServerPlayer player) {
        if (player == null || player.isRemoved()) {
            return;
        }
        AttributeInstance atk = player.getAttribute(Attributes.ATTACK_DAMAGE);
        AttributeInstance armor = player.getAttribute(Attributes.ARMOR);
        if (atk != null) {
            atk.removeModifier(ID_ATK);
        }
        if (armor != null) {
            armor.removeModifier(ID_ARMOR);
        }
        if (!isContainment(player)) {
            return;
        }
        if (atk != null) {
            atk.addPermanentModifier(new AttributeModifier(ID_ATK, PASSIVE_ATK,
                    AttributeModifier.Operation.ADD_VALUE));
        }
        if (armor != null) {
            armor.addPermanentModifier(new AttributeModifier(ID_ARMOR, PASSIVE_ARMOR,
                    AttributeModifier.Operation.ADD_VALUE));
        }
    }

    /** 摘掉被动基础修饰符（卸卡时调）。 */
    public static void clear(ServerPlayer player) {
        if (player == null) {
            return;
        }
        AttributeInstance atk = player.getAttribute(Attributes.ATTACK_DAMAGE);
        if (atk != null) {
            atk.removeModifier(ID_ATK);
        }
        AttributeInstance armor = player.getAttribute(Attributes.ARMOR);
        if (armor != null) {
            armor.removeModifier(ID_ARMOR);
        }
    }

    // ------------------------------------------------------------------
    // 随机 ±2：进入星斗场摇一次 → persistentData 定格 → computeDamage 读
    // ------------------------------------------------------------------

    /**
     * 进入决斗：若发起方 / 守方是收容生物，摇一次攻 / 甲偏移（各 [-2,+2]）写进 NBT。
     *
     * <p>攻守双方都处理（收容生物作为攻方或守方都吃自身随机属性）。</p>
     */
    @SubscribeEvent
    public static void onArenaPreStart(ArenaPreStartEvent event) {
        rollFor(event.player());
        if (event.target() instanceof ServerPlayer tp) {
            rollFor(tp);
        }
    }

    /** 给一个进入决斗的玩家（若其是收容生物）摇一次随机偏移并定格。 */
    private static void rollFor(ServerPlayer sp) {
        if (sp == null || !isContainment(sp)) {
            return;
        }
        int atkOff = sp.getRandom().nextInt(RANDOM_RANGE * 2 + 1) - RANDOM_RANGE;   // [-2, 2]
        int armorOff = sp.getRandom().nextInt(RANDOM_RANGE * 2 + 1) - RANDOM_RANGE; // [-2, 2]
        sp.getPersistentData().putInt(KEY_ATK_OFF, atkOff);
        sp.getPersistentData().putInt(KEY_ARMOR_OFF, armorOff);
        DiceGameMod.LOGGER.info("[收容生物] {} 进入决斗：随机属性 攻{}{} 护甲{}{}",
                sp.getName().getString(),
                atkOff >= 0 ? "+" : "", atkOff, armorOff >= 0 ? "+" : "", armorOff);
    }

    /** 主动「属性拉满」：把随机偏移定格为最大值（攻 +2、护甲 +2）。 */
    public static void maxOut(ServerPlayer player) {
        if (player == null) {
            return;
        }
        player.getPersistentData().putInt(KEY_ATK_OFF, MAX_OFFSET);
        player.getPersistentData().putInt(KEY_ARMOR_OFF, MAX_OFFSET);
    }

    /**
     * 本场决斗的随机攻击力偏移（读取点：{@code ArenaBattle#applyChipBuffs}）。
     *
     * <p>只认「本人是收容生物」，防别的卡复制带上该键时泄露加成。</p>
     */
    public static int randomAtkOffset(ServerPlayer player) {
        if (!isContainment(player)) {
            return 0;
        }
        return player.getPersistentData().getInt(KEY_ATK_OFF);
    }

    /** 本场决斗的随机护甲值偏移（读取点同上，累进守方面板防御）。 */
    public static int randomArmorOffset(ServerPlayer player) {
        if (!isContainment(player)) {
            return 0;
        }
        return player.getPersistentData().getInt(KEY_ARMOR_OFF);
    }

    /** 决斗结束：清随机偏移键（只在本场有效，下一场进场重新摇）。 */
    @SubscribeEvent
    public static void onArenaEnd(ArenaEndEvent event) {
        clearFor(event.player());
        if (event.target() instanceof ServerPlayer tp) {
            clearFor(tp);
        }
    }

    private static void clearFor(ServerPlayer sp) {
        if (sp == null) {
            return;
        }
        sp.getPersistentData().remove(KEY_ATK_OFF);
        sp.getPersistentData().remove(KEY_ARMOR_OFF);
    }

    /** 这个玩家当前装备的是不是收容生物（role_29）的技能卡。 */
    public static boolean isContainment(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_CONTAINMENT;
    }
}
