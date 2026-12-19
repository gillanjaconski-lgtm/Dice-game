package com.besson.dice_game.gametest;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.effect.HowlingMotoEffect;
import com.besson.dice_game.combat.ArenaBattles;
import com.besson.dice_game.combat.CombatCooldowns;
import com.besson.dice_game.combat.CombatServerHandler;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleEquip;
import com.besson.dice_game.data.role.YouthGirlSkillAdapter;
import com.besson.dice_game.entity.YouthMountEntity;
import com.besson.dice_game.net.CombatEngagePayload;
import com.besson.dice_game.net.SkillCdPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(DiceGameMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MountTests {
    private static final BlockPos CENTER = new BlockPos(1, 1, 1);

    @GameTest(template = "empty")
    public static void mountSkillAndCardDurations(GameTestHelper h) {
        var rider = new TestPlayer(h, "MotoDuration");
        try {
            var full = summonSkill(h, rider);
            var hud = rider.last(SkillCdPayload.class);
            int cd = Skills.cooldownOf(17) * 20;
            h.assertTrue(full.getTotalLifetimeTicks() == 1200 && full.getRemainingLifetimeTicks() == 1200
                    && hud.durTotal() == 1200 && hud.durRemain() == 1200, "青春少女摩托和技能环应持续 60 秒");
            h.assertTrue(hud.total() == cd && hud.remain() == cd, "主动冷却未沿用角色配置");
            full.tick();
            h.assertTrue(HowlingMotoEffect.apply(rider) && rider.getVehicle() == full, "效果牌应延长现有技能摩托");
            var extended = rider.last(SkillCdPayload.class);
            h.assertTrue(full.getRemainingLifetimeTicks() == 2199 && extended.durTotal() == 2200
                    && extended.durRemain() == 2199 && extended.remain() == cd, "续时应只给技能摩托增加 50 秒");
            full.dismiss();
            var lite = summonCard(h, rider);
            RoleSkills.push(rider);
            h.assertTrue(lite.getRemainingLifetimeTicks() == 1000 && rider.last(SkillCdPayload.class).durTotal() == 0,
                    "青春少女使用效果牌仍应持续 50 秒且不显示技能持续环");
            h.assertTrue(HowlingMotoEffect.apply(rider) && rider.getVehicle() == lite
                    && lite.getRemainingLifetimeTicks() == 2000, "效果牌摩托续时应保留 50 秒增量");
        } finally {
            cleanup(rider);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void mountSkillExpiresOnTick1200(GameTestHelper h) {
        var rider = new TestPlayer(h, "MotoExpiry");
        try {
            var full = summonSkill(h, rider);
            // 通过实体存档跳到最后两 tick，保留召唤时写入的寿命。
            var saved = new CompoundTag();
            full.addAdditionalSaveData(saved);
            saved.putInt("Age", 1198);
            full.readAdditionalSaveData(saved);
            full.tick();
            h.assertTrue(rider.getVehicle() == full && full.getRemainingLifetimeTicks() == 1, "技能摩托提前消失");
            full.tick();
            h.assertTrue(full.isRemoved() && rider.getVehicle() == null && RoleSkills.isCooling(rider),
                    "第 1200 tick 应结束骑乘并保留主动冷却");
        } finally {
            cleanup(rider);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void mountSweptHitSharesCooldownAcrossSummons(GameTestHelper h) {
        var rider = new TestPlayer(h, "MotoSweep");
        var target = h.spawn(EntityType.IRON_GOLEM, CENTER);
        try {
            var full = summonSkill(h, rider);
            float initial = target.getHealth();
            // 两端的碰撞箱均不接触目标，只有高速扫掠会命中。
            full.setPos(target.getX() - 2, target.getY(), target.getZ());
            full.tick();
            drive(full, 4);
            float hit = target.getHealth();
            h.assertTrue(hit > 0 && hit < initial && CombatCooldowns.remainingTicks(rider.getUUID(), target.getUUID())
                    == CombatCooldowns.COOLDOWN_TICKS, "技能摩托扫掠实伤未写入标准决斗冷却");
            h.assertFalse(CombatCooldowns.isCooling(target.getUUID(), rider.getUUID())
                    || ArenaBattles.isInReentryCooldown(rider.getUUID()), "命中不应给骑手挂反向或全局冷却");
            full.dismiss();
            var lite = summonCard(h, rider);
            target.invulnerableTime = 0;
            target.setPos(lite.getX() + 1, lite.getY(), lite.getZ());
            lite.tick();
            drive(lite, 1);
            h.assertTrue(target.getHealth() == hit, "换效果牌摩托绕过了决斗冷却");
            CombatCooldowns.clear(rider.getUUID(), target.getUUID());
            drive(lite, -1);
            h.assertTrue(target.getHealth() < hit && CombatCooldowns.isCooling(rider.getUUID(), target.getUUID()),
                    "清除决斗冷却后应可再次撞伤并重新计时");
        } finally {
            cleanup(rider, target);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void mountFailedDamageDoesNotConsumeHit(GameTestHelper h) {
        var rider = new TestPlayer(h, "MotoRetry");
        var target = h.spawn(EntityType.IRON_GOLEM, CENTER);
        try {
            var lite = summonCard(h, rider);
            target.setPos(lite.getX() + 0.5, lite.getY(), lite.getZ());
            target.setInvulnerable(true);
            float initial = target.getHealth();
            lite.tick();
            drive(lite, 0.5);
            h.assertTrue(target.getHealth() == initial && !CombatCooldowns.isCooling(rider.getUUID(), target.getUUID()),
                    "无敌目标未扣血却进入决斗冷却");
            target.setInvulnerable(false);
            drive(lite, -0.5);
            h.assertTrue(target.getHealth() < initial && CombatCooldowns.isCooling(rider.getUUID(), target.getUUID()),
                    "伤害失败不应阻止下一次碰撞命中");
            h.assertFalse(RoleSkills.isCooling(rider), "效果牌撞人不应开启主动技能冷却");
        } finally {
            cleanup(rider, target);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void mountCoastingRespectsSpareAndPassenger(GameTestHelper h) {
        var rider = new TestPlayer(h, "MotoCoast");
        var spared = h.spawn(EntityType.IRON_GOLEM, CENTER);
        var fresh = h.spawn(EntityType.IRON_GOLEM, CENTER);
        var passenger = h.spawn(EntityType.PIG, CENTER);
        try {
            CombatServerHandler.handle(rider, new CombatEngagePayload(spared.getId(), false));
            h.assertTrue(CombatCooldowns.isCooling(rider.getUUID(), spared.getUUID()), "放过目标未建立决斗冷却");
            var lite = summonCard(h, rider);
            h.assertTrue(passenger.startRiding(lite, true), "后座乘客上车失败");
            lite.tick();
            rider.stopRiding();
            float sparedHp = spared.getHealth(), freshHp = fresh.getHealth(), passengerHp = passenger.getHealth();
            lite.setDeltaMovement(0.8, 0, 0);
            lite.tick();
            h.assertTrue(spared.getHealth() == sparedHp && passenger.getHealth() == passengerHp
                    && !CombatCooldowns.isCooling(rider.getUUID(), passenger.getUUID()), "滑行误伤冷却目标或后座");
            h.assertTrue(fresh.getHealth() < freshHp && CombatCooldowns.isCooling(rider.getUUID(), fresh.getUUID()),
                    "滑行应以车主 UUID 对其他目标独立结算");
            h.assertTrue(fresh.getLastHurtByMob() == null && !CombatCooldowns.isCooling(passenger.getUUID(), fresh.getUUID()),
                    "滑行伤害不应归给车主或后座");
        } finally {
            CombatCooldowns.clear(passenger.getUUID(), fresh.getUUID());
            cleanup(rider, spared, fresh, passenger);
        }
        h.succeed();
    }

    private static YouthMountEntity summonSkill(GameTestHelper h, TestPlayer rider) {
        RoleEquip.set(rider, RoleEquip.cardOf(17));
        RoleSkills.use(rider);
        h.assertTrue(rider.getVehicle() instanceof YouthMountEntity m && !m.isLite(), "青春少女主动召唤失败");
        return (YouthMountEntity) rider.getVehicle();
    }

    private static YouthMountEntity summonCard(GameTestHelper h, TestPlayer rider) {
        h.assertTrue(HowlingMotoEffect.apply(rider) && rider.getVehicle() instanceof YouthMountEntity m && m.isLite(),
                "呼啸摩托召唤失败");
        return (YouthMountEntity) rider.getVehicle();
    }

    // 在同一游戏时刻模拟相邻的服务端位置采样，避免等待真实冷却或客户端移动包。
    private static void drive(YouthMountEntity mount, double dx) {
        mount.setPos(mount.getX() + dx, mount.getY(), mount.getZ());
        mount.tick();
    }

    private static void cleanup(TestPlayer rider, LivingEntity... targets) {
        YouthGirlSkillAdapter.dismissOwnedMounts(rider);
        if (RoleSkills.isCooling(rider)) RoleSkills.clearCooldown(rider);
        for (LivingEntity target : targets) {
            CombatCooldowns.clear(rider.getUUID(), target.getUUID());
            CombatCooldowns.clear(target.getUUID(), rider.getUUID());
            target.discard();
        }
    }
}
