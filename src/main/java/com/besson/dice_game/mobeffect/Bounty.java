package com.besson.dice_game.mobeffect;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.ChatFormatting;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * 悬赏（§135）。
 *
 * <ul>
 *   <li>挂在生物身上 90 秒，<b>黄光</b>提示；</li>
 *   <li>星斗场里击杀持有者的人额外得 3 金币；</li>
 *   <li>持有「悬赏令」筹码进场时，每 4 层赏金临时 +1 攻击。</li>
 * </ul>
 *
 * <p><b>已废弃</b>：旧文案里的「金币 ×(1 + 10% × 层数)」已按用户裁定删除——
 * 悬赏 buff 不叠层，文案里的「赏金」指<b>玩家的赏金体系层数</b>，
 * 与悬赏药水层数不是一回事。击杀奖励现在只有固定的 {@link #KILL_COINS} 金币。</p>
 *
 * <p>发光实现（§161 修 bug）：{@code setGlowingTag(true)} 只是一个实体标志位，
 * <b>不会随效果结束自动消失</b>，而且默认描边是白色——要黄光必须把实体放进
 * 一个 {@link ChatFormatting#YELLOW} 颜色的队伍。所以这里：</p>
 * <ul>
 *   <li>玩家与<b>生物</b>走同一条路径：先记住原队伍，再拉进 {@code dice_game_bounty}（黄），
 *       最后 {@code setGlowingTag(true)}（原版描边取实体所在队伍的颜色，客户端零渲染代码）；</li>
 *   <li>效果<b>过期 / 被移除 / 死亡 / 实体离开世界</b>时统一清标志、摘队、还原原队伍——
 *       之前「决斗后永久发光」就是漏了这一步；</li>
 *   <li>实体重新进入世界（换维度 / 区块重载）而效果还在时，重新拉进黄队，
 *       否则生物会退化成默认白色发光。</li>
 * </ul>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class Bounty {

    public static final int SECONDS = 90;
    public static final int KILL_COINS = 3;
    /** 悬赏令筹码 id（遗留：悬赏令是赏金体系的筹码；击杀奖励已不再读它，当前零调用方） */
    public static final String CHIP_BOUNTY_WANTED = "bounty_wanted";

    private static final String TEAM = "dice_game_bounty";
    /** 实体原队伍（UUID → 队名，没有就记空串；玩家与生物共用） */
    private static final Map<UUID, String> PREV_TEAM = new HashMap<>();
    /**
     * 待在当前 tick 末尾（{@link ServerTickEvent.Post}）复核的悬赏实体。
     * 避免 Expired/Remove 事件当帧或决斗冻结续期误摘黄光与 {@link BountyIndex}。
     */
    private static final Map<UUID, ResourceKey<Level>> PENDING_VERIFY = new HashMap<>();

    private Bounty() {
    }

    public static void apply(LivingEntity target) {
        apply(target, SECONDS);
    }

    /**
     * 指定时长施加悬赏（枪匠：主动无限、交战结束压到 3 秒）。
     *
     * @param seconds 秒数；{@code < 0} 表示**无限时长**（黄光常驻，不自然过期）
     */
    public static void apply(LivingEntity target, int seconds) {
        if (target == null) {
            return;
        }
        int ticks = seconds < 0
                ? MobEffectInstance.INFINITE_DURATION
                : Math.max(1, seconds * 20);
        // §175：**先移除再挂**。
        // MobEffectInstance#update 的规则是「时长更长者保留」，无限时长是 -1：
        // 枪匠主动挂的是无限(-1)，命中后要压到 3 秒(60 tick)，光靠 addEffect 的 merge
        // 在部分路径上会保留旧的无限时长，表现就是「打中了但悬赏还是无限」。
        // 移除会触发 MobEffectEvent.Remove → 我们的 check() 会先摘光，所以这里随后重新 glow()。
        target.removeEffect(DiceGameMod.BOUNTY);
        // §169：visible / showIcon 必须是 true，否则药水栏与 Jade 这类信息模组都看不到
        target.addEffect(new MobEffectInstance(DiceGameMod.BOUNTY, ticks, 0, false, true, true));
        glow(target);
        // 阶段四：登记到悬赏索引（跨维度「无限范围」选目标靠它，零全服实体扫描）。
        // 注意必须排在最后：上面的 removeEffect 会触发 MobEffectEvent.Remove →
        // 这里登记回去并取消同一 tick 的待复核摘除。
        BountyIndex.add(target);
        PENDING_VERIFY.remove(target.getUUID());
    }

    public static boolean has(LivingEntity entity) {
        return entity != null && entity.hasEffect(DiceGameMod.BOUNTY);
    }

    /** 层数（amplifier + 1），没挂就是 0 */
    public static int layers(LivingEntity entity) {
        if (entity == null) {
            return 0;
        }
        MobEffectInstance ins = entity.getEffect(DiceGameMod.BOUNTY);
        return ins == null ? 0 : ins.getAmplifier() + 1;
    }

    /* ---------------- 黄光 ---------------- */

    /** 取实体所在的服务端（客户端实体 / 脱离世界时返回 null）。 */
    private static MinecraftServer serverOf(LivingEntity entity) {
        return entity.getServer();
    }

    /**
     * 挂黄色描边：把<b>任意活体</b>（玩家 / 生物）拉进 {@code dice_game_bounty}（黄）队伍。
     *
     * <p>原版发光描边取的是实体所在计分板队伍的颜色，只 {@code setGlowingTag(true)}
     * 拿到的是白色描边；所以生物与玩家走同一条路径：先进黄队再开发光标志，
     * 客户端不需要任何渲染代码。</p>
     */
    private static void glow(LivingEntity target) {
        glow(target, serverOf(target));
    }

    private static void glow(LivingEntity target, MinecraftServer server) {
        target.setGlowingTag(true);
        if (server == null) {
            return;
        }
        Scoreboard board = server.getScoreboard();
        PlayerTeam team = board.getPlayerTeam(TEAM);
        if (team == null) {
            team = board.addPlayerTeam(TEAM);
            team.setColor(ChatFormatting.YELLOW);
        }
        String name = target.getScoreboardName();
        // 记住原队伍（已经在本队里就记空串，避免清理时把自己还原回本队）
        PlayerTeam own = board.getPlayersTeam(name);
        PREV_TEAM.putIfAbsent(target.getUUID(),
                own == null || TEAM.equals(own.getName()) ? "" : own.getName());
        board.addPlayerToTeam(name, team);
    }

    /** 摘黄光并还原队伍。 */
    public static void clearGlow(LivingEntity target) {
        if (target == null) {
            return;
        }
        clearGlow(target, serverOf(target));
    }

    private static void clearGlow(LivingEntity target, MinecraftServer server) {
        target.setGlowingTag(false);
        String prev = PREV_TEAM.remove(target.getUUID());
        if (server == null) {
            return;
        }
        Scoreboard board = server.getScoreboard();
        String name = target.getScoreboardName();
        PlayerTeam team = board.getPlayerTeam(TEAM);
        // 只有实体确实还在本队里才摘队 + 还原：队伍被别的效果（例如标记红光）顶掉时
        // 不去动别人的队伍，避免把实体从别人的队伍里拽出来污染计分板。
        if (team == null || board.getPlayersTeam(name) != team) {
            return;
        }
        board.removePlayerFromTeam(name, team);
        if (prev != null && !prev.isEmpty()) {
            PlayerTeam restore = board.getPlayerTeam(prev);
            if (restore != null) {
                board.addPlayerToTeam(name, restore);
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onEffectExpired(MobEffectEvent.Expired event) {
        if (event.isCanceled()) {
            return;
        }
        MobEffectInstance instance = event.getEffectInstance();
        if (instance == null || !instance.getEffect().is(DiceGameMod.BOUNTY.getKey())) {
            return;
        }
        // 若已被决斗冻结或外部监听续期（仍具剩余时长/无限时长），视为未真正过期
        if (instance.isInfiniteDuration() || instance.getDuration() > 0) {
            return;
        }
        queueVerify(event.getEntity());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onEffectRemoved(MobEffectEvent.Remove event) {
        if (event.isCanceled()) {
            return;
        }
        MobEffectInstance instance = event.getEffectInstance();
        boolean isBounty = (instance != null && instance.getEffect().is(DiceGameMod.BOUNTY.getKey()))
                || (event.getEffect() != null && event.getEffect().is(DiceGameMod.BOUNTY.getKey()));
        if (!isBounty) {
            return;
        }
        queueVerify(event.getEntity());
    }

    /** 登记到当前 tick 末尾复核：等 activeEffects 真正更新后再按 has(entity) 决定摘除或保留。 */
    private static void queueVerify(LivingEntity entity) {
        if (entity == null || !(entity.level() instanceof ServerLevel level)) {
            return;
        }
        PENDING_VERIFY.put(entity.getUUID(), level.dimension());
    }

    /** 当前 tick 末尾复核：确已过期/移除才摘黄光与索引；若决斗续期/重挂仍在身则保持状态一致。 */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (PENDING_VERIFY.isEmpty()) {
            return;
        }
        MinecraftServer server = event.getServer();
        if (server == null) {
            PENDING_VERIFY.clear();
            return;
        }
        List<Map.Entry<UUID, ResourceKey<Level>>> batch = new ArrayList<>(PENDING_VERIFY.entrySet());
        PENDING_VERIFY.clear();
        for (Map.Entry<UUID, ResourceKey<Level>> entry : batch) {
            UUID id = entry.getKey();
            LivingEntity entity = resolveLiving(server, id, entry.getValue());
            if (entity == null) {
                PREV_TEAM.remove(id);
                continue;
            }
            if (!has(entity)) {
                clearGlow(entity, server);
                BountyIndex.remove(entity);
            } else {
                // 未真正过期（如决斗续期或重挂）：确保黄光与悬赏索引不丢失
                glow(entity, server);
                BountyIndex.add(entity);
            }
        }
    }

    private static LivingEntity resolveLiving(MinecraftServer server, UUID id, ResourceKey<Level> hintDim) {
        ServerPlayer sp = server.getPlayerList().getPlayer(id);
        if (sp != null) {
            return sp;
        }
        if (hintDim != null) {
            ServerLevel hintLevel = server.getLevel(hintDim);
            if (hintLevel != null) {
                Entity found = hintLevel.getEntity(id);
                if (found instanceof LivingEntity le) {
                    return le;
                }
            }
        }
        for (ServerLevel lvl : server.getAllLevels()) {
            if (lvl == null) {
                continue;
            }
            Entity found = lvl.getEntity(id);
            if (found instanceof LivingEntity le) {
                return le;
            }
        }
        return null;
    }

    @SubscribeEvent
    public static void onDeath(net.neoforged.neoforge.event.entity.living.LivingDeathEvent event) {
        PENDING_VERIFY.remove(event.getEntity().getUUID());
        // 死亡时效果会被清空，但个别路径不触发 Remove 事件，这里兜一层（事件驱动，不轮询）
        clearGlow(event.getEntity());
        // 阶段四：死亡 → 从悬赏索引摘掉（死亡路径个别时候不发 Remove 事件，这里兜一层）
        BountyIndex.remove(event.getEntity());
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        // 读档后旗帜/队伍状态可能残留：没效果就别发光
        if (!has(player)) {
            clearGlow(player);
            BountyIndex.remove(player);
        }
    }

    /**
     * 实体离开世界（区块卸载 / 换维度 / 被移除）：摘队并还原原队伍，避免计分板里留下死条目。
     *
     * <p>只处理我们登记过的实体（{@link #PREV_TEAM} 里有记录），
     * 不去误关别的效果（例如标记红光）的发光标志。</p>
     */
    @SubscribeEvent
    public static void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        if (event.getLevel() == null || event.getLevel().isClientSide()) {
            return;
        }
        if (event.getEntity() instanceof LivingEntity le && PREV_TEAM.containsKey(le.getUUID())) {
            clearGlow(le, event.getLevel() instanceof ServerLevel sl ? sl.getServer() : null);
        }
    }

    /**
     * 实体进入世界（换维度落地 / 区块重新加载）：效果还在就重新拉进黄队
     * （离开世界时摘过队，不补这一手生物会退化成默认白色发光）。
     */
    @SubscribeEvent
    public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (event.getLevel() == null || event.getLevel().isClientSide()) {
            return;
        }
        if (event.getEntity() instanceof LivingEntity le && has(le)) {
            glow(le, event.getLevel() instanceof ServerLevel sl ? sl.getServer() : null);
        }
    }

    /** 停服：清空追踪表，避免跨存档残留。 */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        PREV_TEAM.clear();
        PENDING_VERIFY.clear();
    }
}
