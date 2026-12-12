package com.besson.dice_game.data;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;

import com.besson.dice_game.DiceGameMod;

/**
 * 死亡罚金：死亡损失一半星币，但保留至少 {@value #KEEP_MIN} 枚的「保险」。
 *
 * <p><b>算法</b>：{@code loss = min(现有 / 2, max(0, 现有 - 100))}</p>
 * <ul>
 *   <li>150 枚 → 理论扣 75，但 150-75=75 低于保险线 100，所以只扣 50，剩 100。</li>
 *   <li>300 枚 → 扣 150，剩 150（保险线不参与）。</li>
 *   <li>80 枚 → 扣 0（低于保险线，一分不扣）。</li>
 * </ul>
 *
 * <p><b>被玩家击杀</b>：损失的那部分直接转给凶手；死于环境/怪物则凭空消失。</p>
 *
 * <p><b>老板娘潜能「人身保险」（role_01）</b>：死亡时若技能卡上有 1 层
 * {@link RoleSeals#KEY_LIFE_INSURANCE}，消耗它并<b>整段跳过</b>本类——金币不扣，
 * 也不转给凶手（用户确认：「击杀者不拿被免的损失」）。
 * 见 {@link com.besson.dice_game.data.role.LandladyPotential#tryConsumeLifeInsurance}。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class CoinDeathPenalty {

    /** 保险线：无论怎么扣，死后至少留这么多 */
    public static final int KEEP_MIN = 100;

    private CoinDeathPenalty() {
    }

    /** 纯函数：给定现有星币，返回应该扣多少（方便单测/指令复算） */
    public static int lossFor(int coins) {
        if (coins <= 0) {
            return 0;
        }
        int half = coins / 2;
        int aboveInsurance = Math.max(0, coins - KEEP_MIN);
        return Math.max(0, Math.min(half, aboveInsurance));
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer victim)) {
            return;
        }
        int coins = Coins.get(victim);
        int loss = lossFor(coins);
        if (loss <= 0) {
            return;
        }
        // 老板娘潜能④（role_01）「人身保险」：死亡时消耗 1 层，此次死亡免除金币惩罚。
        // ⚠ 位置很关键：必须放在 loss > 0 之后 —— 钱本来就一分不扣时（低于保险线 100），
        //   不该白白吃掉一层保险。
        // ⚠ 用户确认「击杀者不拿被免的损失」：这里直接 return，所以下面「转给凶手」也一并跳过。
        if (com.besson.dice_game.data.role.LandladyPotential.tryConsumeLifeInsurance(victim)) {
            return;
        }
        Coins.take(victim, loss);
        // 成就「怎么会这样！」：首次因死亡损失金币
        com.besson.dice_game.adv.Achievements.award(victim, "coin_loss", "loss");
        DiceGameMod.LOGGER.debug("[星币] {} 死亡，损失 {}（{} -> {}）",
                victim.getName().getString(), loss, coins, Coins.get(victim));

        if (event.getSource().getEntity() instanceof ServerPlayer killer
                && !killer.getUUID().equals(victim.getUUID())) {
            Coins.add(killer, loss);
            // 成就「代为保管」：用星斗伤害击杀其他玩家掠夺金币
            if (com.besson.dice_game.combat.ArenaDamage.isArena(event.getSource())) {
                com.besson.dice_game.adv.Achievements.award(killer, "keep_safe", "pvp");
            }
            killer.displayClientMessage(Component
                    .literal("+" + loss + " 星币（击杀 " + victim.getName().getString() + "）")
                    .withStyle(ChatFormatting.GOLD), true);
        }
    }
}
