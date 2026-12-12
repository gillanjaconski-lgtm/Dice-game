package com.besson.dice_game.tile;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnPlacementTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.CardDef;
import com.besson.dice_game.card.CardDefs;
import com.besson.dice_game.combat.ArenaFreeze;
import com.besson.dice_game.combat.ArenaStateSync;
import com.besson.dice_game.combat.CombatCooldowns;
import com.besson.dice_game.combat.TargetRule;
import com.besson.dice_game.combat.TargetScopes;
import com.besson.dice_game.combat.TargetSessions;
import com.besson.dice_game.combat.duel.DuelTag;
import com.besson.dice_game.data.Coins;

/**
 * 地块效果的具体执行。
 *
 * <p>规则以 {@code 素材\计划文本\企划.txt} 的「格子效果」一节为准（175–199 行）。</p>
 *
 * <p><b>A9 起改为「注册表 + 函数接口」派发</b>：{@link #apply} 只剩一次
 * {@link TileRegistry#get} 查表 + 一次 {@link TileAction#run} 调用，
 * 12 种地块的登记在 {@link TileRegistry} 的静态块里（和筹码 {@code ChipAbilities}
 * 一个写法）。新增地块只加一行 {@code register(...)}，本类的派发代码不再变动。</p>
 *
 * <p>本类保留的是各效果的**实现体**（{@code teleport} / {@code assault} / …）；
 * 它们从 {@code private} 放宽到包内可见，供 {@link TileRegistry} 的 lambda 直接调用，
 * 逻辑一行未改。</p>
 */
public final class TileEffects {

    private static final Random RNG = new Random();

    /** 传送门：半径（格） */
    private static final int TELEPORT_RADIUS = 50;
    /** 怪物格：小浣熊的生成半径（格） */
    private static final double MONSTER_RADIUS = 6.0;
    /** 突袭统一无限范围，允许玩家与生物、排除自身。 */
    private static final TargetRule ASSAULT_TARGETS = TargetRule.unlimited(
            TargetSessions.KIND_ANY, (sp, target) -> true);
    /** 突击门：传送后的免疫时长（毫秒，H1：1 秒） */
    private static final long ASSAULT_IMMUNITY_TICKS = 20L;   // 1 秒（★ tick 口径）
    /** 落点搜索次数 */
    private static final int SPOT_ATTEMPTS = 96;
    /** 意外之财：随机数额池 */
    private static final int[] COIN_POOL = {5, 6, 7, 10, 15};
    /** 治疗格：生命恢复 2 持续 2 秒 */
    private static final int HEAL_REGEN_TICKS = 40;

    /** 执行结果：是否需要再掷（疾行）+ 附加展示文本 */
    public record Outcome(boolean reroll, String note) {

        /** 无附加语义的结算结果（绝大多数地块） */
        public static final Outcome NONE = new Outcome(false, null);
    }

    private TileEffects() {
    }

    public static Outcome apply(ServerPlayer player, TileEffect effect) {
        return apply(player, effect, false);
    }

    /**
     * 执行一个地块效果。
     *
     * <p>A9：原来的 12 个 case 已迁到 {@link TileRegistry}，这里只做「查表 → 调用」。
     * 回传值由 {@link TileContext} 的可变输出字段携带，调用后打包成 {@link Outcome}
     * ——与迁移前 switch 各分支 {@code return new Outcome(...)} 的语义逐字等价。</p>
     *
     * @param fromRandom 是否来自「项目 5 的随机地块」（商店格据此加送一张随机效果牌）
     */
    public static Outcome apply(ServerPlayer player, TileEffect effect, boolean fromRandom) {
        DiceGameMod.LOGGER.info("[地块] 触发 {}{}", effect.label(), fromRandom ? "（随机地块）" : "");
        TileAction action = TileRegistry.get(effect);
        if (action == null) {
            return Outcome.NONE;   // 未注册：无效果（与原 default 分支一致）
        }
        TileContext ctx = new TileContext(effect, fromRandom);
        action.run(player, ctx);
        // role_15 清扫机器人被动：骰点踩到「疾行格」（HASTE）→ 重置主动技能冷却。
        // 放在这里（而不是 TileRegistry 的 HASTE lambda 里）是因为主线与岔路支线的疾行格
        // 都经由本方法派发，一处接入即可全覆盖；适配器内部自行判「是否装备清扫机器人」。
        if (effect == TileEffect.HASTE) {
            com.besson.dice_game.data.role.SweeperSkillAdapter.onHasteTile(player);
        }
        if (!ctx.reroll() && ctx.noteText() == null) {
            return Outcome.NONE;
        }
        return new Outcome(ctx.reroll(), ctx.noteText());
    }

