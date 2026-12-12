package com.besson.dice_game.data.role;

import com.besson.dice_game.util.Notify;

import java.util.List;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.combat.TargetSessions;
import com.besson.dice_game.combat.duel.DuelTag;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.tile.TeleportQueue;

import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;

/**
 * role_09 暗影猎手：三层技能全实装（2026-11-17）。
 *
 * <h2>文案（{@code 角色升级文案.txt:90-94}，<b>以此为准</b>）</h2>
 *
 * <pre>
 * 暗影猎手：
 * 主动：选择一个记录点，立刻传送至该坐标。开启技能时，使自身获得等级为“当前记录点数量”的60s“力量”buff。
 * 被动：决斗中攻击过目标后记录当前坐标，最多储存3个。
 * 潜能突破：坐标存储上限变为5。达到上限时使用主动技能后，在90s内可以使用一次副技能。
 * 副技能：立刻传送回主动技能开启前的位置。使用副技能时，立刻减少主动技能“12s*当前存储层数”的冷却。
 * </pre>
 *
 * <h2>⚠ {@code lang} 文案与文件的差异（以文件为准实现）</h2>
 *
 * <table border="1">
 *   <caption>差异对照</caption>
 *   <tr><th>项</th><th>{@code lang}</th><th>文件（实现以此为准）</th></tr>
 *   <tr><td>副技能可用时长</td><td>60s</td><td><b>90s</b>（{@code SUB_WINDOW_TICKS = 90*20}）</td></tr>
 *   <tr><td>副技能次数</td><td>「只能使用一次」</td><td>文件未写死，语义同「一次」（副技能用后即关窗）</td></tr>
 *   <tr><td>冷却减少</td><td>10% × 层数（以冷却上限为准）</td>
 *       <td><b>12s × 层数</b>（{@code CD_CUT_PER_LAYER_TICKS = 12*20}）</td></tr>
 *   <tr><td>「以冷却上限为准」</td><td>有</td><td>文件无；实现按「12s×层数」直接减，不夹冷却上限</td></tr>
 * </table>
 *
 * <h2>三层拆解</h2>
 * <table border="1">
 *   <caption>技能层与实现落点</caption>
 *   <tr><th>层</th><th>效果</th><th>实现落点</th></tr>
 *   <tr><td>主动①</td><td>选一个记录点 → 立刻传送</td>
 *       <td>{@link #onActive} + {@link TargetSessions#requestOptions}（选点）+ {@link #teleportToPoint}</td></tr>
 *   <tr><td>主动②</td><td>获得等级=记录点数量 的 60s「力量」buff</td>
 *       <td>{@link #onActive} 内 {@code amplifier = points - 1}；0 点时不给 buff</td></tr>
 *   <tr><td>被动</td><td>决斗中攻击过目标后记录当前坐标，最多 3 个（潜能 5 个）</td>
 *       <td>{@link #onDuelHit}（由 {@code ArenaDamage#apply} 在 wasDueling 时回调）</td></tr>
 *   <tr><td>潜能①</td><td>存储上限 3 → 5</td><td>{@link #cap}</td></tr>
 *   <tr><td>潜能②</td><td>达到上限时开主动 → 90s 内可用一次副技能</td>
 *       <td>{@link #onActive} 内 {@code points == cap} 开窗；{@link #onSub} 关窗</td></tr>
 *   <tr><td>副技能</td><td>传送回开启前位置 + 减少主动冷却 12s × 层数</td>
 *       <td>{@link #onSub}</td></tr>
 * </table>
 *
 * <h2>★ 数据存哪</h2>
 * <ul>
 *   <li><b>记录点列表（持久）</b>：玩家 {@code persistentData} 的 {@code ListTag}（键
 *       {@value #KEY_POINTS}），每点 {@code {x,y,z,dim}}。存在玩家身上而非技能卡：坐标是
 *       「这个世界里我走过的地方」，换卡/取卡不该丢掉自己跑过图的坐标；且需求原文给的是
 *       角色机制而非技能卡养成数值。灵感对照 {@code TeleportQueue}——传送落点天然按
 *       「维度 + 坐标」存。</li>
 *   <li><b>主动开启前的位置（临时）</b>：玩家 {@code persistentData} 单条 {@code CompoundTag}
 *       （键 {@value #KEY_PREV}），每次开主动覆盖。</li>
 *   <li><b>副技能可用窗口</b>：玩家 {@code persistentData} 单条 {@code long}（键
 *       {@value #KEY_SUB_WINDOW_UNTIL}，到期 gameTime）。它表示「窗口开着」，
 *       与 {@code RoleSkills} 的副技能冷却（{@code KEY_SUB_CD}）是两回事——后者给客户端画环。</li>
 * </ul>
 *
 * <h2>★ 「选择一个记录点」的 UI（本卡最大难点，方案见报告）</h2>
 *
 * <p>现有 {@link TargetSessions} 只能选<b>实体</b>（{@code List<LivingEntity>}），
 * 记录点是<b>坐标</b>不是实体，实体选择器不适用。但 {@code TargetSessions} 另有一路
 * {@link TargetSessions#requestOptions}——「从一串<b>文字选项</b>里挑一个」，服务端把选项编成
 * 负数伪实体 id，客户端原样送回下标，服务端按下标查自己的 {@code List}。
 * 这正是「选一个记录点」需要的机制，<b>无需新写自定义界面</b>：
 * 把每个记录点渲染成一行文字（如「记录点 1 · (x, y, z) · 主世界」），玩家点哪个就回哪个下标。</p>
 *
 * <p>约束：{@code requestOptions} 用 {@code MAX_CANDIDATES = 32} 上限，本卡最多 5 个点，远够。</p>
 *
 * <h2>★ 力量 buff 在 0 个记录点时</h2>
 *
 * <p>{@code amplifier = points - 1}，0 点时为 -1 非法。本实现的处理：<b>0 个记录点不给力量 buff</b>
 * （直接跳过），并照常打开「无记录点可选」提示、<b>不扣冷却</b>（因为技能没落地）。
 * 这比「给 amplifier 0（力量 I）」更贴合文案「等级 = 当前记录点数量」——0 点就是 0 级 = 没有。</p>
 *
 * <h2>★ 记录点满了怎么办</h2>
 *
 * <p>文案只说「最多储存 3 个（潜能 5）」，没说满了的处置。本实现：<b>满了不再记录</b>
 * （丢弃新坐标，保留已有的），理由——记录点是「我给对手留的锚点」，
 * 自动覆盖最旧的会把玩家精心存的传送锚点冲掉，体验更差；「不记录」是最保守、
 * 不替玩家做主的选择。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ShadowHunterSkillAdapter implements RoleSkill {

    /** role_09 在 {@code RoleCards.NAMES} 里的编号（<b>1 起算</b>）。 */
    public static final int ROLE_SHADOW_HUNTER = 9;

    /** 力量 buff 时长（文案「60s」）。 */
    public static final int STRENGTH_TICKS = 60 * 20;
    /** 副技能可用窗口（文案「90s 内可以使用一次副技能」）。 */
    public static final int SUB_WINDOW_TICKS = 90 * 20;
    /** 副技能每层减少的主动冷却（文案「12s * 当前存储层数」）。 */
    public static final int CD_CUT_PER_LAYER_TICKS = 12 * 20;
    /** 记录点默认上限（文案「最多储存 3 个」）。 */
    public static final int POINTS_CAP = 3;
    /** 潜能突破后的上限（文案「坐标存储上限变为 5」）。 */
    public static final int POINTS_CAP_POTENTIAL = 5;

    // ---- 玩家 NBT 键 ----
    /** 记录点列表（ListTag，每点 {x,y,z,dim}）。 */
    private static final String KEY_POINTS = "dice_game_shadow_points";
    /** 主动开启前的位置（CompoundTag {x,y,z,dim,yRot,xRot}）。 */
    private static final String KEY_PREV = "dice_game_shadow_prev";
    /** 副技能可用窗口到期 gameTime（long）；0 / 过去 = 窗口关着。 */
    private static final String KEY_SUB_WINDOW_UNTIL = "dice_game_shadow_sub_until";
    /** 主动技能清空记录点前快照的层数（int），供潜能副技能计算 12s × 层数减冷却。 */
    private static final String KEY_SUB_LAYERS = "dice_game_shadow_sub_layers";

    @Override
    public boolean onActive(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        // 延迟传送进行中：防重复打开选择器
        if (TeleportQueue.isPending(player.getUUID())) {
            return true;
        }

        ListTag points = points(player);
        int count = points.size();
        if (count == 0) {
            Notify.to(player, "notice.dice_game.no_waypoint", 0xFFFF7A7A);
            return false;   // 无点可选 = 技能未落地，不扣冷却
        }

        // 选一个记录点 → 确认后再落地力量 buff、清空记录点并排入 TeleportQueue（防取消选点白嫖 buff）。
        java.util.ArrayList<String> labels = new java.util.ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            CompoundTag p = points.getCompound(i);
            labels.add(label(i, p));
        }
        TargetSessions.requestOptions(player, "选择记录点", labels,
                (sp, index) -> {
                    if (index < 0 || index >= points(sp).size()) {
                        Notify.to(sp, "notice.dice_game.waypoint_invalid", 0xFFFF7A7A);
                        return;
                    }
                    castActive(sp, index);
                }, -1, "role:" + ROLE_SHADOW_HUNTER);
        return true;
    }

    /**
     * 主动技能落地（选完点后）：
     * ① 保存开启前位置；② 快照记录点数并清空全部已记录传送点；③ 发放 60s 力量 buff；
     * ④ 潜能达上限开 90s 副技能窗口（以快捷栏右侧黄圆满圆提示，不弹字幕）；
     * ⑤ 写主动冷却并同步表盘；⑥ 复用 {@link TeleportQueue} 排 1 秒延迟传送（起/落特效 + 跨维/决斗保护）。
     */
    private static void castActive(ServerPlayer player, int index) {
        if (player == null || !player.isAlive() || TeleportQueue.isPending(player.getUUID())) {
            return;
        }
        ListTag points = points(player);
        if (index < 0 || index >= points.size()) {
            Notify.to(player, "notice.dice_game.waypoint_invalid", 0xFFFF7A7A);
            return;
        }
        CompoundTag p = points.getCompound(index);
        double x = p.getDouble("x");
        double y = p.getDouble("y");
        double z = p.getDouble("z");
        String dim = p.getString("dim");
        ServerLevel dest = resolveLevel(player, dim);
        if (dest == null) {
            Notify.to(player, "notice.dice_game.waypoint_dim_gone", 0xFFFF7A7A);
            return;   // 传送未落地，不扣冷却、不清空记录点
        }

        // ① 记录「开启前的位置」（供潜能副技能返回）。
        savePrevPos(player);

        // ② 快照本次记录点数量并立即清空全部已记录传送点。
        int count = points.size();
        boolean atCap = RoleState.potential(player) && count >= cap(player);
        var data = player.getPersistentData();
        data.remove(KEY_POINTS);

        // ③ 力量 buff：等级 = 当前记录点数量（amplifier = count - 1），持续 60s。
        if (count > 0) {
            player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST,
                    STRENGTH_TICKS, count - 1, false, true));
        }

        // ④ 潜能②：达到上限时开主动 → 90s 内可使用一次副技能（通过快捷栏右侧黄圆满圆提示，不弹字幕）。
        if (atCap) {
            long until = player.level().getGameTime() + SUB_WINDOW_TICKS;
            data.putLong(KEY_SUB_WINDOW_UNTIL, until);
            data.putInt(KEY_SUB_LAYERS, count);
        } else {
            data.remove(KEY_SUB_WINDOW_UNTIL);
            data.remove(KEY_SUB_LAYERS);
        }

        // ⑤ 筹码「释放技能」阶段（排 startCooldown 之前）。
        ChipEngine.dispatchSkillCast(player, null);

        // ⑥ 写主动冷却（内部 RoleSkills.push 同步冷却环与副技能就绪黄圆满圆）。
        int cd = Math.max(1, Skills.cooldownOf(ROLE_SHADOW_HUNTER));
        RoleSkills.startCooldown(player, cd * 20, cd * 20);

        // ⑦ 复用传送格延迟队列：立刻播起跳音效/青色光柱 → 1s 后传送并播落地音效/光柱（决斗中自动取消）。
        TeleportQueue.schedule(player, dest, x, y, z, player.getYRot(), player.getXRot(),
                (sp, level) -> !DuelTag.isDueling(sp), null);

        DiceGameMod.LOGGER.info("[技能] 暗影猎手 {} 主动：排入延迟传送至记录点 {}（{}，{}，{}，维度 {}，清空 {} 点，冷却 {}s）",
                player.getName().getString(), index + 1,
                String.format("%.1f", x), String.format("%.1f", y), String.format("%.1f", z), dim, count, cd);
    }

    // ------------------------------------------------------------------
    // 副技能（T 键在主动冷却中派发，或独立副技能键）
    // ------------------------------------------------------------------

    @Override
    public boolean onSub(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        if (TeleportQueue.isPending(player.getUUID())) {
            return true;   // 正在传送中，不落到「技能冷却中」提示
        }
        var data = player.getPersistentData();
        long now = player.level().getGameTime();
        long until = data.getLong(KEY_SUB_WINDOW_UNTIL);
        if (until <= now) {
            return false;   // 窗口没开 / 已过期 → 没有副技能，交给默认「技能冷却中」提示
        }
        CompoundTag prev = data.getCompound(KEY_PREV);
        if (!prev.contains("x")) {
            Notify.to(player, "notice.dice_game.no_return_pos", 0xFFFF7A7A);
            return false;
        }
        String dim = prev.getString("dim");
        ServerLevel dest = resolveLevel(player, dim);
        if (dest == null) {
            Notify.to(player, "notice.dice_game.return_dim_gone", 0xFFFF7A7A);
            return false;
        }

        // ① 减少主动冷却「12s × 主动消耗前快照层数」（兼容旧存档兜底读当前点数）。
        int layers = data.contains(KEY_SUB_LAYERS) ? data.getInt(KEY_SUB_LAYERS) : points(player).size();
        long cdDue = data.getLong("dice_game_skill_cd");
        long cut = (long) CD_CUT_PER_LAYER_TICKS * Math.max(0, layers);
        long newDue = Math.max(now, cdDue - cut);   // 不早于现在
        data.putLong("dice_game_skill_cd", newDue);

        // ② 关窗（「一次」）并清层数快照 → 同步表盘（立即撤掉黄圆满圆 + 刷新减后冷却）。
        data.remove(KEY_SUB_WINDOW_UNTIL);
        data.remove(KEY_SUB_LAYERS);
        RoleSkills.push(player);
        // 副技能显示环：给一个短冷却只为表盘有反馈，不影响窗口语义。
        RoleSkills.startSubCooldown(player, 20);

        // ③ 复用传送格延迟队列传回主动开启前位置（1s 延迟 + 起/落特效 + 决斗安全保护）。
        TeleportQueue.schedule(player, dest, prev.getDouble("x"), prev.getDouble("y"), prev.getDouble("z"),
                prev.getFloat("yRot"), prev.getFloat("xRot"),
                (sp, level) -> !DuelTag.isDueling(sp), null);

        DiceGameMod.LOGGER.info("[技能] 暗影猎手 {} 副技能：排入延迟返回原位，减少主动冷却 {}s（快照层数 {}）",
                player.getName().getString(), CD_CUT_PER_LAYER_TICKS * layers / 20, layers);
        return true;
    }

    // ------------------------------------------------------------------
    // 副技能就绪黄圆满圆 HUD 查询与清理（供 RoleSkills.computeDur case 9 / RoleEquip.unequip 调用）
    // ------------------------------------------------------------------

    /** 副技能就绪窗口剩余 tick（未装备暗影猎手 / 窗口未开 / 已过期返回 0）。 */
    public static int subWindowRemainTicks(ServerPlayer player) {
        if (player == null || !isShadowHunter(player)) {
            return 0;
        }
        var data = player.getPersistentData();
        long until = data.getLong(KEY_SUB_WINDOW_UNTIL);
        if (until <= 0L) {
            return 0;
        }
        long now = player.level().getGameTime();
        if (until <= now) {
            data.remove(KEY_SUB_WINDOW_UNTIL);
            data.remove(KEY_SUB_LAYERS);
            return 0;
        }
        return (int) Math.min(Integer.MAX_VALUE, until - now);
    }

    /** 副技能就绪窗口总时长（tick）：90s = 1800 tick。 */
    public static int subWindowTotalTicks() {
        return SUB_WINDOW_TICKS;
    }

    /**
     * 供 {@code RoleSkills#computeDur}（case 9）返回「满黄圆」提示数据：
     * 窗口有效时返回 {@code {remain, 1}} —— 客户端每 tick 对 {@code durRemain--}，
     * 期间 {@code durProgress() = min(1f, durRemain / 1f)} 恒为 {@code 1.0f}（始终满圆不衰减），
     * 90s 到期自动归零消失，消费/死亡/卸卡由服务端清窗口并 {@code RoleSkills.push} 立即清掉，
     * 无需改动 {@code SkillHud} / {@code SkillClientState}。
     */
    public static int[] subReadyDurForHud(ServerPlayer player) {
        int remain = subWindowRemainTicks(player);
        if (remain <= 0) {
            return new int[]{0, 0};
        }
        return new int[]{remain, 1};
    }

    /** 清空副技能可用窗口与快照层数并同步表盘（死亡 / 卸卡 / 换卡调用）。 */
    public static void clearSubWindow(ServerPlayer player) {
        if (player == null) {
            return;
        }
        var data = player.getPersistentData();
        boolean had = data.contains(KEY_SUB_WINDOW_UNTIL) || data.contains(KEY_SUB_LAYERS);
        data.remove(KEY_SUB_WINDOW_UNTIL);
        data.remove(KEY_SUB_LAYERS);
        if (had) {
            RoleSkills.push(player);
        }
    }

    /** 玩家死亡（LOWEST 避开不死图腾）：关闭暗影猎手副技能窗口并同步表盘。 */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (event.isCanceled()) {
            return;
        }
        if (event.getEntity() instanceof ServerPlayer sp) {
            clearSubWindow(sp);
        }
    }

    // ------------------------------------------------------------------
    // 被动：决斗中攻击过目标 → 记录当前坐标（由 ArenaDamage#apply 回调）
    // ------------------------------------------------------------------

    /**
     * 决斗中攻击命中回调 —— <b>由 {@code ArenaDamage#apply} 在 {@code wasDueling} 时调用</b>。
     *
     * <p>「决斗中攻击过目标后记录当前坐标」：每次在决斗中造成星斗伤害，
     * 就把施法者<b>当前</b>坐标记进记录点列表。满了（达上限）不再记录（见类注释）。</p>
     *
     * @param attacker   造成星斗伤害的玩家（非 null）
     * @param wasDueling 命中发生时（{@code hurt()} 之前）该玩家是否在决斗中
     */
    public static void onDuelHit(ServerPlayer attacker, boolean wasDueling) {
        if (attacker == null || !wasDueling) {
            return;
        }
        if (!isShadowHunter(attacker)) {
            return;
        }
        recordPoint(attacker);
    }

    /** 记录一次当前坐标（达上限则丢弃）。返回是否实际记录。 */
    public static boolean recordPoint(ServerPlayer player) {
        int cap = cap(player);
        ListTag points = points(player);
        if (points.size() >= cap) {
            return false;   // 满了不再记录（保留已有的锚点，不覆盖最旧）
        }
        CompoundTag p = new CompoundTag();
        p.putDouble("x", player.getX());
        p.putDouble("y", player.getY());
        p.putDouble("z", player.getZ());
        p.putString("dim", player.level().dimension().location().toString());
        points.add(p);
        player.getPersistentData().put(KEY_POINTS, points);
        DiceGameMod.LOGGER.info("[技能] 暗影猎手 {} 记录坐标（{}，{}，{}）{}/{}",
                player.getName().getString(),
                String.format("%.1f", player.getX()), String.format("%.1f", player.getY()),
                String.format("%.1f", player.getZ()), points.size(), cap);
        return true;
    }

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------

    /** 这个玩家当前装备的是不是暗影猎手（role_09）的技能卡。 */
    public static boolean isShadowHunter(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_SHADOW_HUNTER;
    }

    /** 当前坐标存储上限：潜能突破 5，否则 3。 */
    public static int cap(ServerPlayer player) {
        return RoleState.potential(player) ? POINTS_CAP_POTENTIAL : POINTS_CAP;
    }

    /** 读记录点列表（返回副本，调用方可安全读；未初始化返回空表）。 */
    private static ListTag points(ServerPlayer player) {
        var data = player.getPersistentData();
        if (!data.contains(KEY_POINTS, Tag.TAG_LIST)) {
            return new ListTag();
        }
        return data.getList(KEY_POINTS, Tag.TAG_COMPOUND).copy();
    }

    /** 记录点显示文字：「记录点 N · (x, y, z) · 维度」。 */
    private static String label(int index, CompoundTag p) {
        String dim = p.getString("dim");
        String shortDim = dim.contains(":") ? dim.substring(dim.indexOf(':') + 1) : dim;
        return "记录点 " + (index + 1) + " · ("
                + Math.round(p.getDouble("x")) + ", "
                + Math.round(p.getDouble("y")) + ", "
                + Math.round(p.getDouble("z")) + "）· " + shortDim;
    }

    /** 把维度 id 字符串解析成 {@link ServerLevel}；取不到返回 null。 */
    private static ServerLevel resolveLevel(ServerPlayer player, String dim) {
        var server = player.getServer();
        if (server == null || dim == null || dim.isEmpty()) {
            return null;
        }
        ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION,
                ResourceLocation.parse(dim));
        return server.getLevel(key);
    }

    /** 把当前坐标与朝向写进「开启前位置」。 */
    private static void savePrevPos(ServerPlayer player) {
        CompoundTag prev = new CompoundTag();
        prev.putDouble("x", player.getX());
        prev.putDouble("y", player.getY());
        prev.putDouble("z", player.getZ());
        prev.putFloat("yRot", player.getYRot());
        prev.putFloat("xRot", player.getXRot());
        prev.putString("dim", player.level().dimension().location().toString());
        player.getPersistentData().put(KEY_PREV, prev);
    }


}
