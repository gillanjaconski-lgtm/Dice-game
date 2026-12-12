package com.besson.dice_game.chip;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;
import com.besson.dice_game.net.TotemFxPayload;

import net.minecraft.advancements.CriteriaTriggers;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.gameevent.GameEvent;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 致命伤拦截：不死图腾（方块）与不灭图腾（方块）。
 *
 * <p><b>语义完全对齐原版不死图腾</b>（`LivingEntity#checkTotemDeathProtection`）：
 * <ol>
 *   <li>先问 NeoForge 的 {@code CommonHooks#onLivingUseTotem}（别的模组可以否决）；</li>
 *   <li>通过则记统计 / 成就触发器 / {@code GameEvent.ITEM_INTERACT_FINISH}；</li>
 *   <li>广播「图腾演出」——粒子 + {@code item.totem.use} + 40 tick 浮动物品动画。</li>
 * </ol>
 * 与原版的**差别**：原版会 `setHealth(1)` + 再生/吸收/抗火三件套，我们<b>不加任何 buff</b>；
 * 血量方面——<b>不死图腾回满生命</b>（2026-11-14 A4 裁定），<b>不灭图腾只抬到 1 点</b>。
 * 浮动物品也不是写死的原版图腾，而是 {@link TotemFxPayload} 指定的那个：
 * 不死图腾给原版图腾物品，不灭图腾给**这一下被消耗掉的那件物品**。</p>
 *
 * <p>两个图腾互斥、优先级只有一处：不死图腾先看（条件是方块值 ≥20），不够再落到不灭图腾
 * （要烧一件非筹码物品）。企划 §10：救回来之后「不判死」，所以掠夺金币、击杀类 buff 不会触发；
 * 攻击方的击飞动画在客户端已经播完，不受影响。</p>
 *
 * <p>2026-11-11 补第二道闸门：只拦 {@link LivingDamageEvent.Pre} 不够——虚空伤害、<code>/kill</code>、
 * 被抗性/无敌帧放过的路径都能绕过伤害前置直接把血打到 0，于是补一层
 * {@link LivingDeathEvent}（HIGHEST）。范式取自暮色森林「生命护符」：
 * <code>setCanceled(true)</code> 之后玩家根本不进入死亡流程。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ChipLethalGuard {

    /** 兜底路径（血已经被打到 0）救回来之后的短暂无敌，避免同 tick 第二段伤害补刀 */
    private static final int RESCUE_INVULNERABLE_TICKS = 20;

    private ChipLethalGuard() {
    }

    @SubscribeEvent
    public static void onDamagePre(LivingDamageEvent.Pre event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (isUnblockableKill(event.getSource())) {
            return;
        }
        // 健康胶囊（金）：生命为满时免疫下一次伤害（CD 90 秒），先于图腾判定
        if (event.getNewDamage() > 0.0F
                && player.getHealth() >= player.getMaxHealth()
                && ChipLoadout.equippedIds(player).contains("heal_capsule")
                && ChipCooldowns.ready(player, "heal_capsule")) {
            ChipCooldowns.start(player, "heal_capsule", 1800);
            event.setNewDamage(0.0F);
            return;
        }
        float incoming = event.getNewDamage();
        if (incoming <= 0.0F || incoming < player.getHealth()) {
            return;
        }
        if (trigger(player, event.getSource(), false)) {
            event.setNewDamage(0.0F);
        }
    }

    /** 兜底：伤害前置没接住、真的走到死亡时的第二道闸门 */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onDeath(LivingDeathEvent event) {
        if (event.isCanceled() || !(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (isUnblockableKill(event.getSource())) {
            return;
        }
        if (trigger(player, event.getSource(), true)) {
            event.setCanceled(true);
            DiceGameMod.LOGGER.info("[筹码] 图腾兜底取消死亡：{}", player.getName().getString());
        }
    }

    /** 对齐 AffixEvents.onDamagePre：放行 /kill、虚空与绕过无敌类伤害，避免无限烧物品/方块值。 */
    private static boolean isUnblockableKill(DamageSource source) {
        if (source == null) {
            return false;
        }
        return source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)
                || source.is(DamageTypes.GENERIC_KILL)
                || source.is(DamageTypes.FELL_OUT_OF_WORLD);
    }

    /**
     * @param rescue 血是否已经归零（死亡兜底路径）。是的话必须处理血量，否则实体会停在 0 血
     */
    private static boolean trigger(ServerPlayer player, DamageSource source, boolean rescue) {
        var ids = ChipLoadout.equippedIds(player);

        // ① 不死图腾（金）：方块值 ≥20 → 扣 20；免疫该次伤害并回满生命；
        //    原版钩子/统计/成就仍按 Items.TOTEM_OF_UNDYING 触发，客户端全屏演出使用内部隐藏物品 DiceGameMod.TOTEM_FX_ICON
        if (ids.contains("block_totem") && LayerStore.canAfford(player, LayerKind.BLOCK, 20)) {
            ItemStack vanillaTotem = new ItemStack(Items.TOTEM_OF_UNDYING);
            if (!CommonHooks.onLivingUseTotem(player, source, vanillaTotem, InteractionHand.MAIN_HAND)) {
                return false;
            }
            LayerStore.spend(player, LayerKind.BLOCK, 20);
            ItemStack fxIcon = new ItemStack(DiceGameMod.TOTEM_FX_ICON.get());
            // 不死图腾：致死时判定，方块值够则消耗 20 点免疫该次伤害，并**回满生命**
            afterTotemUse(player, vanillaTotem, fxIcon, rescue, true);
            DiceGameMod.LOGGER.info("[筹码] 不死图腾触发：{}", player.getName().getString());
            return true;
        }

        // ② 不灭图腾（紫）：消耗一件物品免疫；演出用**被消耗的那件物品**
        if (ids.contains("block_undying")) {
            ItemStack target = findConsumable(player);
            if (!target.isEmpty()) {
                ItemStack shown = target.copyWithCount(1);
                ItemStack hookStack = shown.copy();
                if (!CommonHooks.onLivingUseTotem(player, source, hookStack, InteractionHand.MAIN_HAND)) {
                    return false;
                }
                target.shrink(1);
                player.getInventory().setChanged();
                // 不灭图腾：文案只说「使用不可堆叠物品抵挡死亡」，**不回满生命**，血归零时仅抬到 1
                afterTotemUse(player, shown, shown, rescue, false);
                DiceGameMod.LOGGER.info("[筹码] 不灭图腾触发，消耗 {}：{}",
                        shown.getHoverName().getString(), player.getName().getString());
                return true;
            }
        }
        return false;
    }

    /**
     * 原版 `checkTotemDeathProtection` 里 setHealth(1) 之后的那几行（去掉 buff）。
     *
     * @param triggerItem 用于 {@link CriteriaTriggers#USED_TOTEM} 判定的物品（不死图腾传原版图腾保证原版进度兼容）
     * @param fxShown     发送给客户端 {@link TotemFxPayload} 播放全屏浮动动画的物品
     * @param rescue      血是否已经归零（死亡兜底路径）。是的话必须处理血量，否则实体会停在 0 血
     * @param fullHeal    true = 不死图腾：回满生命（两条路径都回满）；false = 不灭图腾：只抬到 1 点
     */
    private static void afterTotemUse(ServerPlayer player, ItemStack triggerItem, ItemStack fxShown,
            boolean rescue, boolean fullHeal) {
        player.awardStat(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING));
        if (triggerItem != null && !triggerItem.isEmpty()) {
            CriteriaTriggers.USED_TOTEM.trigger(player, triggerItem);
        }
        player.gameEvent(GameEvent.ITEM_INTERACT_FINISH);
        ItemStack safeFx = (fxShown == null || fxShown.isEmpty())
                ? ItemStack.EMPTY
                : fxShown.copyWithCount(1);
        if (!safeFx.isEmpty()) {
            PacketDistributor.sendToPlayersTrackingEntityAndSelf(player,
                    new TotemFxPayload(player.getId(), safeFx));
        }
        if (fullHeal) {
            // 不死图腾：回满生命（用户 2026-11-14 A4 裁定）。注意这里仍**不加任何 buff**——
            // 11-11 22:02 裁定的「不回血」指的是不加 buff 类回血，回满生命是 A4 明确要求。
            //
            // 2026-11-17 用户要求：改用 heal() 而不是 setHealth(maxHealth)。
            // heal() 内部先 fire LivingHealEvent，条件型属性（修女「满血时攻击力+4」）
            // 能自动刷新；setHealth() 绕过事件，必须每处手动补 refresh，容易漏。
            //
            // ⚠ 三个已按字节码核实的坑：
            //   ① `heal()` 是 `if (getHealth() > 0) setHealth(getHealth() + amount)`
            //      —— 死亡兜底路径（rescue）血量已归零，直接 heal() 什么都不会发生，
            //      玩家会停在 0 血。所以必须先把血抬离 0（与原版图腾 setHealth(1.0F) 一致）。
            //   ② `heal()` 加的量不截断，但 `setHealth()` 内部是
            //      `Mth.clamp(v, 0, getMaxHealth())`，所以只补差值不会溢出。
            //   ③ **决斗中 `ArenaFreeze.onHeal` 会 cancel `LivingHealEvent`**，
            //      而 `EventHooks.onLivingHeal` 在 cancel 时返回 0f、`heal()` 见 0 直接 return
            //      —— 于是决斗里图腾会卡在 1 血。必须留 setHealth 兜底。
            if (player.getHealth() <= 0.0F) {
                player.setHealth(1.0F);
            }
            float missing = player.getMaxHealth() - player.getHealth();
            if (missing > 0.0F) {
                player.heal(missing);
            }
            // 兜底：heal 被拦（决斗中 ArenaFreeze）或本来已满血时，直接写满。
            // 这一步同时保证了「图腾一定回满」这条 A4 裁定的功能不被事件拦截影响。
            if (player.getHealth() < player.getMaxHealth()) {
                player.setHealth(player.getMaxHealth());
            }
            // 无论走的是 heal 事件还是上面的 setHealth 兜底，都在这里统一刷一次。
            com.besson.dice_game.data.role.NunPassiveAttribute.refresh(player);
            // 半血类攻击力加成（护齿 +4 / 肾上腺素 +8 / 吸血鬼 ×1.3）同理：
            // 图腾回满会让「生命 < 50%」不再成立，加成必须当场摘掉。
            // 这里的 setHealth 兜底绕过了 LivingHealEvent，所以必须显式补一次。
            com.besson.dice_game.combat.HalfHpAttribute.refresh(player);
        } else if (rescue && player.getHealth() < 1.0F) {
            // 不灭图腾：文案未要求回满，血已归零时抬到 1，否则实体会卡在 0 血
            player.setHealth(1.0F);
            // ⚠ 这里同样是 setHealth、绕过 heal()。一般 1 点远不是满血，
            // 但极端情况（最大生命正好为 1）下「抬到 1」就是「回满」，所以补一次刷新。
            com.besson.dice_game.data.role.NunPassiveAttribute.refresh(player);
            // 「抬到 1」在最大生命 ≤ 2 时就是「回到 ≥ 50%」→ 半血加成同样要重算。
            com.besson.dice_game.combat.HalfHpAttribute.refresh(player);
        }
        if (rescue) {
            // 兜底路径救回来之后的保护帧：防止同 tick 第二段伤害补刀
            player.invulnerableTime = Math.max(player.invulnerableTime, RESCUE_INVULNERABLE_TICKS);
        }
    }

    /** 按优先级找一件可消耗物品（副手 > 主手 > 头/胸/腿/脚 > 背包）；筹码本身跳过 */
    private static ItemStack findConsumable(ServerPlayer player) {
        for (EquipmentSlot slot : new EquipmentSlot[] {
                EquipmentSlot.OFFHAND, EquipmentSlot.MAINHAND,
                EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET }) {
            ItemStack stack = player.getItemBySlot(slot);
            if (isConsumable(stack)) {
                return stack;
            }
        }
        var inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (isConsumable(stack)) {
                return stack;
            }
        }
        return ItemStack.EMPTY;
    }

    private static boolean isConsumable(ItemStack stack) {
        // 文案：不灭图腾「使用不可堆叠物品抵挡死亡」——可堆叠物品（方块、食物、箭）不参与
        return !stack.isEmpty() && !(stack.getItem() instanceof ChipItem) && !stack.isStackable();
    }
}
