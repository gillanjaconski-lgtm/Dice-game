package com.besson.dice_game.combat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.affix.WuxingRules;
import com.besson.dice_game.data.CoinSoundQueue;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.data.DamageTracker;
import com.besson.dice_game.mobeffect.Marks;

/**
 * 星斗伤害 → 星币结算。
 *
 * <p><b>规则（用户裁定）</b></p>
 * <ul>
 *   <li>只有「星斗伤害」打死非玩家生物才给币，其余死法一律不给——整个模组只认这一个口径。</li>
 *   <li>币量按伤害折算：{@code ceil(个人伤害 / 2.5)}，每人保底 1 枚（参与奖）。</li>
 *   <li>总量上限 {@code ceil(生物生命上限 / 2.5)}，多人分账时按伤害占比分摊。</li>
 *   <li>伤害可以溢出（20 血怪被一拳打 200）：溢出部分照样计入占比，上限兜住总量。</li>
 *   <li>记录 2 分钟没更新就过期（{@link DamageTracker#EXPIRE_MS}）。</li>
 * </ul>
 *
 * <p><b>为什么在 {@link LivingDamageEvent.Pre} 记账</b>：{@code Pre} 里拿到的
 * {@code getNewDamage()} 是「扣掉黄心之前」的伤害，怪物带伤害吸收时不会因为盾吃掉伤害而少算；
 * 而 {@code Pre} 阶段 {@code getReduction(ABSORPTION)} 恒为 0（原版 javadoc 明确写的），
 * 所以这里只取 {@code getNewDamage()}，不去碰吸收值。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ArenaKillReward {

    /** 多少点伤害换 1 枚星币 */
    public static final float DAMAGE_PER_COIN = 2.5F;

    /** 清扫间隔（tick）：1 秒一次就够，没必要每 tick 遍历 */
    private static final int SWEEP_INTERVAL_TICKS = 20;

    private static int sweepTimer;

    /** 空闲自停：没有待结算的伤害记录时连 tick 回调都直接 return */
    private static final com.besson.dice_game.util.TickGate GATE =
            new com.besson.dice_game.util.TickGate("kill-reward");

    private ArenaKillReward() {
    }

    /** 记账：只记「玩家用星斗伤害打非玩家生物」 */
    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onDamagePre(LivingDamageEvent.Pre event) {
        LivingEntity target = event.getEntity();
        if (target instanceof Player) {
            // 玩家之间不给币：PvP 的产出是「击杀转移」，走 CoinDeathPenalty
            return;
        }
        if (!ArenaDamage.isArena(event.getSource())) {
            return;
        }
        if (!(event.getSource().getEntity() instanceof ServerPlayer attacker)) {
            return;
        }
        DamageTracker.record(target.getUUID(), attacker.getUUID(), event.getNewDamage());
        GATE.arm();
    }

    /** 结算：死了才给币 */
    @SubscribeEvent
    public static void onLivingDeath(LivingDeathEvent event) {
        LivingEntity dead = event.getEntity();
        if (dead instanceof Player) {
            return;
        }
        DamageTracker.DamageRecord rec = DamageTracker.getRecord(dead.getUUID());
        if (rec == null) {
            return;
        }
        int deadMarks = Marks.layers(dead);
        try {
            if (!ArenaDamage.isArena(event.getSource())) {
                // 不是星斗伤害打死的（摔死、别的模组、普通剑砍）→ 不给币，记录作废
                return;
            }
            distribute(dead, rec, deadMarks);
        } finally {
            DamageTracker.clear(dead.getUUID());
        }
    }

    /** 生物离开世界（被移除/换维度）：记录作废，避免 UUID 复用时串账 */
    @SubscribeEvent
    public static void onEntityLeave(EntityLeaveLevelEvent event) {
        if (event.getEntity() instanceof LivingEntity && !(event.getEntity() instanceof Player)) {
            DamageTracker.clear(event.getEntity().getUUID());
        }
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        // 延迟金币提示音：队列为空时零成本（isEmpty 一次判断），有声音才进 tick
        if (!CoinSoundQueue.isEmpty()) {
            CoinSoundQueue.tick(event.getServer());
        }
        if (GATE.asleep()) {
            return;
        }
        if (++sweepTimer < SWEEP_INTERVAL_TICKS) {
            return;
        }
        sweepTimer = 0;
        DamageTracker.sweepExpired();
        GATE.finish(DamageTracker.size() > 0);
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        DamageTracker.clearAll();
        CoinSoundQueue.clear();
        sweepTimer = 0;
    }

    // ================= 发放 =================

    private static void distribute(LivingEntity dead, DamageTracker.DamageRecord rec, int deadMarks) {
        // 魔物触手是召唤物，被击杀不掉星币（不给击杀者奖励，符合召唤物定位）
        if (dead instanceof com.besson.dice_game.mob.TentacleEntity) {
            return;
        }
        MinecraftServer server = dead.level() instanceof ServerLevel sl ? sl.getServer() : dead.getServer();
        if (server == null) {
            return;
        }
        // 上限：生命上限 / 2.5（向上取整，至少 1）
        int cap = Math.max(1, (int) Math.ceil(dead.getMaxHealth() / DAMAGE_PER_COIN));

        List<Map.Entry<UUID, Float>> shares = new ArrayList<>(rec.contributions().entrySet());
        // 伤害高的先分，剩下的零头给后面的人
        shares.sort((a, b) -> Float.compare(b.getValue(), a.getValue()));

        int[] payout = new int[shares.size()];
        int baseTotal = 0;
        for (int i = 0; i < shares.size(); i++) {
            payout[i] = Math.max(1, (int) Math.ceil(shares.get(i).getValue() / DAMAGE_PER_COIN));
            baseTotal += payout[i];
        }
        if (baseTotal > cap) {
            payout = proportion(shares, cap);
        }

        for (int i = 0; i < shares.size(); i++) {
            int coins = payout[i];
            if (coins <= 0) {
                continue;
            }
            ServerPlayer player = server.getPlayerList().getPlayer(shares.get(i).getKey());
            if (player == null) {
                continue;
            }
            // 钱立刻到手，但提示音压到尸体消失时再响（§122：击杀音效会盖住金币声）
            // §135：技能卡的金币加成只作用在产出侧
            coins = Coins.scaled(player, coins);
            // §135 悬赏：尸体身上有悬赏 → 击杀者额外 +3。
            // ⚠ 结算顺序（用户裁定）：+3 先并入「本次获得的金币基础」，再一起吃赏金加成 ——
            //   即 applyBounty(base + 3)，而不是 applyBounty(base) + 3。
            // 旧文案「悬赏令再乘 1 + 10% × 层数」已废弃（悬赏 buff 不叠层，文案里的「赏金」
            // 指玩家赏金体系层数，与悬赏药水层数不是一回事）：这里仍只加固定 +3、不读悬赏令筹码，
            // 倍率只由下面的 BountyFormula 统一给。
            if (com.besson.dice_game.mobeffect.Bounty.has(dead)) {
                coins += com.besson.dice_game.mobeffect.Bounty.KILL_COINS;
            }
            // 五行·火生土：击杀带标记目标按标记层数额外获得金币，先并入基础再吃赏金加成
            if (deadMarks > 0 && WuxingRules.hasFireToEarth(player)) {
                coins += deadMarks;
            }
            // §B1 赏金：每层 +10% 星币（本方法只在「星斗伤害击杀生物」时进来，
            // 口径天然满足「不含玩家」；向上取整，避免 1 层时收益为 0）
            // 公式统一走 BountyFormula，别再在这里手写倍率算式
            coins = com.besson.dice_game.data.BountyFormula.apply(player, coins);
            Coins.addQuiet(player, coins);
            CoinSoundQueue.schedule(player, coins, CoinSoundQueue.KILL_DELAY_TICKS);
            // 成就「第一桶金」：首次用星斗伤害击杀生物拿到金币
            com.besson.dice_game.adv.Achievements.award(player, "first_coin", "coin");
            // §B1 筹码 S5：击杀结算（击杀回血/回层/额外掉落都挂这里）
            com.besson.dice_game.chip.ability.ChipEngine.dispatch(
                    com.besson.dice_game.chip.ability.ChipPhase.S5_KILL, player, dead);
            DiceGameMod.LOGGER.debug("[星币] {} 击杀 {} 获得 {} 星币（伤害 {}）",
                    player.getName().getString(), dead.getName().getString(), coins,
                    shares.get(i).getValue());
        }
    }

    /** 超额时按伤害占比分摊，每人至少 1 枚，最后一个拿剩余 */
    private static int[] proportion(List<Map.Entry<UUID, Float>> shares, int cap) {
        int n = shares.size();
        int[] payout = new int[n];
        float remainingBudget = cap;
        float remainingDamage = 0.0F;
        for (Map.Entry<UUID, Float> e : shares) {
            remainingDamage += e.getValue();
        }
        for (int i = 0; i < n; i++) {
            float damage = shares.get(i).getValue();
            if (i == n - 1) {
                // 末位只能拿「剩余预算」，不能再 Math.max(1,…)：前面已按人头各留 1 枚后，
                // 剩余预算可能已经 <1，硬塞 1 枚会让总量突破 cap。
                payout[i] = Math.max(0, (int) remainingBudget);
                break;
            }
            int share = (int) Math.ceil(remainingBudget * damage / Math.max(0.0001F, remainingDamage));
            share = Math.max(1, Math.min(share, (int) remainingBudget - (n - 1 - i)));
            payout[i] = share;
            remainingBudget -= share;
            remainingDamage -= damage;
        }
        return payout;
    }

    /** 供其它模块查询「这个伤害来源算不算星斗伤害」 */
    public static boolean isArenaSource(DamageSource source) {
        return ArenaDamage.isArena(source);
    }
}
