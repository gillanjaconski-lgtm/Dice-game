package com.besson.dice_game.combat;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import com.besson.dice_game.DiceGameMod;

/**
 * 星斗伤害（服务端权威）。
 *
 * <ul>
 *   <li>自定义 damage_type：无视护甲，但**受保护附魔减伤**（由 damage_type 标签控制）</li>
 *   <li>2026-11-16 调整：`dice_game:arena` 保留在 `bypasses_armor`，
 *       已从 `bypasses_enchantments` 移除 —— 于是走原版
 *       `LivingEntity.actuallyHurt` 的附魔减伤分支（Protection 系列生效）。
 *       抗性提升（resistance）未做 bypass，本就一直生效。</li>
 *   <li>无击退（no_knockback 标签 + 这里还原速度兜底）</li>
 *   <li>照常触发伤害事件与死亡处理</li>
 *   <li>不做无敌帧特殊处理，尊重原版判定</li>
 * </ul>
 */
public final class ArenaDamage {

    private static final ResourceKey<DamageType> ARENA_DAMAGE =
            ResourceKey.create(Registries.DAMAGE_TYPE,
                    ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "arena"));

    private ArenaDamage() {
    }

    /** 这个伤害来源是不是星斗伤害（金币结算、胜负判定都用它判定口径） */
    public static boolean isArena(DamageSource source) {
        return source != null && source.is(ARENA_DAMAGE);
    }

    /**
     * 对目标施加一次星斗伤害（必须在服务端线程调用）。
     *
     * @return 实际扣掉的血量（护甲/抗性/吸收之后的净变化，已按 {@code ceil} 取整）。
     *         S4e 的「按本场造成伤害结算」类筹码（电棍、吸血）需要这个值。
     */
    public static int apply(LivingEntity target, Entity source, int dmg) {
        if (target != null && com.besson.dice_game.data.role.FortuneTellerSkillAdapter.hasDestinedEnding(target))
            dmg = (int) Math.min(Integer.MAX_VALUE, ((long)Math.max(0,dmg) * 110L + 99L) / 100L);
        return applyInternal(target, source, dmg, null);
    }

    public static int applyResolved(LivingEntity target, Entity source,
            com.besson.dice_game.battle.BattleRules.DamageResult damage) {
        return applyInternal(target, source, damage.formulaDamage(), null);
    }

    static DamageSource createSource(LivingEntity target, Entity source) {
        ServerLevel level = target.level() instanceof ServerLevel sl ? sl
                : target.getServer() == null ? null : target.getServer().overworld();
        if (level == null) {
            throw new IllegalStateException("ArenaDamage.createSource requires a ServerLevel");
        }
        var holder = level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(ARENA_DAMAGE);
        return source == null ? new DamageSource(holder) : new DamageSource(holder, source, source);
    }

    static int applyResolved(LivingEntity target, Entity source,
            com.besson.dice_game.battle.BattleRules.DamageResult damage, DamageSource exactSource) {
        return applyInternal(target, source, damage.formulaDamage(), exactSource);
    }

    private static int applyInternal(LivingEntity target, Entity source, int dmg, DamageSource exactSource) {
        if (target == null || dmg <= 0 || !target.isAlive() || target.isRemoved()) {
            return 0;
        }
        // 底层护栏：排除盔甲架与创造/旁观玩家；玩家间 PvP 强制校验 isPvpAllowed 与 canHarmPlayer（保留环境 source==null 与自伤）
        if (target instanceof net.minecraft.world.entity.decoration.ArmorStand
                || (target instanceof net.minecraft.world.entity.player.Player tp
                        && (tp.isCreative() || tp.isSpectator()))) {
            return 0;
        }
        if (source instanceof net.minecraft.server.level.ServerPlayer sp
                && target instanceof net.minecraft.server.level.ServerPlayer tp
                && sp != tp
                && ((sp.server != null && !sp.server.isPvpAllowed()) || !sp.canHarmPlayer(tp))) {
            return 0;
        }
        // role_13 太刀侍卫「落地前首伤转化」：若该施法者是太刀且挂着「首伤转化」挂起状态，
        //   把额外 1~20 叠到本次星斗伤害上（类型本就是星斗伤害，无需再改类型），并消费挂起。
        //   必须在最前、且只对带 source 的玩家生效（consumePendingFirstHit 内部判角色）。
        if (source instanceof net.minecraft.server.level.ServerPlayer tachiSp) {
            int extra = com.besson.dice_game.data.role.TachiGuardSkillAdapter
                    .consumePendingFirstHit(tachiSp);
            if (extra > 0) {
                dmg += extra;
            }
        }
        ServerLevel level = target.level() instanceof ServerLevel sl ? sl
                : target.getServer() == null ? null : target.getServer().overworld();
        if (level == null) {
            return 0;
        }
        // role_27 魔物触手潜能突破：自身造成的星斗伤害额外 + 目标当前标记层数。
        //   ★ 必须在 hurt() 之前读取标记层数快照 —— 否则本击被动新加的标记会被算进增伤。
        //   ★ 只对「source 是魔物触手玩家」生效，其它角色零影响（内部先判角色 + 潜能）。
        if (source instanceof net.minecraft.server.level.ServerPlayer tentacleSp) {
            int bonus = com.besson.dice_game.data.role.TentacleSkillAdapter
                    .potentialBonusFor(tentacleSp, target);
            if (bonus > 0) {
                dmg += bonus;
            }
        }
        DamageSource dsrc = exactSource != null ? exactSource : createSource(target, source);
        // role_07 垃圾桶：自身伤害永久 +1 的<b>加成</b>不在这里加 —— 那时常驻的属性修饰符，
        // 挂在 ATTACK_DAMAGE 上（见 data/RoleBonuses 与 TrashCanSkillAdapter#permanentDamageBonus）。
        // 用户口径：「永久 +1 是直接加到玩家的伤害」，即原版属性，故本出口不再叠加。
        // ⚠ 决斗标签必须在 hurt() 之前取快照：hurt() 内同步触发 LivingDeathEvent →
        //   ArenaBattles.end → ArenaBattle.end，那里会 DuelTag.unmark 掉玩家。
        boolean wasDueling = source instanceof net.minecraft.server.level.ServerPlayer sp0
                && com.besson.dice_game.combat.duel.DuelTag.isDueling(sp0);
        // role_25 匿行侦探被动②：击杀持悬赏目标要触发「标记调查」。悬赏 MobEffect 在 die()
        // 内部会被清空，所以必须在 hurt() 之前取「目标是否持悬赏」快照（与 wasDueling 同口径）。
        boolean hadBounty = source instanceof net.minecraft.server.level.ServerPlayer
                && com.besson.dice_game.mobeffect.Bounty.has(target);
        var keep = target.getDeltaMovement();
        float before = target.getHealth();
        float absorptionBefore = target.getAbsorptionAmount();
        int cooldownBefore = target.invulnerableTime;
        boolean hurtApplied = target.hurt(dsrc, dmg);
        // 浮点残血兜底：仅在本次 hurt() 确实生效且血量实际下降后，才处理 < 0.5F 的浮点残血，
        // 避免无敌帧或第三方取消伤害事件后被无条件强杀。
        if (hurtApplied && target.isAlive() && target.getHealth() < before && target.getHealth() < 0.5F) {
            target.setHealth(0.0F);
            target.die(dsrc);
        }
        // 兜底：确保不会被残留冲量推走
        target.setDeltaMovement(keep);
        target.hurtMarked = true;
        int applied = Math.max(0, (int) Math.ceil(before - target.getHealth()));
        // 成就「战！」：首次在决斗中实际造成伤害（wasDueling 是 hurt() 之前的快照，
        // 致死一击也能正确判定为「决斗伤害」）。走 award 幂等，重复调用无副作用。
        if (applied > 0 && wasDueling && source instanceof net.minecraft.server.level.ServerPlayer duelSp) {
            com.besson.dice_game.adv.AchievementEvents.awardDuelDamage(duelSp);
        }
        // 虚拟值只读刷新：星斗伤害是本模组唯一会改「参战者血量」的入口，
        // 所以把刷新下沉到这里，一次覆盖全部调用点
        // （ArenaBattle 的 settle、追击 ChaseEngine、静默决斗 SilentDuel、
        //   电棍 ChipBaton、效果牌 ChipHooks、筹码 ChipAbilities…）。
        // 只在「该实体确实在星斗场虚拟表里」时才读，非决斗实体零开销
        // （ArenaStats.refreshHp 内部 get(entity) == null 直接返回）。
        //
        // ⚠ 必须在 applied 计算<b>之后</b>：refreshHp 读的是最终血量。
        // ⚠ 致死一击是例外：hurt() 内部会同步触发 LivingDeathEvent →
        //   ArenaBattles.end() → ArenaStats.release()，等回到这里时虚拟表里已经没有
        //   这个实体，refreshHp 变成空操作。致死轮的血量由 ArenaBattle.settle()
        //   用「目标已死 → 0」兜底后下发（见 broadcastVitals）。
        ArenaStats.refreshHp(target);
        // role_07 垃圾桶：星斗伤害击杀回调（被动①冷却→3s / 被动②废品回收 / 潜能①决斗击杀计层）。
        //   ⚠ 必须用 wasDueling（hurt() 之前取的快照）：此处 DuelTag 可能已被 end() 摘掉。
        //   ⚠ 只认「刚刚造成星斗击杀」：hurt() + die() 之后 !isAlive() 即为已击杀。
        if (!target.isAlive() && source instanceof net.minecraft.server.level.ServerPlayer killSp) {
            com.besson.dice_game.data.role.TrashCanSkillAdapter.onStarlightKill(killSp, target, wasDueling);
        }
        // role_25 匿行侦探被动②：星斗击杀「击杀前持悬赏」的目标 → 触发「标记调查」事件。
        //   hadBounty 是 hurt() 之前的快照（悬赏效果在 die() 内被清空，事后判定会漏）。
        if (!target.isAlive() && hadBounty
                && source instanceof net.minecraft.server.level.ServerPlayer detectiveSp) {
            com.besson.dice_game.data.role.AnonymousDetectiveAdapter
                    .onStarlightKill(detectiveSp, target);
        }
        // role_04 吸血鬼「吸血」：造成星斗伤害时治疗自己 50%。
        //
        // ★ 为什么接在这里而不是 ArenaBattle#settle（本批第四个设计问题）：
        //   本方法是<b>星斗伤害的唯一出口</b>，全部 9 个带 source 的调用点
        //   （ArenaBattle.settle / ChaseEngine 追击 / ChipBaton 电棍 / SilentDuel 静默决斗 /
        //    ChipHooks 效果牌 / ChipAbilities 特斯拉与面具）都经过这里。
        //   接在 settle 只能覆盖决斗主链路，文案「造成星斗伤害时」就不成立。
        //
        // ★ 依赖方向：combat → data.role 不是新增方向（combat/RoleSkills 早已 import
        //   data.role.RoleSkill），不存在循环依赖。
        //
        // ⚠ 必须排在 refreshHp 之后：吸血只回攻方的血，不影响目标快照；
        //   但攻方自己的快照也要刷新，那一步在 onStarlightDamage 内部做。
        //
        // ⚠ applied 是<b>实际扣血量</b>而不是传入的 dmg：打黄心时实际是 0，
        //   按公式值回血等于凭空造治疗。文案「此次星斗伤害」= 实际造成的那一份。
        if (applied > 0 && source instanceof net.minecraft.server.level.ServerPlayer sp) {
            com.besson.dice_game.data.role.VampireSkillAdapter.onStarlightDamage(sp, applied);
        }
        // role_13 太刀侍卫被动①：星斗场内造成伤害 → +1 层（含「开启主动技能造成伤害」，
        //   因为反击那一下也是走本出口的星斗伤害）。只认实际造成伤害（applied>0）。
        if (applied > 0 && source instanceof net.minecraft.server.level.ServerPlayer tachiHit) {
            com.besson.dice_game.data.role.TachiGuardSkillAdapter.onStarlightDamage(tachiHit, applied);
        }
        // role_09 暗影猎手被动：决斗中攻击过目标后记录当前坐标（最多 3/5 个）。
        // 用 wasDueling（hurt() 之前取的快照），与垃圾桶击杀归因同一口径。
        if (applied > 0 && source instanceof net.minecraft.server.level.ServerPlayer shadowSp) {
            com.besson.dice_game.data.role.ShadowHunterSkillAdapter.onDuelHit(shadowSp, wasDueling);
        }
        // role_17 青春少女被动：技能期间（坐骑激活）每对一个目标造成星斗伤害 → +1 方块值。
        //   applied > 0 = 实际造成了伤害（打黄心时为 0 不算）；角色 + 坐骑活性由适配器自己判。
        if (applied > 0 && source instanceof net.minecraft.server.level.ServerPlayer youthSp) {
            com.besson.dice_game.data.role.YouthGirlSkillAdapter.onStarlightDamageDuringMount(youthSp);
        }
        // role_27 魔物触手被动：造成星斗伤害时，对目标施加一层标记。
        //   ★ 排在 refreshHp / 其它回调之后：不影响本次伤害结算，只做负面状态叠加。
        //   ★ 只认实际造成伤害（applied>0）；只对 role_27 生效，其它角色零影响。
        if (applied > 0 && source instanceof net.minecraft.server.level.ServerPlayer tentacleHit) {
            com.besson.dice_game.data.role.TentacleSkillAdapter.onStarlightDamage(tentacleHit, target);
        }
        DiceGameMod.LOGGER.info("[星斗伤害] 目标={} 传入={} 受击冷却={} 生效={} 生命={}→{} 黄心={}→{} 实际={}",
                target.getId(), dmg, cooldownBefore, hurtApplied, before, target.getHealth(),
                absorptionBefore, target.getAbsorptionAmount(), applied);
        return applied;
    }
}
