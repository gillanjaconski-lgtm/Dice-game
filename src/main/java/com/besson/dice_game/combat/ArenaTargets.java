package com.besson.dice_game.combat;

import java.util.UUID;

import javax.annotation.Nullable;

import com.besson.dice_game.combat.duel.DuelTag;
import com.besson.dice_game.compat.touhoulittlemaid.TouhouLittleMaidCompat;
import com.besson.dice_game.entity.YouthMountEntity;
import com.besson.dice_game.mob.TentacleEntity;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;

/**
 * 星斗场对手判定（客户端 HUD 与服务端校验共用同一份规则）。
 *
 * <p>设计口径（2026-10-31 裁定）：<b>能攻击到的目标都能拉进星斗场</b>。
 * 所以这里只排除「打不到 / 不该打」的情况：死亡、旁观、不可攻击（盔甲架等）。
 * 牛、羊、马、流浪商人这类和平生物是<em>允许</em>的。</p>
 *
 * <p>PvP：玩家之间可以互相拉入（玩家同样满足 {@code isAttackable()}）。</p>
 *
 * <h2>★ 2026-12-04 · 模组联动豁免（车万女仆）</h2>
 * <p>用户裁定：<b>正常交战一律不能拉车万女仆进星斗场</b>，但
 * <b>网络骇客（role_18）的主动技能可以</b>。两者落在不同的方法上，不要混用：</p>
 * <ul>
 *   <li>{@link #isValidTarget} —— 「这个实体本身能不能当对手」。女仆<b>仍然是合格实体</b>
 *       （活着、可攻击、有血量），技能路径要照常读到 {@code true}，所以<b>这里不做女仆拦截</b>；</li>
 *   <li>{@link #isEngageBlocked} —— 「<b>正常交战</b>这条路能不能发起」。女仆在这里被拦下：
 *       客户端 HUD 变灰、{@code CombatServerHandler} 兜底拒绝、状态回包带灰态标志；</li>
 *   <li>网络骇客主动技能不经过 {@code CombatServerHandler}，而是直接
 *       {@code ArenaBattles#start}（见 {@code NetHackerSkillAdapter#startMobDuelNow}），
 *       因此<b>天然绕过</b>本拦截 —— 这就是「技能豁免标志/专用入口」，不需要额外开关。</li>
 * </ul>
 */
public final class ArenaTargets {

    private ArenaTargets() {
    }

    /** 该实体能否作为星斗场对手（只看实体本身，不含「正常交战」的额外禁令） */
    public static boolean isValidTarget(LivingEntity target) {
        if (target == null || !target.isAlive() || target.isSpectator()) {
            return false;
        }
        return target.isAttackable();
    }

    /**
     * 该实体是否被「正常交战」永久排除（<b>客户端灰态 + 服务端兜底</b>共用同一判据）。
     *
     * <p>目前只有一条：车万女仆（{@code touhou_little_maid} 的女仆实体）。
     * 判定走 {@link com.besson.dice_game.compat.touhoulittlemaid.TouhouLittleMaidCompat}，
     * 零硬依赖——没装该模组时恒为 {@code false}。</p>
     *
     * <p><b>不要</b>把这个判据塞进 {@link #isValidTarget}：那样网络骇客的强制拉入
     * （同一套 {@code ArenaBattles#start} 前置校验）也会被一起挡掉。</p>
     */
    public static boolean isEngageBlocked(LivingEntity target) {
        if (target == null) {
            return false;
        }
        return TouhouLittleMaidCompat.isMaid(target);
    }

    /**
     * 统一目标保护谓词（默认不允许伤及正在星斗场决斗或冻结中的目标）。
     *
     * <p>用于全模组 AOE、技能索敌、拉拽与环境炸弹目标过滤，排除盔甲架、坐骑、创造/旁观玩家、
     * 决斗/冻结态目标、非 PvP/队友玩家、同主驯服宠物与同主车万女仆（零硬依赖）。</p>
     */
    public static boolean isHarmableBy(@Nullable Entity attacker, @Nullable LivingEntity target) {
        return isHarmableBy(attacker, target, false);
    }

