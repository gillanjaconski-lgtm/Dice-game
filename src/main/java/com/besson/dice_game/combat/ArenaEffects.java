package com.besson.dice_game.combat;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import com.besson.dice_game.combat.chase.PursuitLifecycle;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;

/**
 * 星斗场期间的药水时长记录（进场 / 战斗中新获得）。
 *
 * <p>规则：记录第一次见到该效果时的剩余时长；退出时直接改回记录值。
 * 记录同时可写入玩家持久化数据，用于战斗中掉线的情况。</p>
 */
public final class ArenaEffects {

    /** 实体 UUID → (效果 → 记录时长 tick) */
    private static final Map<UUID, Map<Holder<MobEffect>, Integer>> RECORDS = new HashMap<>();

    private static final String NBT_KEY = "dice_game_effects";

    /** 战斗期间把到期效果顶到 20 秒（星斗场单场上限），保证本场不会再到期 */
    private static final int HOLD_TICKS = 400;

    private ArenaEffects() {
    }

    /** 进场：把当前所有效果记一遍 */
    public static void snapshot(LivingEntity ent) {
        if (ent == null) {
            return;
        }
        Map<Holder<MobEffect>, Integer> map = RECORDS.computeIfAbsent(ent.getUUID(), k -> new HashMap<>());
        for (MobEffectInstance inst : ent.getActiveEffects()) {
            if (PursuitLifecycle.isPursuit(inst.getEffect())) continue;
            map.putIfAbsent(inst.getEffect(), inst.getDuration());
        }
    }

    /** 战斗中新获得的效果：立刻记录一次（已有记录不覆盖） */
    public static void recordNew(LivingEntity ent, MobEffectInstance inst) {
        if (ent == null || inst == null || PursuitLifecycle.isPursuit(inst.getEffect())) {
            return;
        }
        RECORDS.computeIfAbsent(ent.getUUID(), k -> new HashMap<>())
                .putIfAbsent(inst.getEffect(), inst.getDuration());
    }

    /**
     * 战斗期间药水到期：把剩余时长顶到 20 秒并同步给客户端。
     *
     * <p>只截一次就够：重置后的时长大于本场剩余时间，不会再触发 Expired。</p>
     */
    public static void hold(LivingEntity ent, MobEffectInstance inst) {
        if (ent == null || inst == null || PursuitLifecycle.isPursuit(inst.getEffect())) {
            return;
        }
        // 这里不补记录：进场时 snapshot、战斗中新增由 MobEffectEvent.Added 记录，
        // 故意不在「已到期（duration≈0）」的实例上留记录，否则退出时会被改回 0。
        MobEffectInstance renew = new MobEffectInstance(inst.getEffect(), HOLD_TICKS,
                inst.getAmplifier(), inst.isAmbient(), inst.isVisible(), inst.showIcon());
        try {
            ent.getActiveEffectsMap().put(inst.getEffect(), renew);
        } catch (UnsupportedOperationException ignored) {
            return;   // 只读视图 → 放弃刷新，效果会正常移除
        }
        push(ent, renew);
    }

    /**
     * 把一条效果的当前状态同步给客户端。
     *
     * <p>直接改 {@code getActiveEffectsMap()} 不会发包，客户端 HUD 里的图标会提前消失，
     * 服务端却还留着 —— 这里补一次更新包，让两端看到同一份时长。</p>
     */
    private static void push(LivingEntity ent, MobEffectInstance inst) {
        if (!(ent.level() instanceof ServerLevel level)) {
            return;
        }
        level.getChunkSource().broadcastAndSend(ent,
                new ClientboundUpdateMobEffectPacket(ent.getId(), inst, true));
    }

    public static boolean isTracked(UUID id) {
        return RECORDS.containsKey(id);
    }

    /** 退出：把时长改回记录值 */
    public static void restore(LivingEntity ent) {
        if (ent == null) {
            return;
        }
        Map<Holder<MobEffect>, Integer> map = RECORDS.remove(ent.getUUID());
        if (map == null || map.isEmpty()) {
            return;
        }
        var active = ent.getActiveEffectsMap();
        for (var entry : new java.util.ArrayList<>(active.entrySet())) {
            if (PursuitLifecycle.isPursuit(entry.getKey())) continue;
            Integer want = map.get(entry.getKey());
            if (want == null || want <= 0) {
                continue;
            }
            MobEffectInstance inst = entry.getValue();
            if (inst.getDuration() == want) {
                continue;
            }
            try {
                MobEffectInstance renew = new MobEffectInstance(entry.getKey(), want,
                        inst.getAmplifier(), inst.isAmbient(), inst.isVisible(), inst.showIcon());
                active.put(entry.getKey(), renew);
                push(ent, renew);
            } catch (UnsupportedOperationException ex) {
                return;
            }
        }
    }

    public static void clear(UUID id) {
        RECORDS.remove(id);
    }

    // ------------------------------------------------------------------
    // 掉线续存
    // ------------------------------------------------------------------

    /** 把该玩家的记录写进持久化数据 */
    public static void saveTo(net.minecraft.world.entity.player.Player player) {
        Map<Holder<MobEffect>, Integer> map = RECORDS.get(player.getUUID());
        CompoundTag tag = new CompoundTag();
        if (map != null) {
            for (var e : map.entrySet()) {
                if (PursuitLifecycle.isPursuit(e.getKey())) continue;
                ResourceLocation id = BuiltInRegistries.MOB_EFFECT.getKey(e.getKey().value());
                if (id != null) {
                    tag.putInt(id.toString(), e.getValue());
                }
            }
        }
        player.getPersistentData().put(NBT_KEY, tag);
    }

    /** 上线：读取并改回记录时长 */
    public static void loadFrom(net.minecraft.world.entity.player.Player player) {
        CompoundTag data = player.getPersistentData();
        if (!data.contains(NBT_KEY)) {
            return;
        }
        CompoundTag tag = data.getCompound(NBT_KEY);
        data.remove(NBT_KEY);
        RECORDS.remove(player.getUUID());   // 旧记录已在 NBT 里，内存副本清掉避免残留
        var active = player.getActiveEffectsMap();
        for (String key : tag.getAllKeys()) {
            ResourceLocation id = ResourceLocation.tryParse(key);
            if (id == null) {
                continue;
            }
            int ticks = tag.getInt(key);
            if (ticks <= 0) {
                continue;
            }
            var holder = BuiltInRegistries.MOB_EFFECT.getHolder(ResourceKey.create(Registries.MOB_EFFECT, id));
            if (holder.isEmpty() || PursuitLifecycle.isPursuit(holder.get())) {
                continue;
            }
            MobEffectInstance inst = active.get(holder.get());
            if (inst == null) {
                continue;   // 玩家身上已经没有这个效果
            }
            try {
                MobEffectInstance renew = new MobEffectInstance(holder.get(), ticks,
                        inst.getAmplifier(), inst.isAmbient(), inst.isVisible(), inst.showIcon());
                active.put(holder.get(), renew);
                push(player, renew);
            } catch (UnsupportedOperationException ex) {
                return;
            }
        }
    }
}
