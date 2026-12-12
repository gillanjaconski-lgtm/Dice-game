package com.besson.dice_game.chip;

import java.util.ArrayList;
import java.util.Map;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.FurnaceBoostData.BoostInfo;
import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * 「强化熔炉」筹码（{@code block_furnace}）：右键普通熔炉，消耗 2 方块值给它加速。
 *
 * <p>参考 time-in-a-bottle：不修改熔炉内部字段（包级私有），而是每 tick <b>额外调</b>
 * 它的 {@link BlockEntityTicker}——多 tick N 次就是 (N+1) 倍速。</p>
 *
 * <p>P 批次规则：</p>
 * <ul>
 *   <li><b>叠加</b>：每层翻倍，2 / 4 / 8 / 16 倍，最多 4 层（{@link #MAX_STACKS}）。</li>
 *   <li><b>持续</b>：每个熔炉独立 30 秒，每次叠加都刷新为「此刻 + 30 秒」。</li>
 *   <li><b>筹码冷却</b>：玩家级 30 秒，触发一次后 30 秒内无法再强化<b>任何</b>熔炉。</li>
 *   <li><b>失效</b>：只看时间到期，<b>不再看燃料</b>——燃料烧完但 30 秒未到仍然加速。</li>
 * </ul>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ChipFurnaceBoost {

    /** 消耗的方块值 */
    private static final int COST = 2;
    /** 最高叠加层数：4 层 → 2^4 = 16 倍 */
    private static final int MAX_STACKS = 4;
    /** 熔炉效果持续时长（毫秒）：每次叠加都刷新 */
    private static final long DURATION_TICKS = 600L;   // 30 秒（★ tick 口径）
    /**
     * 筹码冷却时长（tick）：玩家级，期间不能再强化任何熔炉。
     *
     * <p>冷却改走统一的 {@link ChipCooldowns}（2026-12-05）：装配界面 / HUD 的
     * 「白幕冷却遮罩」读的就是那一份（{@code ChipCooldownClient}），
     * 旧的 {@code dice_game_furnace_boost_cd} 落盘键不再读写。</p>
     */
    private static final int COOLDOWN_TICKS = 600;   // 30 秒（★ tick 口径）
    /** 筹码 id（与 {@code ChipDefs} / {@code ChipCooldownClient} 一致） */
    private static final String CHIP = "block_furnace";

    /**
     * 空闲自停闸门（2026-11-17 优化）。
     *
     * <p>改造前每 tick 无条件做三件事：{@code overworld().getGameTime()}、
     * {@code server.getAllLevels()} 遍历全部维度、每维度一次
     * {@code FurnaceBoostData.get(level)}（= {@code getServer().overworld().getDataStorage()
     * .computeIfAbsent(...)} 的 SavedData 查找）。没有任何熔炉被加速时这整套都是白跑。</p>
     *
     * <p>闸门睡过去后 {@code onServerTick} 只剩一次 boolean 判断，上面三样全省掉。</p>
     *
     * <p><b>叫醒点</b>：</p>
     * <ul>
     *   <li>{@link #onRightClickBlock} 成功登记一层加速时（{@link FurnaceBoostData#put} 之后）——
     *       这是唯一的「新活」入口。</li>
     *   <li><b>启动时</b>：{@link #onServerStarted}（{@code ServerStartedEvent}）主动 {@code arm()} 一次。
     *       {@link FurnaceBoostData} 是 {@link net.minecraft.world.level.saveddata.SavedData}，
     *       跨重启保留，所以不能只靠 put 叫醒 —— 否则重启后残留的加速状态会永久失效。
     *       开服那一次 arm 之后，第一个 tick 就会完整跑一轮把存档读进来并算出正确的
     *       {@code busy}，之后该睡就睡。</li>
     *   <li><b>兜底</b>：{@link #ensureAwake} 在闸门睡着时每 {@link #ASLEEP_RECHECK_TICKS}
     *       自查一次「存档里还有没有标记」，有就 {@code arm()}。
     *       为什么不做成每 tick 查：那样等于把省掉的 {@code getAllLevels()} 又加回来。
     *       10 秒一次 = 改造前开销的 1/200，且能兜住「开服 arm 之后又有别的途径写进数据」
     *       这类没预料到的路径。</li>
     * </ul>
     */
    private static final com.besson.dice_game.util.TickGate GATE =
            new com.besson.dice_game.util.TickGate("furnace-boost");

    /** 睡着时的自查周期（tick）：10 秒一次，只查「有没有标记」，不做任何 tick 转发 */
    private static final int ASLEEP_RECHECK_TICKS = 200;

    /** 睡着时的自查计时 */
    private static int asleepRecheck;

    private ChipFurnaceBoost() {
    }

    /** 开服：存档里的加速标记要能被接管，先叫醒一次让第一个 tick 完整跑一轮 */
    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        GATE.arm();
        asleepRecheck = 0;
    }

    /** 右键熔炉 → 叠加一层 + 刷新持续 + 进入筹码冷却 */
    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        // 同一次右键会按「主手 → 副手」各发一次 RightClickBlock；只认主手，避免一次点击连触两次
        if (event.getHand() != net.minecraft.world.InteractionHand.MAIN_HAND) {
            return;
        }
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        BlockPos pos = event.getPos();
        BlockState state = level.getBlockState(pos);
        // 只对普通熔炉生效，排除高炉和烟熏炉
        if (!state.is(Blocks.FURNACE)) {
            return;
        }
        if (!ChipLoadout.equippedIds(player).contains(CHIP)) {
            return;
        }

        // ① 筹码冷却检查（玩家级，30 秒内不能触发任何一次强化）。
        //    冷却走统一 ChipCooldowns → 装配界面 / HUD 的白幕冷却遮罩才有得画；
        //    冷却中静默返回（不再播「冷却中」ActionBar，遮罩已经表达清楚了）。
        long now = player.level().getGameTime();   // ★ tick 口径
        if (!ChipCooldowns.ready(player, CHIP)) {
            return;
        }

        // ② 叠加检查：已过期的旧状态按 0 层算
        FurnaceBoostData data = FurnaceBoostData.get(level);
        String key = FurnaceBoostData.key(level, pos);
        BoostInfo cur = data.get(key);
        int curStacks = (cur != null && now < cur.expireAt()) ? cur.stacks() : 0;
        if (curStacks >= MAX_STACKS) {
            player.displayClientMessage(
                    Component.translatable("notice.dice_game.furnace_max"), true);
            return;
        }

        // ③ 扣方块值（当前值；创造模式免消耗，见 LayerStore.canAfford）
        if (!LayerStore.canAfford(player, LayerKind.BLOCK, COST)) {
            player.displayClientMessage(
                    Component.translatable("notice.dice_game.furnace_noblocks", COST), true);
            return;
        }
        int spent = LayerStore.spend(player, LayerKind.BLOCK, COST);
        if (spent < COST) {
            return;
        }

        // ④ 叠加 + 刷新持续 + 设筹码冷却（冷却从「强化时」开始算）
        int newStacks = curStacks + 1;
        data.put(key, new BoostInfo(newStacks, now + DURATION_TICKS));
        ChipCooldowns.start(player, CHIP, COOLDOWN_TICKS);
        // 唯一的新活入口：叫醒 tick 闸门（否则闸门睡着时这条加速永远不生效）
        GATE.arm();

        int mult = 1 << newStacks;   // 2 / 4 / 8 / 16
        // 成功不播 ActionBar（筹码效果无提示：白幕遮罩 + 熔炉本身加速已经可见）
        DiceGameMod.LOGGER.info("[筹码] 强化熔炉：{} 在 {} 叠到 {} 层（{} 倍），耗 {} 方块值",
                player.getName().getString(), pos, newStacks, mult, spent);
    }

    /**
     * 每 tick：给未到期的熔炉额外 tick（2^stacks - 1）次，并清理过期 / 已失效的标记。
     *
     * <p>{@link FurnaceBoostData} 挂在主世界的数据存储上（全局唯一），所以对每个维度
     * 都要用 {@code 维度名 + "|"} 前缀过滤，保证一条标记只被它自己的维度处理一次。</p>
     *
     * <p><b>2026-11-17</b>：整轮包在 {@link #GATE} 里。睡着时只剩一次 {@code asleep()} 判断，
     * 省掉 {@code overworld().getGameTime()}、{@code getAllLevels()} 遍历、
     * 每维度的 {@code FurnaceBoostData.get(level)}（SavedData 查找）。</p>
     */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server == null) {
            return;
        }
        // 睡着时只剩「一次 boolean + 一次自查标记判断」；醒着直接进正题
        if (GATE.asleep() && !ensureAwake(server)) {
            return;
        }
        long now = server.overworld().getGameTime();   // ★ tick 口径
        boolean busy = false;
        for (ServerLevel level : server.getAllLevels()) {
            FurnaceBoostData data = FurnaceBoostData.get(level);
            if (data.all().isEmpty()) {
                continue;
            }
            // 任何一个维度还有标记 = 有活；哪怕本轮的标记全被清掉，
            // 也要让闸门再跑 3 轮确认表确实空了才睡（TickGate 的设计前提）
            busy = true;
            String prefix = level.dimension().location() + "|";
            for (Map.Entry<String, BoostInfo> en : new ArrayList<>(data.all().entrySet())) {
                String key = en.getKey();
                BoostInfo info = en.getValue();
                if (!key.startsWith(prefix)) {
                    continue;
                }
                // 到期 → 移除（新规则：只看时间，与燃料无关）
                if (now >= info.expireAt()) {
                    data.remove(key);
                    continue;
                }
                BlockPos pos = parsePos(key);
                if (pos == null) {
                    data.remove(key);
                    continue;
                }
                // 区块没加载时熔炉本来就不 tick，标记必须留着；
                // 直接 getBlockState 会同步加载区块，反而拖慢主线程。
                if (!level.isLoaded(pos)) {
                    continue;
                }
                BlockState state = level.getBlockState(pos);
                if (!state.is(Blocks.FURNACE)) {
                    data.remove(key);   // 熔炉被拆了
                    continue;
                }
                BlockEntity be = level.getBlockEntity(pos);
                if (!(be instanceof AbstractFurnaceBlockEntity)) {
                    data.remove(key);
                    continue;
                }
                @SuppressWarnings("unchecked")
                BlockEntityTicker<BlockEntity> ticker = (BlockEntityTicker<BlockEntity>)
                        state.getTicker(level, (BlockEntityType<BlockEntity>) be.getType());
                if (ticker == null) {
                    data.remove(key);
                    continue;
                }
                // 额外 tick N 次（N = 2^stacks - 1，连原版那一次共 2^stacks 次）
                // 1 层 → 1 次额外 = 2 倍；2 层 → 3 = 4 倍；3 层 → 7 = 8 倍；4 层 → 15 = 16 倍
                int extra = (1 << info.stacks()) - 1;
                for (int i = 0; i < extra; i++) {
                    ticker.tick(level, pos, state, be);
                }
            }
        }
        GATE.finish(busy);
    }

    /**
     * 存档残留兜底：{@link FurnaceBoostData} 是 SavedData，服务器重启后标记还在，
     * 但闸门是纯内存静态字段、重启后必然是「睡着」的。
     *
     * <p>{@link #onServerStarted} 已经在开服时 arm 过一次，这里是第二道保险：
     * 万一有别的途径（别的模组、命令、编辑存档）在闸门睡着期间往数据里写了标记，
     * 每 {@link #ASLEEP_RECHECK_TICKS} tick 查一次就能把闸门叫醒。</p>
     *
     * <p>只在<b>睡着</b>时被调用，所以醒着时这段代码零执行。</p>
     *
     * @return {@code true} 表示刚把闸门叫醒，调用方应继续跑完整轮
     */
    private static boolean ensureAwake(MinecraftServer server) {
        if (++asleepRecheck < ASLEEP_RECHECK_TICKS) {
            return false;
        }
        asleepRecheck = 0;
        for (ServerLevel level : server.getAllLevels()) {
            if (!FurnaceBoostData.get(level).all().isEmpty()) {
                GATE.arm();
                return true;
            }
        }
        return false;
    }

    private static BlockPos parsePos(String key) {
        int bar = key.indexOf('|');
        if (bar < 0) {
            return null;
        }
        String[] parts = key.substring(bar + 1).split(",");
        if (parts.length != 3) {
            return null;
        }
        try {
            return new BlockPos(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2]));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