    // ------------------------------------------------------------------
    // 传送门：50 格内随机安全位置（企划 176）
    // ------------------------------------------------------------------

    static void teleport(ServerPlayer player) {
        if (player == null || DuelTag.isDueling(player)) {
            return;
        }
        ServerLevel level = player.serverLevel();
        BlockPos spot = findSafeSpot(level, player.position(), TELEPORT_RADIUS, EntityType.PLAYER);
        if (spot == null) {
            DiceGameMod.LOGGER.warn("[地块] 传送失败：{} 格内未找到安全位置", TELEPORT_RADIUS);
            player.displayClientMessage(Component.literal(com.besson.dice_game.data.Lang.t("text.dice_game.tileeffects.1")), true);
            return;
        }
        // 2026-11-16：落点在这里一次算完（下面不再重算），只把「传送」这一步延后 1 秒。
        // 起点记在排队时刻：1 秒内玩家还能走动，但「落点被挤住就退回原位」退的是
        // 触发传送那一刻的位置 —— 这是唯一有意义的回退点，退回 1 秒后站的位置反而奇怪。
        final double ox = player.getX();
        final double oy = player.getY();
        final double oz = player.getZ();
        final float yRot = player.getYRot();
        final float xRot = player.getXRot();
        final double tx = spot.getX() + 0.5D;
        final double ty = spot.getY();
        final double tz = spot.getZ() + 0.5D;
        // 「传送·起」立刻播（在 schedule 内部），1 秒后才真正传送，落点播「传送·落」；
        // TeleportQueue.sweep 内前置拦截决斗状态，beforeTeleport 复验落点加载与碰撞安全。
        TeleportQueue.schedule(player, level, tx, ty, tz,
                yRot, xRot,
                (p, dest) -> isSafeSpot(dest, spot)
                        && dest.noCollision(p, p.getBoundingBox().move(tx - p.getX(), ty - p.getY(), tz - p.getZ())),
                p -> {
                    // 原版 randomTeleport 的兜底：落点仍被挤住就退回原位，别把人塞进方块里
                    if (!level.noCollision(p)) {
                        p.teleportTo(level, ox, oy, oz, p.getYRot(), p.getXRot());
                        DiceGameMod.LOGGER.warn("[地块] 传送落点被阻挡，已退回原位");
                    }
                });
    }

