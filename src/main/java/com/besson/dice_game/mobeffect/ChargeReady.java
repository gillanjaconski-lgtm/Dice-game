package com.besson.dice_game.mobeffect;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.ArenaDamage;

/**
 * 蓄力完毕（G3 重做）：攻击力 +5，持续一次攻击。
 *
 * <p>用户原话：「所有玩家攻击力+5，持续一次攻击；效果为添加一个印记，效果是攻击力+5，
 * 监测到玩家近战攻击一次或者进入决斗，决斗结束后层数-1，即此效果消失」。</p>
 *
 * <p>实现要点：</p>
 * <ul>
 *   <li><b>属性加成挂在效果本身上</b>（{@code DiceGameMod.CHARGE_READY} 注册时
 *       {@code addAttributeModifier}），效果一消失原版就自动摘掉修饰符，不需要自己记账，
 *       也不会出现「图标没了但 +5 还挂着」的残留。</li>
 *   <li><b>两个消耗条件</b>：① 近战命中一次（{@link LivingDamageEvent.Post}）；
 *       ② 进入决斗后，决斗结束时由 {@code ArenaBattle.end} 消耗。
 *       星斗伤害<b>不算</b>判定 —— 技能 / 效果牌 / 筹码都能造成星斗伤害，判定太宽。</li>
 *   <li>时长用 {@link MobEffectInstance#INFINITE_DURATION}：它不是「过一段时间消失」，
 *       而是「用掉一次才消失」，所以不设倒计时。</li>
 * </ul>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ChargeReady {

    /** 攻击加成数值（用户口径：+5） */
    public static final double ATTACK_BONUS = 5.0D;

    /**
     * 属性修饰符 id，<b>必须与 {@code DiceGameMod.CHARGE_READY} 注册时用的那个一致</b>
     * （{@code dice_game:charge_ready_attack}），否则 {@link #resync} 会重复挂一条。
     */
    public static final net.minecraft.resources.ResourceLocation MODIFIER_ID =
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                    DiceGameMod.MOD_ID, "charge_ready_attack");

    private ChargeReady() {
    }

    /** 施加印记（无时长限制，用掉一次即消失）。 */
    public static void apply(ServerPlayer player) {
        if (player == null) {
            return;
        }
        player.addEffect(new MobEffectInstance(DiceGameMod.CHARGE_READY,
                MobEffectInstance.INFINITE_DURATION, 0, false, false, true));
    }

    public static boolean has(ServerPlayer player) {
        return player != null && player.hasEffect(DiceGameMod.CHARGE_READY);
    }

    /** 消耗印记（幂等）。属性 +5 随效果移除自动摘掉。 */
    public static void consume(ServerPlayer player, String why) {
        if (!has(player)) {
            return;
        }
        player.removeEffect(DiceGameMod.CHARGE_READY);
        DiceGameMod.LOGGER.info("[蓄力完毕] {} 的印记已消耗（{}）",
                player.getName().getString(), why);
    }

    /**
     * 消耗条件①：近战攻击一次。
     *
     * <p>三个闸门依次是：来源是玩家 → 不是星斗伤害 → 直接来源就是玩家本人
     * （箭矢 / 投掷物的 directEntity 不是玩家，因此远程不消耗）。</p>
     */
    @SubscribeEvent
    public static void onMeleeAttack(LivingDamageEvent.Post event) {
        if (!(event.getSource().getEntity() instanceof ServerPlayer attacker)) {
            return;
        }
        // 排除星斗伤害（技能/效果牌/筹码都能造成星斗伤害，判定太宽）
        if (ArenaDamage.isArena(event.getSource())) {
            return;
        }
        // 必须是近战：直接来源就是玩家本人（不是箭矢/投掷物）
        if (event.getSource().getDirectEntity() != attacker) {
            return;
        }
        consume(attacker, "近战命中");
    }

    /**
     * 死亡重生 / 重新登录后对账：以「身上有没有这个效果」为唯一真源。
     *
     * <p>原版 {@code ServerPlayer#restoreFrom} 是直接把旧实体的 {@code effects} 表拷过去，
     * 不走 {@code onEffectAdded}，属性修饰符可能没跟着重挂；反过来，效果已经没了
     * 修饰符却还留着（「图标没了但 +5 还在」）也要防。这里两边都补一次，
     * 代价只有一次 {@code getModifier} 判定，不新增 tick。</p>
     */
    @SubscribeEvent
    public static void onClone(net.neoforged.neoforge.event.entity.player.PlayerEvent.Clone event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            resync(sp);
        }
    }

    @SubscribeEvent
    public static void onLogin(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            resync(sp);
        }
    }

    /** 让属性修饰符与效果状态一致（幂等） */
    public static void resync(ServerPlayer player) {
        var attr = player.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE);
        if (attr == null) {
            return;
        }
        boolean present = attr.getModifier(MODIFIER_ID) != null;
        boolean wanted = has(player);
        if (wanted && !present) {
            attr.addTransientModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(
                    MODIFIER_ID, ATTACK_BONUS,
                    net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE));
        } else if (!wanted && present) {
            attr.removeModifier(MODIFIER_ID);
        }
    }
}
