package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.duel.ArenaEndEvent;
import com.besson.dice_game.combat.duel.ArenaPreStartEvent;
import com.besson.dice_game.data.RoleState;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

/**
 * role_14 女王 · 被动「进入决斗时按自身卡牌数量加攻」的事件接线。
 *
 * <h2>文案（{@code 角色升级文案.txt:144}）</h2>
 * <pre>
 * 被动：进入决斗时根据自身卡牌数量额外增加等量攻击力，上限4。
 * </pre>
 *
 * <h2>为什么用 {@code dice_game_queen_atk}（persistentData）而不是 ATTACK_DAMAGE 修饰符</h2>
 *
 * <p>{@code ArenaBattle#start()} 的 {@code ArenaStats.capture(player)} 在
 * <b>{@code ArenaStartEvent} 发布之前</b>（capture 在 :487，事件在 :542），
 * 所以在 {@code ArenaStartEvent} 里挂 ATTACK_DAMAGE 修饰符，本场进场快照读不到，
 * 本场决斗伤害不会吃到加成。</p>
 *
 * <p>因此本卡照抄售货员「千金坠」{@code dice_game_salesman_atk} 的成熟机制：
 * <b>进场时把数值写进 persistentData，{@code ArenaBattle#computeDamage} 每轮结算时
 * 实时读一次累进 {@code st.atkAtk}</b>。这样「进入决斗时」定格、本场每轮都生效，
 * 且不污染实体 ATTACK_DAMAGE（决斗外近战不受影响，符合文案「进入决斗时」）。</p>
 *
 * <h2>方向：攻守双方谁是女王都处理</h2>
 *
 * <p>文案「进入决斗时根据自身卡牌数量」——只要女王本体进入决斗就应生效。
 * {@code ArenaStartEvent} 携带 {@code player()}（发起方）与 {@code target()}（守方）。
 * PvE 守方是怪物不处理；PvP 若守方也是女王，同样写一份（守方女王若在后续轮次反击，
 * 也能吃到自己的被动）。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class QueenPassiveEvents {

    /** 玩家 NBT：本场决斗的被动加攻定格值（computeDamage 实时读）。 */
    public static final String KEY_QUEEN_ATK = "dice_game_queen_atk";

    private QueenPassiveEvents() {
    }

    @SubscribeEvent
    public static void onArenaPreStart(ArenaPreStartEvent event) {
        applyFor(event.player());
        if (event.target() instanceof ServerPlayer tp) {
            applyFor(tp);
        }
    }

    /** 给一个进入决斗的玩家（若其是女王）定格被动加攻。 */
    private static void applyFor(ServerPlayer sp) {
        if (sp == null || !QueenSkillAdapter.isQueen(sp)) {
            return;
        }
        boolean potential = RoleState.potential(sp);
        // 数卡牌：普通形态最多数到上限 4（多数的部分也用不上，省一次遍历）；潜能不限。
        int cap = potential ? 0 : QueenSkillAdapter.PASSIVE_ATK_CAP;
        int cards = QueenSkillAdapter.countCards(sp, cap);
        int atk = QueenSkillAdapter.passiveAttackBonus(sp, cards);
        sp.getPersistentData().putInt(KEY_QUEEN_ATK, atk);
        DiceGameMod.LOGGER.info("[女王] {} 进入决斗：卡牌 {} 张，被动加攻 +{}（潜能={}）",
                sp.getName().getString(), cards, atk, potential);
    }

    @SubscribeEvent
    public static void onArenaEnd(ArenaEndEvent event) {
        clearFor(event.player());
        if (event.target() instanceof ServerPlayer tp) {
            clearFor(tp);
        }
    }

    private static void clearFor(ServerPlayer sp) {
        if (sp != null) {
            sp.getPersistentData().remove(KEY_QUEEN_ATK);
        }
    }
}