    /**
     * 按原版「这里能不能出生」的判定找落点。
     *
     * <p>做法和原版出生点一致：从中心朝随机方向抛点，用 {@link SpawnPlacementTypes#ON_GROUND}
     * 校验——下方方块是可站立的地面、该点与其上一格没有碰撞箱、不是流体、不在世界边界外；
     * 再用原版 {@code adjustSpawnPosition} 把落点压到可通行的那一格。
     * 随机半径开平方是为了让点均匀铺在圆面上，而不是全堆在中心。</p>
     */
    private static BlockPos findSafeSpot(ServerLevel level, Vec3 center, double radius,
            EntityType<?> type) {
        BlockPos origin = BlockPos.containing(center);
        for (int attempt = 0; attempt < SPOT_ATTEMPTS; attempt++) {
            double angle = RNG.nextDouble() * Math.PI * 2.0D;
            double distance = 2.0D + Math.sqrt(RNG.nextDouble()) * Math.max(0.0D, radius - 2.0D);
            int x = origin.getX() + (int) Math.round(Math.cos(angle) * distance);
            int z = origin.getZ() + (int) Math.round(Math.sin(angle) * distance);
            double dx = x - center.x;
            double dz = z - center.z;
            if (dx * dx + dz * dz > radius * radius) {
                continue;
            }
            BlockPos probe = new BlockPos(x, origin.getY(), z);
            if (!level.hasChunkAt(probe)) {
                continue;
            }
            BlockPos surface = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    new BlockPos(x, 0, z));
            BlockPos spot = SpawnPlacementTypes.ON_GROUND.adjustSpawnPosition(level, surface);
            if (level.isOutsideBuildHeight(spot) || level.isOutsideBuildHeight(spot.above())
                    || !level.hasChunkAt(spot)) {
                continue;
            }
            if (!SpawnPlacementTypes.ON_GROUND.isSpawnPositionOk(level, spot, type)) {
                continue;
            }
            return spot;
        }
        return null;
    }

    // ------------------------------------------------------------------
    // 突袭格：选一个生物，传送到它脚边（企划 177）
    // ------------------------------------------------------------------

    /**
     * 突袭格（H1 / I2）：选一个目标 → <b>立刻清除对它的决斗冷却</b> → 立刻 tp 到它脚边，
     * 落地后 1 秒内免疫伤害。
     *
     * <h3>★ 2026-12-04 · 效果调整（用户裁定）</h3>
     * <p>突袭格的核心效果改为「<b>立刻清除对选择目标的决斗冷却</b>」：原来的
     * 「传送 + 1 秒免疫 + 突击车音效 + 落点规则」全部保留（那是「怎么打过去」的流程），
     * 新增的这一步是「打不打得到」的前置——选完目标就把
     * {@link CombatCooldowns} 里 {@code (本人, 目标)} 那一格的 60 秒冷却清掉，
     * 落地即可直接右键开战。冷却的存储与清理见 {@link #clearDuelCooldown}。</p>
     *
     * <h3>候选来源</h3>
     * <p>统一无限范围：本维模拟距离内活体、跨维已加载悬赏目标、全部在线玩家。
     * 请求与确认使用同一规则，实际传送前再复验当前目标与已加载落点。</p>
     *
     * <h3>「可以跨维度」落在哪</h3>
     * <p>除了候选来源，还落在<b>传送动作与落点计算</b>这两处：</p>
     * <ul>
     *   <li>落点用 {@code target.level()}（目标所在维度）而非 {@code sp.serverLevel()}。
     *       这是 H1 之前的实际 bug：原代码拿<b>玩家</b>的维度去查高度图、调
     *       {@code adjustSpawnPosition}，一旦目标在别的维度，算出来的落点就完全对不上；</li>
     *   <li>传送调 {@link ServerPlayer#teleportTo(ServerLevel, double, double, double, float, float)}。
     *       该重载在 NeoForge 里同维度走 {@code connection.teleport}、<b>跨维度自动转
     *       {@code changeDimension}</b>（{@code ServerPlayer.java:1764-1774}），
     *       所以目标在别的维度时也能正确过去，不需要自己再调 {@code changeDimension}。</li>
     * </ul>
     */
    static void assault(ServerPlayer player) {
        if (TargetScopes.collect(player, ASSAULT_TARGETS).isEmpty()) {
            player.displayClientMessage(
                    Component.literal(com.besson.dice_game.data.Lang.t("notice.dice_game.no_target")), true);
            return;
        }
        TargetSessions.request(player, com.besson.dice_game.data.Lang.t("text.dice_game.pick_target.tile_assault"),
                ASSAULT_TARGETS, "tile:assault", (sp, target) -> assaultTo(sp, target));
    }

    /**
     * 把玩家送到目标身边，并给 1 秒免疫（调用于「目标已确认」之后）。
     *
     * <p>★ 2026-12-04：进本方法<b>第一件事</b>是清掉「本人 → 目标」的决斗冷却
     * （见 {@link #clearDuelCooldown}），传送/免疫/音效等原有流程一字未改。</p>
     *
     * <h3>落点规则（J1 简化）</h3>
     * <p>原来的做法是「先取目标所在列的高度图，再 {@code adjustSpawnPosition}」，
     * 等价于<b>永远落到目标头顶那块地面上</b>：目标站在坑里、站在桥下、站在水里，
     * 落点都会被高度图抬到地表，玩家其实是「掉到目标附近」，不是「传到目标身上」。
     * 现在只在<b>目标 Y 轴上下各 8 格</b>内找安全格，
     * 找不到就<b>直接取消</b>：</p>
     * <ol>
     *   <li><b>目标本身站得住就传它那格</b>（{@link #findSafeSpot} 先试中心）——
     *       这才是「传送至对应目标」；</li>
     *   <li>目标那格站不住（悬空、水里、被方块占住）→ 在它的 <b>Y 轴上下各 8 格</b>内
     *       上下交替找最近的安全格；</li>
     *   <li>这一列都没有 → <b>不传送</b>，提示「无可用落点，已取消突击」。</li>
     * </ol>
     *
     * <p>落点按<b>目标所在维度</b>的地形找（{@code target.level()}，不是玩家当前维度）——
     * 这就是 H1 之前的那处 bug：原来用 {@code sp.serverLevel()}，跨维度时会拿玩家旧维度的
     * 高度图去算目标坐标，落点完全对不上。</p>
     *
     * <p>{@code ServerPlayer#teleportTo(ServerLevel, ...)} 在 NeoForge 里同维度走
     * {@code connection.teleport}、<b>跨维度自动转 {@code changeDimension}</b>
     * （{@code ServerPlayer.java:1764-1774}），所以不需要自己再调 {@code changeDimension}。</p>
     */
    /** 定向突击效果牌共用入口：复用突袭格安全传送与清 60s 单目标决斗冷却。 */
    public static void assaultEntity(ServerPlayer player, LivingEntity target) {
        if (player == null || target == null) {
            return;
        }
        assaultTo(player, target);
    }

    private static void assaultTo(ServerPlayer player, LivingEntity target) {
        if (DuelTag.isDueling(player)) {
            return;
        }
        // 会话开着的时候目标可能已经死了 / 被移除 / 区块卸了，回包时再验一次
        if (!TargetScopes.matchesNow(player, target, ASSAULT_TARGETS)
                || !(target.level() instanceof ServerLevel targetLevel)) {
            player.displayClientMessage(
                    Component.literal(com.besson.dice_game.data.Lang.t("text.dice_game.tileeffects.8")), true);
            return;
        }

        // ★ 2026-12-04 用户裁定：突袭格的核心效果 ——「立刻清除对选择目标的决斗冷却」。
        //   放在最前面（验完目标、还没算落点）：即使后面因为「无可用落点」取消传送，
        //   这一格冷却也已经清掉了，玩家自己跑过去照样能直接开战。
        clearDuelCooldown(player, target);

        BlockPos origin = target.blockPosition();
        // 只在目标 Y 轴上下各 8 格内找安全落点（先试目标本格，再上下交替）；
        // 找不到就直接取消——宁可不打，也不能把人塞进方块 / 虚空里。
        BlockPos spot = findSafeSpot(targetLevel, origin, 8);
        if (spot == null) {
            DiceGameMod.LOGGER.info("[地块] 突袭格无可用落点：目标 {} 在 {}，Y 轴 ±8 内均不可站立",
                    target.getName().getString(), origin);
            player.displayClientMessage(
                    Component.literal(com.besson.dice_game.data.Lang.t("text.dice_game.tileeffects.10")), true);
            return;
        }
        if (!spot.equals(origin)) {
            DiceGameMod.LOGGER.debug("[地块] 突袭格落点偏离目标 {} 格（目标 {} → 落点 {}）",
                    Math.sqrt(spot.distSqr(origin)), origin, spot);
        }

        // 2026-11-16 用户裁定：目标是玩家 → 与其它三处传送一致（起 → 1 秒 → 落）；
        // 目标不是玩家 → 立刻传送、不延迟，只在落点播「落」。
        if (target instanceof ServerPlayer) {
            TeleportQueue.schedule(player, targetLevel, spot.getX() + 0.5D, spot.getY(), spot.getZ() + 0.5D,
                    player.getYRot(), player.getXRot(),
                    (p, dest) -> assaultDestinationReady(p, target.getUUID(), dest, spot), p -> {
                        // H1：传送后 1 秒免疫伤害。与星斗场离场保护共用同一张 IMMUNE_UNTIL 表，
                        // 因此「拦一切伤害」和「怪物选不中」两处判定同时生效，不需要再挂新订阅。
                        ArenaFreeze.grantImmunity(p.getUUID(), ASSAULT_IMMUNITY_TICKS);
                    });
            return;
        }
        if (!assaultDestinationReady(player, target.getUUID(), targetLevel, spot)) {
            return;
        }
        player.teleportTo(targetLevel, spot.getX() + 0.5D, spot.getY(), spot.getZ() + 0.5D,
                player.getYRot(), player.getXRot());
        // H1：传送后 1 秒免疫伤害。与星斗场离场保护共用同一张 IMMUNE_UNTIL 表，
        // 因此「拦一切伤害」和「怪物选不中」两处判定同时生效，不需要再挂新订阅。
        ArenaFreeze.grantImmunity(player.getUUID(), ASSAULT_IMMUNITY_TICKS);
        // §79：选完目标点确认时播「突击车音效」并广播传送落点圆环（此时玩家已在目标维度）
        TeleportQueue.playArrival(player);
    }

    /** 实际传送前解析当前目标实例；检查落点加载后才读取地形，不产生区块票据。 */
    private static boolean assaultDestinationReady(ServerPlayer player, java.util.UUID targetUuid,
            ServerLevel destination, BlockPos spot) {
        LivingEntity current = TargetScopes.resolveLoaded(player, targetUuid);
        boolean ready = current != null && current.level() == destination
                && TargetScopes.matchesNow(player, current, ASSAULT_TARGETS)
                && isSafeSpot(destination, spot);
        if (!ready) {
            player.displayClientMessage(
                    Component.literal(com.besson.dice_game.data.Lang.t("text.dice_game.tileeffects.8")), true);
        }
        return ready;
    }

    /**
     * ★ 2026-12-04（突袭格）：立刻清除「本人 → 选择目标」的决斗冷却，并把新状态同步给客户端。
     *
     * <h3>冷却怎么存（先看清再改）</h3>
     * <p>{@link CombatCooldowns} 是<b>按 {@code (player, target)} 二元组</b>存的：
     * 键是 {@code playerUUID + "|" + targetUUID}（见 {@code CombatCooldowns#key}），
     * 值是「到点时刻」（tick）。写入点只有两处——正常交战进/放过的
     * {@code CombatServerHandler#handle}（60 秒 = 1200 tick），
     * 网络骇客则<b>刻意不写</b>（走 {@code skip}）。</p>
     *
     * <p>因此这里清的是<b>这一格</b>：不影响本人对其他目标的冷却，也不影响目标对本人那一格。</p>
     *
     * <h3>为什么必须给客户端发一次状态</h3>
     * <p>HUD 的灰态不是客户端自己算的：它读 {@code ArenaClientState}（由服务端
     * {@link ArenaStateSync} 推送 {@code ArenaTargetStatePayload}，里面带 {@code remainTicks}）。
     * 只清服务端表、不同步的话，本地那份「还剩 N tick」会照旧把 HUD 灰到满 60 秒，
     * 玩家按右键也发不出 {@code CombatEngagePayload}（{@code CombatHud#engage} 先判
     * {@code canEngage}）。所以清完必须 {@link ArenaStateSync#send} 一次 ——
     * 回包里的 {@code remainTicks = 0} 就是「立刻变亮」。</p>
     */
    private static void clearDuelCooldown(ServerPlayer player, LivingEntity target) {
        if (player == null || target == null) {
            return;
        }
        boolean wasCooling = CombatCooldowns.clear(player.getUUID(), target.getUUID());
        // 服务端权威状态回给客户端：remainTicks 归零 → ArenaClientState 立刻不再灰
        ArenaStateSync.send(player, target);
        DiceGameMod.LOGGER.info("[地块] 突袭格：{} 清除对 {} 的决斗冷却（清除前{}冷却中）",
                player.getName().getString(), target.getName().getString(),
                wasCooling ? "" : "未");
    }

    /**
     * 在 {@code center} 的 Y 轴 ±{@code range} 格内找能站人的位置；找不到返回 {@code null}。
     *
     * <p>先试 {@code center} 本身（目标站得住就传它那格），再上下交替（先上后下），
     * 保证「目标脚边」优先于「目标头顶的地面」。</p>
     */
    private static BlockPos findSafeSpot(ServerLevel level, BlockPos center, int range) {
        if (isSafeSpot(level, center)) {
            return center;
        }
        for (int dy = 1; dy <= range; dy++) {
            BlockPos up = center.above(dy);
            if (isSafeSpot(level, up)) {
                return up;
            }
            BlockPos down = center.below(dy);
            if (isSafeSpot(level, down)) {
                return down;
            }
        }
        return null;
    }

    /**
     * 这一格能不能站人。
     *
     * <p>判定本身用原版 {@link SpawnPlacementTypes#ON_GROUND}（下方方块可站立、本格与上一格
     * 无碰撞箱、不是流体、不在世界边界外），和 {@link #findSafeSpot(ServerLevel, Vec3, double, EntityType)}
     * 用的口径一致，只是这里换成「指定坐标」而不是「随机抛点」。</p>
     *
     * <p>两道前置守卫都是为了<b>不触发区块生成</b>：目标可能贴着未加载的区块边界
     * （跨维度玩家、刚被传走的对手），直接 {@code getBlockState} 会让服务端当场同步生成地形
     * （一次几十毫秒）。没加载的区块就当「这里不能站」，不影响判定语义。</p>
     */
    private static boolean isSafeSpot(ServerLevel level, BlockPos p) {
        if (level.isOutsideBuildHeight(p) || !level.hasChunkAt(p)) {
            return false;
        }
        return SpawnPlacementTypes.ON_GROUND.isSpawnPositionOk(level, p, EntityType.PLAYER);
    }

    // ------------------------------------------------------------------
    // 雷电
    // ------------------------------------------------------------------

    static void lightning(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(level);
        if (bolt == null) {
            return;
        }
        var strike = com.besson.dice_game.event.TileEvents.strikePos(level, player.blockPosition());
        bolt.moveTo(Vec3.atBottomCenterOf(strike));
        level.addFreshEntity(bolt);
    }

    // ------------------------------------------------------------------
    // 治疗：恢复 4 生命 + 生命恢复 2 持续 2 秒（企划 184）
    // ------------------------------------------------------------------

    static void heal(ServerPlayer player) {
        player.heal(4.0f);
        player.addEffect(new MobEffectInstance(MobEffects.REGENERATION, HEAL_REGEN_TICKS, 1));
    }

    // ------------------------------------------------------------------
    // 意外之财：从 5/6/7/10/15 中随机一项（企划 180）
    // ------------------------------------------------------------------

    static String windfall(ServerPlayer player) {
        int amount = COIN_POOL[RNG.nextInt(COIN_POOL.length)];
        Coins.add(player, Coins.scaled(player, amount));
        player.displayClientMessage(Component.literal(com.besson.dice_game.data.Lang.t("text.dice_game.tileeffects.6") + amount + com.besson.dice_game.data.Lang.t("text.dice_game.tileeffects.7")), true);
        return "意外之财 +" + amount + " 星币";
    }

    // ------------------------------------------------------------------
    // 怪物格：生成 1 只小浣熊（企划 185）
    // ------------------------------------------------------------------

    static void spawnRaccoon(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        EntityType<com.besson.dice_game.mob.RaccoonThiefEntity> type =
                DiceGameMod.RACCOON_THIEF.get();
        BlockPos spot = findSafeSpot(level, player.position(), MONSTER_RADIUS, type);
        if (spot == null) {
            DiceGameMod.LOGGER.warn("[地块] 怪物格生成失败：{} 格内没有落脚点",
                    (int) MONSTER_RADIUS);
            return;
        }
        var raccoon = type.create(level);
        if (raccoon == null) {
            return;
        }
        raccoon.moveTo(spot.getX() + 0.5D, spot.getY(), spot.getZ() + 0.5D,
                RNG.nextFloat() * 360.0F, 0.0F);
        raccoon.finalizeSpawn(level, level.getCurrentDifficultyAt(spot), MobSpawnType.MOB_SUMMONED,
                null);
        level.addFreshEntity(raccoon);
    }

    // ------------------------------------------------------------------
    // 卡牌：随机 2 张（战斗牌 或 效果牌）
    // ------------------------------------------------------------------

    static void giveCards(ServerPlayer player) {
        boolean battle = RNG.nextBoolean();
        int given = 0;
        int guard = 0;
        var source = CardDefs.randomPool();
        while (given < 2 && guard++ < 200) {
            CardDef def = source.get(RNG.nextInt(source.size()));
            boolean isBattle = def.isBattle();
            if (isBattle != battle) {
                continue;
            }
            var holder = DiceGameMod.cardItem(def.id());
            if (holder == null) {
                continue;
            }
            give(player, new ItemStack(holder.get()));
            given++;
        }
        player.displayClientMessage(Component.literal(battle
                ? "§b卡牌格 · 获得 2 张战斗牌" : "§b卡牌格 · 获得 2 张效果牌"), true);
    }

    /** 随机一张效果牌（商店随机地块奖励用） */
    static void giveEffectCard(ServerPlayer player) {
        var pool = CardDefs.randomPool();
        for (int guard = 0; guard < 200; guard++) {
            CardDef def = pool.get(RNG.nextInt(pool.size()));
            if (!def.isEffect()) {
                continue;
            }
            var holder = DiceGameMod.cardItem(def.id());
            if (holder == null) {
                continue;
            }
            give(player, new ItemStack(holder.get()));
            return;
        }
    }

    /**
     * 把物品发给玩家：优先塞背包，塞不下的部分<b>一定</b>掉在脚下。
     *
     * <p>K2 加固点（用户反馈「背包满时物品直接消失」）：</p>
     * <ul>
     *   <li><b>先 copy 再 add</b>：{@code Inventory.add} 会改写传入栈的 count，
     *       原栈被调用方继续使用时状态就错了（读 NBT / 发包都会读到残值）。</li>
     *   <li><b>检查 add 后的剩余量</b>：可堆叠物品在「背包只剩部分容量」时
     *       会部分添加并返回 {@code true}，以前这时代码认为成功、剩余量凭空消失。</li>
     *   <li><b>掉落前清拾取延迟</b>：默认 40 tick，玩家在商店界面里看不到、
     *       出界面后又常常走开，体感就是「东西没了」。</li>
     * </ul>
     *
     * <h2>★ 2026-12-03 再加固：判据只看「栈里还剩多少」，不信任 {@code Inventory.add} 的返回值</h2>
     *
     * <p>用户反馈「卸下筹码时若背包已满，筹码自动消失」。卸下这一路本来就调本方法，
     * 所以根因不在调用点，而在<b>「放不放得下」这一步的判据</b>：</p>
     *
     * <ul>
     *   <li>{@code Inventory.add(stack)} 的返回值是「有没有把<b>整堆</b>塞进主背包」，它和
     *       「玩家到底接不接收这件物品」并不等价：背包格全满时它返回 {@code false}
     *       <b>且完全不碰传入的栈</b>（既不 shrink 也不清零），此时 {@code toAdd} 仍是满的 ——
     *       读剩余量能把整件物品救回来，读返回值则容易写错分支（例如
     *       {@code if (!add(x)) { 提示"背包已满" } else { 什么都不做 }}，
     *       一旦某条路径把「失败」当成「已处理」，物品就当场蒸发）；</li>
     *   <li>它的口径还和玩家体感不一致：{@code Inventory} 的 slots = 9 快捷栏 + 27 主背包 = 36，
     *       穿戴中的盔甲（4 格）与副手（1 格）<b>不在这 36 格里</b>。所以「36 格全满 + 盔甲/副手空格」
     *       时 add 返回 {@code false}，可玩家眼里明明还有位置；</li>
     *   <li>因此这里把<b>「add 之后 {@code toAdd} 还剩多少」作为唯一判据</b>，并额外兜一层
     *       「add 声称成功、栈却没被消费」的反常情况：只要 {@code toAdd} 里还剩东西，就一律掉在脚下。</li>
     * </ul>
     *
     * <p><b>语义约定</b>：本方法拿到的是「要交给玩家的物品」，调用方传进来的栈<b>不会被消耗</b>
     * （内部先 copy）。所以调用方不需要（也不应该）再自己判成功与否 —— 物品一定会到达玩家手上：
     * 要么进背包，要么掉在脚下。</p>
     */
    public static void give(ServerPlayer player, ItemStack stack) {
        if (player == null || stack == null || stack.isEmpty()) {
            return;
        }
        ItemStack toAdd = stack.copy();
        // 巨力怪神被动：新获取的「路障」自动转为等量「强化路障」
        if (com.besson.dice_game.data.role.TitanSkillAdapter.isTitan(player)) {
            var rb = DiceGameMod.CARDS.get(DiceGameMod.CARDS_KEY_ROADBLOCK);
            var det = DiceGameMod.CARDS.get(DiceGameMod.CARDS_KEY_DETERRENCE);
            if (rb != null && det != null && toAdd.is(rb.get())) {
                toAdd = new ItemStack(det.get(), toAdd.getCount());
            }
        }
        // 只把 add 当成「尽力塞背包」，结论读 toAdd 里剩下的量（返回值不可靠，见上面的加固说明）。
        player.getInventory().add(toAdd);
        // add 之后 toAdd 里剩下的就是没塞进去的部分（全部没塞进去时 == 原栈）
        if (!toAdd.isEmpty()) {
            dropNoDelay(player, toAdd);
        }
    }

    /**
     * 掉在玩家脚边并去掉拾取延迟，保证玩家能立刻捡到。
     *
     * <p>两层兜底，任一层成功就不会吞物品：</p>
     * <ol>
     *   <li>{@link ServerPlayer#drop(ItemStack, boolean)} —— 原版路径；</li>
     *   <li>返回 {@code null} 时（实体被移除等极端情况）自己造 {@link ItemEntity}
     *       塞进世界，位置仍在玩家脚下。</li>
     * </ol>
     *
     * <p>为什么必须清延迟：默认 40 tick 的 {@code pickupDelay} 期间玩家捡不起来，
     * 而卸下筹码时玩家往往正开着装配界面，关掉界面再走开，体感就是「筹码没了」。</p>
     */
    private static void dropNoDelay(ServerPlayer player, ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        ItemEntity ie = player.drop(stack, false);
        if (ie == null) {
            ie = new ItemEntity(player.level(), player.getX(),
                    player.getY() + player.getEyeHeight() - 0.3D, player.getZ(), stack.copy());
            ie.setDefaultPickUpDelay();
            player.level().addFreshEntity(ie);
        }
        ie.setPickUpDelay(0);
    }
}
