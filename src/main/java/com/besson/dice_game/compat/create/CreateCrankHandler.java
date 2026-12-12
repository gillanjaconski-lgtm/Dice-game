package com.besson.dice_game.compat.create;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;

import com.simibubi.create.AllBlocks;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.level.BlockEvent;

/**
 * 「曲柄」筹码的生效逻辑：把玩家<b>下蹲放置</b>的 Create 手摇曲柄，
 * 就地替换成我们的「永动曲柄」。
 *
 * <h2>触发条件（缺一不可）</h2>
 * <ol>
 *   <li>放置者是服务端玩家；</li>
 *   <li>放下的方块是 {@code create:hand_crank}；</li>
 *   <li>玩家装配了 {@code create_crank} 筹码；</li>
 *   <li>玩家<b>下蹲</b>（明确表达「我要变成永动」的意图，避免误触）；</li>
 *   <li>方块值 ≥ {@link CreateDispatch#CRANK_COST}。</li>
 * </ol>
 *
 * <h2>★ 关键：为什么必须延后一个 tick</h2>
 * <p>任务书假设 {@code BlockEvent.EntityPlaceEvent} 在方块<b>已放置后</b>触发。
 * 实测反汇编 {@code CommonHooks#onPlaceItemIntoWorld}（NeoForge 21.1.262）确认
 * <b>恰恰相反</b>：</p>
 * <pre>
 *   104: ItemStack.copy()                     // 保存快照
 *   110: Item.useOn(...)                      // ← 方块在这里被真正写进世界
 *   202: capturedBlockSnapshots 判定
 *   251: EventHooks.onBlockPlace(...)         // ← EntityPlaceEvent 在这里触发
 *   341: 遍历 snapshots 补 onPlace / markAndNotifyBlock
 * </pre>
 * <p>也就是说事件触发时，方块<b>已经</b>在世界里了（{@code Item.useOn} 已执行完），
 * 但 {@code onPlace} / {@code markAndNotifyBlock} 还没补完。此时若直接
 * {@code level.setBlock(...)}，紧接着原版还会对<b>旧快照</b>做
 * {@code markAndNotifyBlock}，可能把我们的方块状态覆盖回去，或留下不一致的
 * 邻居更新。</p>
 *
 * <p>所以用 {@code server.execute(...)} 把替换推到<b>当前 tick 的主线程任务队列末尾</b>，
 * 等整个放置流程彻底结束再替换。这样既避开竞争，又不引入额外延迟
 * （仍在同一 tick 内完成，玩家看不到闪烁）。</p>
 *
 * <h2>素材合规</h2>
 * <p>本类只做方块状态替换与层数读写，<b>不复制</b>任何 Create 的资源。</p>
 */
public final class CreateCrankHandler {

    private CreateCrankHandler() {
    }

    @SubscribeEvent
    public static void onPlace(BlockEvent.EntityPlaceEvent event) {
        // ---- 1. 只处理服务端玩家 ----
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }

        // ---- 2. 放下的必须是 Create 的手摇曲柄 ----
        BlockState placed = event.getPlacedBlock();
        if (!placed.is(AllBlocks.HAND_CRANK.get())) {
            return;
        }

        // ---- 3. 必须装配了曲柄筹码 ----
        if (!ChipLoadout.equippedIds(player).contains(CreateDispatch.CRANK_CHIP_ID)) {
            return;
        }

        // ---- 4. 必须下蹲 ----
        if (!player.isShiftKeyDown()) {
            return;
        }

        final BlockPos pos = event.getPos();

