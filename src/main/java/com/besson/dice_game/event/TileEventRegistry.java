package com.besson.dice_game.event;

import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.ArenaDamage;
import com.besson.dice_game.combat.duel.DuelTag;
import com.besson.dice_game.event.TileEvents.Type;
import com.besson.dice_game.util.GameClock;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * 事件类型 → 效果实现的注册表。
 *
 * <p><b>性能约定</b>：{@link EnumMap}（枚举键，数组索引实现，无哈希开销），
 * 静态块一次性注册，热路径只做一次 {@code get}。与 {@code tile/TileRegistry} 同构。</p>
 *
 * <p>查表链路：{@code TileEvents.apply} → {@code get(type)} → {@code null} 判定 →
 * {@code action.run(level, players, trigger)}。{@code EnumMap.get} 是一次
 * {@code ordinal()} + 数组下标 + {@code null} 判定，比原来 javac 生成的
 * {@code tableswitch}（0..14 跳转表）少一次跳转表间接寻址，且新增事件不需要
 * 重新排布跳转表。</p>
 *
 * <p>线程：静态块在类初始化时跑完，之后 {@code TABLE} 只读；{@code EnumMap} 的读操作
 * 无锁安全，服务端主线程并发读没有问题（事件结算全在主线程，与迁移前一致）。</p>
 *
 * <p>登记顺序 = {@link Type} 的声明顺序，便于与迁移前的 switch 逐条对照
 * （两者语义无关，{@code EnumMap} 内部按 {@code ordinal()} 定位）。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class TileEventRegistry {

    private static final Map<TileEvents.Type, TileEventAction> TABLE =
            new EnumMap<>(TileEvents.Type.class);

    /**
     * § 卡牌黑洞延时队列（事件驱动，禁止 TickTask）。
     *
     * <p>每项 = 到期 gameTime + 待处理玩家 UUID 列表。入队 O(1)，tick 时队列空即 return
     * （无每 tick 全扫开销）；到期才逐个 {@link TileEvents#removeRandomCard}。</p>
     */
    private static final ArrayDeque<long[]> CARD_WIPE_DUE = new ArrayDeque<>();
    private static final ArrayDeque<List<UUID>> CARD_WIPE_WHO = new ArrayDeque<>();

    /** 拥挤通道（CROWD）延时队列条目：到期 gameTime + 触发维度键（不持有过期 Level/Player 引用）。 */
    private record CrowdTask(long dueTick, ResourceKey<Level> dimension) {
    }

    /** 拥挤通道延时队列（与 CARD_WIPE 同构，替代误用的 TickTask(20, ...)，停服可清理）。 */
    private static final ArrayDeque<CrowdTask> CROWD_QUEUE = new ArrayDeque<>();

    private TileEventRegistry() {
    }

    public static void register(TileEvents.Type type, TileEventAction action) {
        TABLE.put(type, action);
    }

    /** 查表；未注册返回 {@code null}（调用方按「无效果」处理）。 */
    public static TileEventAction get(TileEvents.Type type) {
        return TABLE.get(type);
    }

    /** 已登记的事件数量（自检用） */
    public static int size() {
        return TABLE.size();
    }

    // ------------------------------------------------------------------
    // § CARD_WIPE 延时调度（ServerTickEvent.Post + 到期 gameTime，替代 TickTask）
    // ------------------------------------------------------------------

    /** 把一批玩家排进「20 tick（1 秒）后随机删 1 张卡」的到期队列。 */
    private static void scheduleCardWipe(int delayTicks, List<ServerPlayer> players) {
        List<UUID> who = new java.util.ArrayList<>(players.size());
        for (ServerPlayer p : players) {
            who.add(p.getUUID());
        }
        CARD_WIPE_DUE.addLast(new long[]{GameClock.now() + delayTicks});
        CARD_WIPE_WHO.addLast(who);
    }

    /** 把一次「拥挤通道」延迟排进 ServerTickEvent 队列（到期时重新获取当前合法在线玩家）。 */
    private static void scheduleCrowd(int delayTicks, ResourceKey<Level> dimension) {
        if (dimension == null) {
            return;
        }
        CROWD_QUEUE.addLast(new CrowdTask(GameClock.now() + delayTicks, dimension));
    }

    /** 每 tick 检查一次到期队列；全部为空直接返回（无开销）。 */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (CARD_WIPE_DUE.isEmpty() && CROWD_QUEUE.isEmpty()) {
            return;
        }
        long now = GameClock.now();
        var server = event.getServer();
        while (!CARD_WIPE_DUE.isEmpty() && CARD_WIPE_DUE.peekFirst()[0] <= now) {
            CARD_WIPE_DUE.pollFirst();
            List<UUID> who = CARD_WIPE_WHO.pollFirst();
            if (who == null) {
                continue;
            }
            for (UUID id : who) {
                ServerPlayer p = server.getPlayerList().getPlayer(id);
                if (p != null && p.isAlive() && !p.isRemoved()) {
                    TileEvents.removeRandomCard(p);
                }
            }
        }
        while (!CROWD_QUEUE.isEmpty() && CROWD_QUEUE.peekFirst().dueTick() <= now) {
            CrowdTask task = CROWD_QUEUE.pollFirst();
            ServerLevel targetLevel = server.getLevel(task.dimension());
            if (targetLevel == null) {
                continue;
            }
            // 到期时重新采样当前在线、存活、非创造、非旁观、非决斗玩家
            List<ServerPlayer> current = new java.util.ArrayList<>();
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                if (p != null && p.isAlive() && !p.isRemoved()
                        && !p.isCreative() && !p.isSpectator()
                        && !DuelTag.isDueling(p)) {
                    current.add(p);
                }
            }
            if (!current.isEmpty()) {
                TileEvents.crowdTeleport(targetLevel, current);
            }
        }
    }

    /** 停服：清空待执行的延时事件队列，避免跨存档残留。 */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        CARD_WIPE_DUE.clear();
        CARD_WIPE_WHO.clear();
        CROWD_QUEUE.clear();
    }

    static {
        // 急行：全体获得「双骰」与疾行状态同步
        register(Type.RUSH, (level, players, trigger) ->
                players.forEach(p -> {
                    EventStatus.setDoubleDice(p, true);
                    com.besson.dice_game.tile.DiceMods.setHurryPending(p, true);
                    com.besson.dice_game.chip.layer.ChipLayerSync.push(p);
                }));

        // 剧毒：全体 1 点星斗伤害 + 中毒（时长读配置 POISON_SECONDS，默认 8 秒）
        register(Type.POISON, (level, players, trigger) -> {
            for (ServerPlayer p : players) {
                ArenaDamage.apply(p, null, 1);
                p.addEffect(new MobEffectInstance(MobEffects.POISON,
                        20 * com.besson.dice_game.Config.i(
                                com.besson.dice_game.Config.POISON_SECONDS, 8), 0));
            }
        });

        // 天使：全体回 4 生命 + 生命恢复 10 秒
        register(Type.ANGEL, (level, players, trigger) -> players.forEach(TileEvents::heal));

        // 平地惊雷：在每个合法玩家位置召唤原版落雷（跳过旁观/创造/决斗/死亡玩家）
        register(Type.QUAKE, (level, players, trigger) -> {
            for (ServerPlayer p : players) {
                if (p == null || !p.isAlive() || p.isRemoved()
                        || p.isCreative() || p.isSpectator()
                        || DuelTag.isDueling(p)) {
                    continue;
                }
                // 用玩家自己的维度：多人分处不同维度时，落雷必须落在各自的世界里
                net.minecraft.server.level.ServerLevel pl = p.serverLevel();
                LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(pl);
                if (bolt == null) {
                    continue;
                }
                var strike = TileEvents.strikePos(pl, p.blockPosition());
                bolt.moveTo(Vec3.atBottomCenterOf(strike));
                pl.addFreshEntity(bolt);
            }
        });

        // 卡牌抹除：延迟 20 tick（1 秒）后每人随机删 1 张卡
        // § 事件驱动延时（禁止 TickTask）：入到期队列，由 onServerTick 按 gameTime 到期执行。
        register(Type.CARD_WIPE, (level, players, trigger) -> scheduleCardWipe(20, players));

        // 大酬宾：全体获得 2 次商店折扣次数
        register(Type.SALE, (level, players, trigger) -> players.forEach(p ->
                com.besson.dice_game.shop.ShopManager.grantSaleBonus(p, 2)));

        // 集中传送（拥挤通道）：延迟 20 tick（1 秒）后传送，走 ServerTickEvent 队列（停服可清理）
        register(Type.CROWD, (level, players, trigger) -> scheduleCrowd(20, level.dimension()));

        // 天降好礼：每人 1 张随机卡 + 10 金币（定值）
        register(Type.DROP, (level, players, trigger) -> {
            for (ServerPlayer p : players) {
                TileEvents.giveRandomCard(p);
                com.besson.dice_game.data.Coins.add(p, 10);
            }
            // role_16 黑市掌权人被动来源 C：事件给卡也算「使其他玩家获得卡牌」→ 触发者是黑市则 +1。
            com.besson.dice_game.data.role.BlackMarketBossAdapter.onEventGrantedBy(
                    trigger, players, "天降好礼");
        });

        // 战斗狂欢：每人 1 张「特大攻击」牌
        register(Type.BATTLE_JOY, (level, players, trigger) -> {
            for (ServerPlayer p : players) {
                var holder = DiceGameMod.CARDS.get(DiceGameMod.CARDS_KEY_ATTACK_XL);
                if (holder != null) {
                    TileEvents.give(p, new ItemStack(holder.get()));
                }
            }
        });

        // 雷暴：恢复原版雷暴天气 + 全体「雷暴将至」60 秒 + 1 张随机卡
        register(Type.THUNDER, (level, players, trigger) -> {
            // 恢复原版雷暴天气（保留原版随机落雷机制）
            level.setWeatherParameters(0, 6000, true, true);
            // 所有玩家获得「雷暴将至」60 秒（每 10 秒 50% 落雷）+ 一张随机卡
            for (ServerPlayer p : players) {
                p.addEffect(new MobEffectInstance(
                        DiceGameMod.LIGHTNING_STORM, 1200, 0));
                TileEvents.giveRandomCard(p);
            }
            // role_16 黑市掌权人被动来源 C：雷暴预警给卡也算「使其他玩家获得卡牌」→ 触发者是黑市则 +1。
            com.besson.dice_game.data.role.BlackMarketBossAdapter.onEventGrantedBy(
                    trigger, players, "雷暴预警");
        });

        // 蓄力完毕：全体获得「蓄力完毕」印记（攻击力 +5，近战命中一次或决斗结束后消耗）
        register(Type.RED, (level, players, trigger) -> {
            for (ServerPlayer p : players) {
                com.besson.dice_game.mobeffect.ChargeReady.apply(p);
            }
        });

        // 钱包警告：随机玩家 5 米范围内生成 1 只小偷，重复 2 次（使用目标自身维度，避免跨维误刷）
        register(Type.RACCOON, (level, players, trigger) -> {
            if (players == null || players.isEmpty()) {
                return;
            }
            for (int i = 0; i < 2; i++) {
                ServerPlayer target = players.get(TileEvents.RNG.nextInt(players.size()));
                if (target != null && target.isAlive() && !target.isRemoved()) {
                    TileEvents.spawnRaccoonNear(target.serverLevel(), target, 5.0D);
                }
            }
        });

        // 神赐：全体获得「神赐」buff 10 秒
        register(Type.DIVINE, (level, players, trigger) -> {
            for (ServerPlayer p : players) {
                p.addEffect(new MobEffectInstance(DiceGameMod.DIVINE, 200, 0));
            }
        });

        // 取长补短：血最少的回 6，血最多的掉 6
        register(Type.COMPLEMENT, (level, players, trigger) -> TileEvents.complement(players));

        // 秘密调查（A6 实装）：触发者 + 匿行侦探隐身；匿行侦探标记周围生物并发 1 张战斗牌
        register(Type.SECRET_INVEST, TileEvents::secretInvest);

        // #16 筹码折扣：全体在线玩家永久 +1 筹码免费刷新次数，且下次购买筹码总价 -5（可按次排队）
        register(Type.CHIP_DISCOUNT, (level, players, trigger) -> {
            for (ServerPlayer p : players) {
                com.besson.dice_game.shop.ChipShopManager.grantDiscountEvent(p);
            }
        });

        // #17 金币炸弹：触发者本人获得 180 秒「金币炸弹」Buff（首次无来源）
        register(Type.COIN_BOMB, (level, players, trigger) -> {
            ServerPlayer target = trigger != null ? trigger : (players.isEmpty() ? null : players.get(0));
            if (target != null) {
                com.besson.dice_game.mobeffect.CoinBombTracker.applyInitial(target);
            }
        });
    }
}
