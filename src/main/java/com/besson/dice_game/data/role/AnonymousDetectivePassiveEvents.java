package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.duel.ArenaEndEvent;
import com.besson.dice_game.combat.duel.ArenaPreStartEvent;
import com.besson.dice_game.mobeffect.Marks;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

/**
 * role_25 匿行侦探 · 被动①「进入决斗时对手持标记 → 本次战斗攻击力 +3」的事件接线。
 *
 * <h2>文案</h2>
 * <pre>
 * 被动：进入星斗场时，若目标持有标记buff，则此次战斗攻击力+3。
 * </pre>
 *
 * <h2>为什么用 {@code dice_game_detective_atk}（persistentData）而不是 ATTACK_DAMAGE 修饰符</h2>
 *
 * <p>与 {@link QueenPassiveEvents} 完全同构（那里注释详尽）：{@code ArenaBattle#start()}
 * 的 {@code ArenaStats.capture(player)} 在 {@code ArenaStartEvent} 发布<b>之前</b>执行，
 * 在这里挂 ATTACK_DAMAGE 修饰符本场快照读不到。所以进场时把 +3 写进 persistentData，
 * {@code ArenaBattle#computeDamage}（{@code applyChipBuffs}）每轮实时读一次累进
 * {@code st.atkAtk}。这样「进入决斗时」定格、本场每轮生效、决斗外不常驻，且不污染实体属性。</p>
 *
 * <h2>方向：只处理「匿行侦探作为攻方发起」</h2>
 *
 * <p>用户口径：被动「目标 = 决斗对手」，主动先给对手上标记再进决斗吃加成，故按
 * 「匿行侦探作为<b>攻方发起</b>决斗时，对手（守方）持标记 → 攻方 +3」。
 * {@code ArenaStartEvent} 的 {@code player()} 是发起方（攻方），{@code target()} 是守方。
 * 只读 {@code event.player()}；守方 {@code event.target()} 的 {@link Marks#layers} &gt; 0 才给 +3。
 * （被动轮回合里匿行侦探作为守方反击不吃此加成——文案「进入星斗场」（发起/进入）对攻方发起最贴切。）</p>
 *
 * <p>决斗结束（{@link ArenaEndEvent}）清键，只在本场有效。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class AnonymousDetectivePassiveEvents {

    private AnonymousDetectivePassiveEvents() {
    }

    @SubscribeEvent
    public static void onArenaPreStart(ArenaPreStartEvent event) {
        ServerPlayer attacker = event.player();      // 发起方 = 攻方
        if (attacker == null || !AnonymousDetectiveAdapter.isAnonymousDetective(attacker)) {
            return;
        }
        // 守方（对手）持标记 → 本次战斗攻击力 +3（进场定格写 NBT）。
        int opponentMarks = Marks.layers(event.target());
        if (opponentMarks > 0) {
            attacker.getPersistentData().putInt(
                    AnonymousDetectiveAdapter.KEY_ATK,
                    AnonymousDetectiveAdapter.PASSIVE_ATK_BONUS);
            DiceGameMod.LOGGER.info(
                    "[匿行侦探] {} 进入决斗：对手 {} 持 {} 层标记 → 本次战斗攻击力 +{}",
                    attacker.getName().getString(), event.target().getName().getString(),
                    opponentMarks, AnonymousDetectiveAdapter.PASSIVE_ATK_BONUS);
        }
    }

    @SubscribeEvent
    public static void onArenaEnd(ArenaEndEvent event) {
        if (event.player() != null) {
            event.player().getPersistentData().remove(AnonymousDetectiveAdapter.KEY_ATK);
        }
        if (event.target() instanceof ServerPlayer tp) {
            tp.getPersistentData().remove(AnonymousDetectiveAdapter.KEY_ATK);
        }
    }
}