        // ---- 5. 方块值判定与扣除（先在事件里判定，避免延迟后玩家状态已变） ----
        // 创造模式免消耗：canAfford 在创造模式下只要求「装了方块系筹码」，
        // spend 也相应不改数据（语义照 Artifacts 的氦气火烈鸟，见 LayerStore）。
        //
        // ★ 方块值不足时<b>静默放弃</b>：不替换、不提示。
        //   表现就是「原版手摇曲柄留在原地」，玩家照常能摇 —— 这是用户明确要求的，
        //   不要加任何 displayClientMessage。
        if (!LayerStore.canAfford(player, LayerKind.BLOCK, CreateDispatch.CRANK_COST)) {
            return;
        }
        int spent = LayerStore.spend(player, LayerKind.BLOCK, CreateDispatch.CRANK_COST);
        if (spent < CreateDispatch.CRANK_COST) {
            // spend 只扣增量段；若基础段占满了显示值，这里可能扣不到。
            // 已扣到的部分退回，避免白扣。同样静默放弃。
            LayerStore.refund(player, LayerKind.BLOCK, spent);
            return;
        }

        // ---- 6. 延后到本 tick 末替换，等放置流程彻底结束 ----
        final boolean free = LayerStore.isFreeInCreative(player, LayerKind.BLOCK);
        level.getServer().execute(() -> replace(level, pos, player, spent, free));
    }

    /**
     * 就地替换成永动曲柄，保留原方块的 {@code FACING}。
     *
     * @param level  服务端世界
     * @param pos    方块位置
     * @param player 触发者（用于提示与日志）
     * @param spent  实际消耗的方块值（创造模式下为「记账值」，并未真扣）
     * @param free   是否创造模式免消耗
     */
    private static void replace(ServerLevel level, BlockPos pos, ServerPlayer player,
            int spent, boolean free) {
        // 延迟执行后必须重新校验：这期间方块可能被破坏、被替换、区块被卸载
        BlockState current = level.getBlockState(pos);
        if (!current.is(AllBlocks.HAND_CRANK.get())) {
            // 方块已不是手摇曲柄：退回方块值，避免玩家白花。
            // 用 refund 而不是 add —— 创造模式那次 spend 本来就没扣，
            // 直接 add 会凭空造出方块值。
            LayerStore.refund(player, LayerKind.BLOCK, spent);
            return;
        }

        BlockState replaced = CreateDispatch.CRANK_BLOCK.get()
                .defaultBlockState()
                .setValue(CreateCrankBlock.FACING, current.getValue(CreateCrankBlock.FACING));

        level.setBlock(pos, replaced, Block.UPDATE_ALL);

        // ---- 7. 女仆装应力快照 ----
        // 放置那一刻玩家的方块值上限决定档位，写进新 BE 后<b>固定</b>：
        // 之后玩家再装 / 卸女仆装、上限再涨，这个曲柄都不变（用户明确要求）。
        //
        // 时序安全性已实测确认：Level.setBlock → LevelChunk.setBlockState 在完成
        // newBlockEntity + addAndRegisterBlockEntity 之后才 return，
        // 且 getBlockEntity 用 EntityCreationType.IMMEDIATE（查不到就现场造）。
        // 所以这里拿到的一定是刚造好的那个 BE，不会 null。
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof CreateCrankBlockEntity crankBe) {
            crankBe.setMaidBonusCapacity(CrankStressTiers.bonusCapacityFor(player));
        } else {
            // 理论上不会发生。真发生了就按「无加成」处理（BE 里字段默认 0），
            // 并留日志 —— 不要在这里补算，那会破坏「快照」语义。
            DiceGameMod.LOGGER.warn(
                    "[联动] 曲柄：{} 放置后取不到 CreateCrankBlockEntity，女仆装加成按 0 处理",
                    pos);
        }

        // 触发成功时<b>不</b>播提示字幕（用户要求）。
        // 注意：上面两处「方块值不足」是错误提示，必须保留。
        DiceGameMod.LOGGER.info(
                "[联动] 曲柄：{} 在 {} 放置了永动曲柄（耗 {} 方块值{}）",
                player.getName().getString(), pos, spent, free ? "，创造模式免消耗" : "");
    }
}
