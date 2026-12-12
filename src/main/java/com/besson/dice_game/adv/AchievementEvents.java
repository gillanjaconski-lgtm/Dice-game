package com.besson.dice_game.adv;

import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;

import com.besson.dice_game.DiceGameMod;

/** 成就的代码触发点（物品类成就由原版 inventory_changed 标签自动判定）。 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class AchievementEvents {

    private AchievementEvents() {
    }

    /**
     * 「战！」：首次通过决斗造成伤害。
     *
     * <p>触发点从原来的「决斗击杀目标」改为「首次在决斗中实际造成伤害」。
     * 由 {@code ArenaDamage.apply} 在「攻击者是玩家、实际造成伤害、且决斗标签仍在」时调用
     * {@link #awardDuelDamage}。用 {@code award} 本身是幂等的（已获得的进度不会再弹），
     * 所以每次造成伤害都调一次也无副作用。</p>
     */
    public static void awardDuelDamage(net.minecraft.server.level.ServerPlayer player) {
        Achievements.award(player, "knockback", "kill");
    }

    /** 首次击杀：静默给一颗骰子（只给一次，标记写在持久数据里，跨死亡保留）。 */
    @SubscribeEvent
    public static void onFirstKill(LivingDeathEvent event) {
        LivingEntity dead = event.getEntity();
        if (dead.level().isClientSide()) {
            return;
        }
        if (!(event.getSource().getEntity() instanceof net.minecraft.server.level.ServerPlayer sp)) {
            return;
        }
        if (dead == sp) {
            return;
        }
        net.minecraft.nbt.CompoundTag data = sp.getPersistentData();
        if (data.getBoolean(FirstKillDice.KEY)) {
            return;
        }
        data.putBoolean(FirstKillDice.KEY, true);
        FirstKillDice.give(sp);
    }
}
