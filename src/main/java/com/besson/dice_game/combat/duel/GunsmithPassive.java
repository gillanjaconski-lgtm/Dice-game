package com.besson.dice_game.combat.duel;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.mobeffect.Bounty;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;

/**
 * 枪匠被动（第一个 E4/E5 真实用例）。
 *
 * <p>冲突裁定 / 文案（`角色升级文案.txt`）：「和持有『悬赏』buff 的目标战斗时，
 * 目标的战斗骰点必为 0，交战后将目标『悬赏』时长变为 3s」。</p>
 *
 * <p>实现要点：被动是「谁持有枪匠，谁的对手骰点归零」——所以两个方向都要判：
 * 攻方是枪匠 → 守方骰点归零；守方是枪匠 → 攻方骰点归零。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class GunsmithPassive {

    /** 枪匠在 `RoleCards.NAMES` 里的 1 基序号（索引 22 → 23） */
    public static final int ROLE_GUNSMITH = 23;

    /** 交战结束时把对手的悬赏压到 3 秒 */
    public static final int BOUNTY_AFTER_DUEL_SECONDS = 3;

    private GunsmithPassive() {
    }

    public static boolean isGunsmith(LivingEntity entity) {
        return entity instanceof net.minecraft.server.level.ServerPlayer sp
                && RoleState.roleIndex(sp) == ROLE_GUNSMITH;
    }

    /**
     * 攻方骰点：**守方是枪匠**且**攻方带悬赏** → 攻方骰点归零。
     *
     * <p>被动语义是「枪匠的对手骰点必为 0」——对手持有悬赏时才成立，
     * 所以判据永远是「另一方是枪匠 && 掷骰者带悬赏」。</p>
     */
    @SubscribeEvent
    public static void onAttackerRoll(ArenaAttackerRollEvent event) {
        if (event.dice() > 0
                && isGunsmith(event.defender())
                && Bounty.has(event.attacker())) {
            event.setDice(0);
            DiceGameMod.LOGGER.info("[决斗] 枪匠被动：攻方骰点归零（守方为枪匠，攻方带悬赏）");
        }
    }

    /**
     * 守方骰点：**攻方是枪匠**且**守方带悬赏** → 守方骰点归零。
     */
    @SubscribeEvent
    public static void onDefenderRoll(ArenaDefenderRollEvent event) {
        if (event.dice() > 0
                && isGunsmith(event.attacker())
                && Bounty.has(event.defender())) {
            event.setDice(0);
            DiceGameMod.LOGGER.info("[决斗] 枪匠被动：守方骰点归零（攻方为枪匠，守方带悬赏）");
        }
    }

    /**
     * 交战结束：把对手的悬赏时长改为 3 秒。
     *
     * <p>只在「有枪匠参与、且对手带悬赏」时执行；`Bounty.apply` 会重置时长与黄光。</p>
     */
    @SubscribeEvent
    public static void onDuelEnd(ArenaEndEvent event) {
        if (isGunsmith(event.player()) && Bounty.has(event.target())) {
            Bounty.apply(event.target(), BOUNTY_AFTER_DUEL_SECONDS);
        } else if (isGunsmith(event.target()) && Bounty.has(event.player())) {
            Bounty.apply(event.player(), BOUNTY_AFTER_DUEL_SECONDS);
        }
    }

    /** 供 `ArenaBattle` 在需要时手动派发（避免循环引用时的兜底入口） */
    public static void post(net.neoforged.bus.api.Event event) {
        NeoForge.EVENT_BUS.post(event);
    }
}