    /**
     * 统一目标保护谓词。
     *
     * @param attacker     攻击者（玩家、召唤物、投射物或环境 {@code null}）
     * @param target       待判定目标
     * @param allowDueling {@code true} 允许命中星斗场决斗/冻结态目标；{@code false} 排除决斗/冻结态目标
     */
    public static boolean isHarmableBy(@Nullable Entity attacker, @Nullable LivingEntity target,
            boolean allowDueling) {
        if (target == null || !target.isAlive() || target.isRemoved()) {
            return false;
        }
        if (target instanceof ArmorStand || target instanceof YouthMountEntity) {
            return false;
        }
        if (target instanceof Player tp && (tp.isCreative() || tp.isSpectator())) {
            return false;
        }
        if (!isValidTarget(target)) {
            return false;
        }
        if (!allowDueling && (DuelTag.isDueling(target) || ArenaFreeze.isFrozen(target.getUUID()))) {
            return false;
        }
        if (attacker == target) {
            // 保留显式自伤（如特定自伤效果）不被误拦
            return true;
        }

        ServerPlayer attackerPlayer = resolveAttackerPlayer(attacker);
        UUID attackerOwnerId = resolveAttackerOwnerUuid(attacker, attackerPlayer);

        // 召唤物 / 投射物等不误伤主人本人
        if (attacker != null && attackerOwnerId != null && attackerOwnerId.equals(target.getUUID())) {
            return false;
        }

        // PvP 与队伍校验
        if (target instanceof ServerPlayer tp) {
            if (attackerPlayer != null && attackerPlayer != tp) {
                if (attackerPlayer.server != null && !attackerPlayer.server.isPvpAllowed()) {
                    return false;
                }
                if (!attackerPlayer.canHarmPlayer(tp)) {
                    return false;
                }
            } else if (attackerOwnerId != null && !attackerOwnerId.equals(tp.getUUID())) {
                if (tp.server != null && !tp.server.isPvpAllowed()) {
                    return false;
                }
            }
        }

        // 同主驯服宠物 / OwnableEntity / 同主车万女仆保护
        if (attackerPlayer != null || attackerOwnerId != null) {
            if (target instanceof TamableAnimal ta) {
                if ((attackerPlayer != null && ta.isOwnedBy(attackerPlayer))
                        || (attackerOwnerId != null && attackerOwnerId.equals(ta.getOwnerUUID()))) {
                    return false;
                }
            }
            if (target instanceof OwnableEntity oe) {
                if (attackerOwnerId != null && attackerOwnerId.equals(oe.getOwnerUUID())) {
                    return false;
                }
            }
            if (attackerOwnerId != null && isOwnedTouhouMaid(target, attackerOwnerId)) {
                return false;
            }
        }

        return true;
    }

    @Nullable
    private static ServerPlayer resolveAttackerPlayer(@Nullable Entity attacker) {
        if (attacker == null) {
            return null;
        }
        Entity current = attacker;
        for (int depth = 0; depth < 3 && current != null; depth++) {
            if (current instanceof ServerPlayer sp) {
                return sp;
            }
            if (current instanceof Projectile projectile) {
                Entity owner = projectile.getOwner();
                if (owner == current) {
                    return null;
                }
                current = owner;
                continue;
            }
            if (current instanceof TentacleEntity tentacle) {
                return tentacle.getOwnerPlayer();
            }
            if (current instanceof YouthMountEntity mount) {
                LivingEntity ctrl = mount.getControllingPassenger();
                if (ctrl instanceof ServerPlayer sp) {
                    return sp;
                }
                return lookupOnlinePlayer(mount, mount.getOwnerUuid().orElse(null));
            }
            if (current instanceof OwnableEntity ownable) {
                LivingEntity owner = ownable.getOwner();
                if (owner instanceof ServerPlayer sp) {
                    return sp;
                }
                return lookupOnlinePlayer(current, ownable.getOwnerUUID());
            }
            return null;
        }
        return null;
    }

    @Nullable
    private static UUID resolveAttackerOwnerUuid(@Nullable Entity attacker, @Nullable ServerPlayer resolvedPlayer) {
        if (resolvedPlayer != null) {
            return resolvedPlayer.getUUID();
        }
        if (attacker == null) {
            return null;
        }
        Entity current = attacker;
        for (int depth = 0; depth < 3 && current != null; depth++) {
            if (current instanceof Player p) {
                return p.getUUID();
            }
            if (current instanceof Projectile projectile) {
                Entity owner = projectile.getOwner();
                if (owner == current) {
                    return null;
                }
                current = owner;
                continue;
            }
            if (current instanceof TentacleEntity tentacle) {
                return tentacle.getOwnerUuid();
            }
            if (current instanceof YouthMountEntity mount) {
                return mount.getOwnerUuid().orElse(null);
            }
            if (current instanceof OwnableEntity ownable) {
                return ownable.getOwnerUUID();
            }
            return null;
        }
        return null;
    }

    @Nullable
    private static ServerPlayer lookupOnlinePlayer(Entity context, @Nullable UUID uuid) {
        if (context == null || uuid == null || !(context.level() instanceof ServerLevel sl)
                || sl.getServer() == null) {
            return null;
        }
        return sl.getServer().getPlayerList().getPlayer(uuid);
    }

    /** 软联动判断目标是否为归属指定 owner 的车万女仆（零硬依赖）。 */
    private static boolean isOwnedTouhouMaid(LivingEntity target, UUID ownerId) {
        if (!TouhouLittleMaidCompat.isMaid(target)) {
            return false;
        }
        if (target instanceof OwnableEntity ownable) {
            UUID maidOwner = ownable.getOwnerUUID();
            if (maidOwner != null) {
                return ownerId.equals(maidOwner);
            }
        }
        try {
            java.lang.reflect.Method m = target.getClass().getMethod("getOwnerUUID");
            Object res = m.invoke(target);
            if (res instanceof UUID maidOwner) {
                return ownerId.equals(maidOwner);
            }
        } catch (ReflectiveOperationException ignored) {
            // 反射不可用时继续尝试 NBT 兜底
        }
        try {
            CompoundTag nbt = new CompoundTag();
            target.saveWithoutId(nbt);
            if (nbt.hasUUID("Owner")) {
                return ownerId.equals(nbt.getUUID("Owner"));
            }
            if (nbt.contains("OwnerUUID")) {
                return ownerId.toString().equalsIgnoreCase(nbt.getString("OwnerUUID"));
            }
        } catch (RuntimeException ignored) {
            // 兜底失败时按非同主处理
        }
        return false;
    }
}
