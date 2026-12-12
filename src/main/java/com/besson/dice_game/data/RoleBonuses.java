package com.besson.dice_game.data;

import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.CardDef;
import com.besson.dice_game.config.Skills;

/**
 * 技能卡等级带来的属性加成（§135）。
 *
 * <p>四定位模板里 1–6 级会给「攻击力 / 护甲 / 移动速度 / 生命上限」，
 * 这里把它们做成**固定 id 的属性修正器**：每次刷新先按 id 移除再按当前等级重挂，
 * 所以重复调用是幂等的，不会叠加。</p>
 *
 * <p>调用点：登录、重生、绑定技能卡、升级、突破。其它地方不需要每 tick 维护。</p>
 *
 * <p><b>2026-11-17 追加</b>：修女（role_02）被动「生命为满时攻击力 +4」也是属性修饰符，
 * 但它是<b>条件型</b>的（依赖当前血量），所以不塞进上面这张静态表，
 * 而是在本方法末尾转调 {@code NunPassiveAttribute#refresh}。
 * 本方法正好是「角色状态变了」的唯一汇合点（装备 / 卸下 / 升级 / 突破 / 登录 / 重生
 * 全部经由 {@code RoleState} 走到这里），所以挂在它后面能覆盖所有入口，
 * 不必在每个 payload 里各调一次。</p>
 *
 * <p><b>2026-11-17 二次追加</b>：吸血鬼（role_04）被动「自身血量低于 50% 时，攻击力 +30%」
 * 同样搬进条件型属性修饰符（{@code HalfHpAttribute}），也在本方法末尾刷新。
 * 两条条件型修饰符（满血 / 半血）由各自的类管理，本类只负责「角色状态变了就通知一声」。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class RoleBonuses {

    private static final ResourceLocation ID_ATTACK =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "skill_attack");
    private static final ResourceLocation ID_ARMOR =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "skill_armor");
    private static final ResourceLocation ID_SPEED =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "skill_speed");
    private static final ResourceLocation ID_HEALTH =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "skill_health");

    /**
     * role_07 垃圾桶「废品回收」满层累积的<b>永久伤害 +1</b>（每满 3 层 +1）。
     *
     * <p>用户口径（2026-11-17）：「永久 +1 是直接加到玩家的伤害，但叠层数据保存在技能卡，
     * 层数加攻跟着技能卡走。」→ 数值存 {@link RoleSeals#KEY_TRASH_DMG}（跟着卡走），
     * 但实际生效是加到 <b>ATTACK_DAMAGE 属性</b>（原版伤害，非仅星斗伤害）。</p>
     *
     * <p>常驻修饰符：卸卡时 {@link #clear} 摘掉（跟着卡走），层数变化时 {@link #refresh} 重挂。</p>
     */
    private static final ResourceLocation ID_TRASH_ATTACK =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "trash_attack_bonus");

    /**
     * role_07 垃圾桶 · 潜能：每 2 次主动技能击杀「攻击力永久 +1%」的累计百分比。
     *
     * <p>数值存技能卡（{@link com.besson.dice_game.data.role.TrashCanSkillAdapter#KEY_TRASH_ATK_PCT}，
     * 跟着卡走），实际生效挂 {@code ATTACK_DAMAGE} 的
     * {@link AttributeModifier.Operation#ADD_MULTIPLIED_TOTAL} 百分比修饰符（与蛟龙潜能 +1%/层同口径）。
     * 非垃圾桶恒 0，apply 先摘后挂，幂等。</p>
     */
    private static final ResourceLocation ID_TRASH_ATTACK_PCT =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "trash_attack_percent_bonus");

    /**
     * role_13 太刀侍卫「被动层数攻击加成」（每层 +1，满 3 层再 +2；潜能后层数无上限）。
     *
     * <p>文案「每层使攻击力+1，3层时额外增加2攻击力（数据记在技能卡）」→ 层数存技能卡
     * （{@link com.besson.dice_game.data.RoleSeals#KEY_TACHI_LAYERS}），
     * 实际生效挂到 {@code ATTACK_DAMAGE} 属性（原版攻击力，与垃圾桶「永久 +1」同口径）。
     * 非太刀恒 0（{@code TachiGuardSkillAdapter#attackBonus} 内部判角色）。</p>
     */
    private static final ResourceLocation ID_TACHI_ATTACK =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "tachi_attack_bonus");

    /**
     * role_15 清扫机器人 · 潜能：每跑 130 米「攻击力和护甲交替永久 +1」的累计值。
     *
     * <p>文案 {@code 角色升级文案.txt:156}「每跑130米，攻击力和护甲交替永久+1（数据记录到技能卡）」。
     * 累计攻击增量存 {@link com.besson.dice_game.data.RoleSeals#KEY_SWEEP_ATK}，
     * 累计护甲增量存 {@link com.besson.dice_game.data.RoleSeals#KEY_SWEEP_ARMOR}（都跟随技能卡）。
     * 实际生效：攻击挂 {@code ATTACK_DAMAGE}、护甲挂 {@code ARMOR}。非清扫机器人恒 0。</p>
     */
    private static final ResourceLocation ID_SWEEP_ATTACK =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "sweeper_attack_bonus");
    private static final ResourceLocation ID_SWEEP_ARMOR =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "sweeper_armor_bonus");

    /**
     * role_16 黑市掌权人 · 被动：每 6 层赏金 攻 +1 / 甲 +1。
     *
     * <p>文案「自身每有6赏金层数，攻击力+1，护甲值+1」。赏金层数用 {@code LayerStore.BOUNTY}，
     * 加成 = floor(赏金 / 6)，挂到 {@code ATTACK_DAMAGE} / {@code ARMOR}。非黑市掌权人恒 0。</p>
     */
    private static final ResourceLocation ID_BM_ATTACK =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "black_market_attack_bonus");
    private static final ResourceLocation ID_BM_ARMOR =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "black_market_armor_bonus");

    private RoleBonuses() {
    }

    /**
     * 计算星斗场战斗牌对指定玩家的实际能量消耗（双端统一入口）。
     *
     * <p>role_13 太刀侍卫被动：居合斩（{@code dice_game:attack_extreme}）耗能 -1（4 → 3，下限 0）；
     * 其余角色与卡牌保持 {@code card.cost()} 不变。</p>
     */
    public static int battleCardCost(Player player, CardDef card) {
        if (card == null) {
            return 0;
        }
        int base = Math.max(0, card.cost());
        if (card.isBuiltin("attack_extreme")
                && equippedRoleIndex(player) == RoleSeals.ROLE_TACHI_GUARD) {
            return Math.max(0, base - 1);
        }
        return base;
    }

    private static int equippedRoleIndex(Player player) {
        if (player instanceof ServerPlayer sp) {
            return RoleState.roleIndex(sp);
        }
        if (net.neoforged.fml.loading.FMLEnvironment.dist == net.neoforged.api.distmarker.Dist.CLIENT
                && (player == null || player.level().isClientSide)) {
            return ClientRole.equippedRoleIndex();
        }
        return 0;
    }

    /** 客户端同步状态桥接：仅在客户端分派时加载，避免专用服务端触碰客户端类。 */
    private static final class ClientRole {
        private static int equippedRoleIndex() {
            return com.besson.dice_game.client.chip.ChipClientState.equipped()
                    ? com.besson.dice_game.client.chip.ChipClientState.roleId
                    : 0;
        }
    }

    /** 按当前技能卡与等级重算加成（幂等） */
    public static void refresh(ServerPlayer player) {
        int role = RoleState.roleIndex(player);
        int level = RoleState.level(player);
        if (role < 1) {
            clear(player);
            return;
        }
        Skills.ensureLoaded();
        Skills.Totals t = Skills.totals(RoleCards.name(role - 1), Skills.kindOf(role), level);
        apply(player, Attributes.ATTACK_DAMAGE, ID_ATTACK, t.attack());
        apply(player, Attributes.ARMOR, ID_ARMOR, t.armor());
        apply(player, Attributes.MOVEMENT_SPEED, ID_SPEED, t.moveSpeed());
        apply(player, Attributes.MAX_HEALTH, ID_HEALTH, t.maxHealth());
        // role_07 垃圾桶：废品回收满层累积的永久伤害 +1（常驻，跟着技能卡走）。
        // 非垃圾桶恒 0（permanentDamageBonus 内部判角色），apply 会先摘后挂，幂等。
        apply(player, Attributes.ATTACK_DAMAGE, ID_TRASH_ATTACK,
                com.besson.dice_game.data.role.TrashCanSkillAdapter.permanentDamageBonus(player));
        // role_07 垃圾桶 · 潜能：每 2 次主动技能击杀「攻击力永久 +1%」（百分比修饰符）。
        applyPercent(player, Attributes.ATTACK_DAMAGE, ID_TRASH_ATTACK_PCT,
                com.besson.dice_game.data.role.TrashCanSkillAdapter.permanentAttackPercentBonus(player));
        // role_13 太刀侍卫：被动层数攻击加成（每层 +1，满 3 层再 +2；潜能后无上限）。
        // 层数存技能卡，生效挂 ATTACK_DAMAGE。非太刀恒 0，apply 先摘后挂，幂等。
        apply(player, Attributes.ATTACK_DAMAGE, ID_TACHI_ATTACK,
                com.besson.dice_game.data.role.TachiGuardSkillAdapter.attackBonus(player));
        // role_15 清扫机器人：潜能「每跑 130 米交替 +1」的累计攻 / 甲（常驻，跟着技能卡走）。
        // 非清扫机器人恒 0，apply 先摘后挂，幂等。
        apply(player, Attributes.ATTACK_DAMAGE, ID_SWEEP_ATTACK,
                com.besson.dice_game.data.role.SweeperSkillAdapter.permanentAttackBonus(player));
        apply(player, Attributes.ARMOR, ID_SWEEP_ARMOR,
                com.besson.dice_game.data.role.SweeperSkillAdapter.permanentArmorBonus(player));
        // role_16 黑市掌权人：每 6 层赏金 攻 +1 / 甲 +1（读技能卡 RoleSeals.KEY_BM_BOUNTY，非黑市恒 0）。
        apply(player, Attributes.ATTACK_DAMAGE, ID_BM_ATTACK,
                com.besson.dice_game.data.role.BlackMarketBossAdapter.bountyAttackBonus(player));
        apply(player, Attributes.ARMOR, ID_BM_ARMOR,
                com.besson.dice_game.data.role.BlackMarketBossAdapter.bountyArmorBonus(player));
        if (player.getHealth() > player.getMaxHealth()) {
            player.setHealth(player.getMaxHealth());
        }
        // 修女被动（满血时 ATTACK_DAMAGE +4）是条件型修饰符，跟角色状态一起重算。
        // 放在最后：此时角色卡已经换好、血量也已经钳到上限，判定读到的是新状态。
        com.besson.dice_game.data.role.NunPassiveAttribute.refresh(player);
        // 吸血鬼被动（血量 < 50% 时攻击力 ×1.3）同样是条件型修饰符。
        // 与修女同处刷新：装备 / 卸下 / 升级 / 突破都会走到本方法，
        // 卸掉吸血鬼卡时 HalfHpAttribute 会连自己的 ×1.3 一起摘掉。
        com.besson.dice_game.combat.HalfHpAttribute.refresh(player);
        // role_08 好吃熊猫：被动「每次用美食牌生命上限 +2」的累积值（存技能卡）挂到 MAX_HEALTH。
        // 与等级加成的 skill_health 是两条独立修饰符，叠加生效；非熊猫累积值恒 0 → 只摘不挂。
        com.besson.dice_game.data.role.PandaHealth.refresh(player);
        // role_18 网络骇客：装备/刷新时若装的是 role_18 则挂上 90s 未受伤倒计时（幂等，重复调用无副作用）。
        com.besson.dice_game.data.role.NetHackerPassive.arm(player);
        // role_20 机械师：装备/刷新时若装的是 role_20 则挂上 90s 快捷栏随机卡倒计时（幂等）。
        com.besson.dice_game.data.role.MechanicPassiveEvents.arm(player);
        // role_24 蛟龙：被动「蓄势≥10 层 +4 攻」/ 潜能「每层 +1% 攻」两条 ATTACK_DAMAGE 修饰符。
        // 装卡 / 登录 / 重生 / 升级 / 突破都会走到这里 → 按当前蓄势重算（非蛟龙只摘不挂，幂等）。
        com.besson.dice_game.data.role.JiaolongPassiveEvents.refresh(player);
        // role_29 收容生物：被动基础「攻+1 / 护甲+2」属性修饰符（随机 ±2 走 persistentData 定格，
        // 不进这里）。非收容生物只摘不挂（幂等）。
        com.besson.dice_game.data.role.ContainmentPassiveEvents.refresh(player);
        // 醉意只在原版攻击属性聚合一次；所有装备和玩家生命周期复用本入口。
        com.besson.dice_game.data.role.KoiPassiveEvents.refresh(player);
    }

    private static void apply(ServerPlayer player, Holder<Attribute> attr, ResourceLocation id, double amount) {
        AttributeInstance inst = player.getAttribute(attr);
        if (inst == null) {
            return;
        }
        inst.removeModifier(id);
        if (Math.abs(amount) > 1.0E-6D) {
            inst.addPermanentModifier(new AttributeModifier(id, amount, AttributeModifier.Operation.ADD_VALUE));
        }
    }

    /** 挂一条百分比（{@code ADD_MULTIPLIED_TOTAL}）属性修饰符：先按 id 摘再挂，幂等。 */
    private static void applyPercent(ServerPlayer player, Holder<Attribute> attr, ResourceLocation id, double percent) {
        AttributeInstance inst = player.getAttribute(attr);
        if (inst == null) {
            return;
        }
        inst.removeModifier(id);
        if (Math.abs(percent) > 1.0E-6D) {
            inst.addPermanentModifier(new AttributeModifier(
                    id, percent, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
    }

    /** 清掉全部加成（卸下/未绑定技能卡时） */
    public static void clear(ServerPlayer player) {
        apply(player, Attributes.ATTACK_DAMAGE, ID_ATTACK, 0.0D);
        apply(player, Attributes.ARMOR, ID_ARMOR, 0.0D);
        apply(player, Attributes.MOVEMENT_SPEED, ID_SPEED, 0.0D);
        apply(player, Attributes.MAX_HEALTH, ID_HEALTH, 0.0D);
        // role_07 垃圾桶：卸卡摘掉永久伤害 +1（跟着技能卡走）。
        apply(player, Attributes.ATTACK_DAMAGE, ID_TRASH_ATTACK, 0.0D);
        // role_07 垃圾桶：卸卡摘掉潜能「攻击力永久 +1%」百分比修饰符（跟着技能卡走）。
        applyPercent(player, Attributes.ATTACK_DAMAGE, ID_TRASH_ATTACK_PCT, 0.0D);
        // role_13 太刀侍卫：卸卡摘掉层数攻击加成（跟着技能卡走）。
        apply(player, Attributes.ATTACK_DAMAGE, ID_TACHI_ATTACK, 0.0D);
        // role_15 清扫机器人：卸卡摘掉潜能累计的攻 / 甲加成（跟着技能卡走）。
        apply(player, Attributes.ATTACK_DAMAGE, ID_SWEEP_ATTACK, 0.0D);
        apply(player, Attributes.ARMOR, ID_SWEEP_ARMOR, 0.0D);
        // role_16 黑市掌权人：卸卡摘掉赏金加攻 / 甲。
        apply(player, Attributes.ATTACK_DAMAGE, ID_BM_ATTACK, 0.0D);
        apply(player, Attributes.ARMOR, ID_BM_ARMOR, 0.0D);
        if (player.getHealth() > player.getMaxHealth()) {
            player.setHealth(player.getMaxHealth());
        }
        // 卸下技能卡：修女被动的 +4 也必须一起摘掉（角色卡没了，条件不再成立）
        com.besson.dice_game.data.role.NunPassiveAttribute.clear(player);
        // 吸血鬼的 ×1.3 同理摘掉。⚠ 这里用 refresh 而不是 HalfHpAttribute.clear：
        // 卸的是技能卡，筹码可能还穿着 —— 护齿 +4 / 肾上腺素 +8 若此刻半血应当继续生效，
        // 而 refresh 内部会判「是不是吸血鬼」，非吸血鬼自然只摘 ×1.3 那一条。
        com.besson.dice_game.combat.HalfHpAttribute.refresh(player);
        // 卸下技能卡：熊猫累积的生命上限（MAX_HEALTH 修饰符）也必须一起摘掉。
        // refresh 内部先判 isPanda，非熊猫 / 已卸卡时累积值读不到（返回 0），只摘不挂。
        com.besson.dice_game.data.role.PandaHealth.refresh(player);
        // 卸下技能卡：网络骇客的 90s 倒计时也要清掉（不再装 role_18）。
        com.besson.dice_game.data.role.NetHackerPassive.disarm(player.getUUID());
        // 卸下技能卡：机械师的 90s 快捷栏随机卡倒计时也要清掉（不再装 role_20）。
        com.besson.dice_game.data.role.MechanicPassiveEvents.disarm(player.getUUID());
        // 卸下技能卡：蛟龙的两条攻击力修饰符（被动 +4 / 潜能 +1%/层）一起摘掉。
        com.besson.dice_game.data.role.JiaolongPassiveEvents.clear(player);
        // role_29 收容生物：卸卡摘掉被动基础「攻+1 / 护甲+2」属性修饰符。
        com.besson.dice_game.data.role.ContainmentPassiveEvents.clear(player);
        com.besson.dice_game.data.role.KoiPassiveEvents.clear(player);
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            refresh(sp);
        }
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            refresh(sp);
        }
    }

    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            refresh(sp);
        }
    }
}
