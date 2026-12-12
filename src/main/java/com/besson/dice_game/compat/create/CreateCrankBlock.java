package com.besson.dice_game.compat.create;

import com.simibubi.create.AllShapes;
import com.simibubi.create.content.kinetics.base.DirectionalKineticBlock;
import com.simibubi.create.foundation.block.IBE;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 「永动曲柄」方块：外观与碰撞箱沿用 Create 的手摇曲柄，但方块实体换成我们自己的，
 * 使它在放下后<b>永远以 Create 手摇曲柄的转速旋转</b>。
 *
 * <h2>为什么继承 {@link DirectionalKineticBlock}，而不是 Create 的 {@code HandCrankBlock}</h2>
 * <p>Create 的<b>代码</b>是 MIT 许可，本可继承 {@code HandCrankBlock}。但 javap 确认：</p>
 * <pre>
 * public class HandCrankBlock extends DirectionalKineticBlock
 *     implements IBE&lt;HandCrankBlockEntity&gt;, ProperWaterloggedBlock
 * </pre>
 * <p>它已经 {@code implements IBE<HandCrankBlockEntity>}。而 Java <b>不允许</b>同一个类
 * 对同一接口给出两个不同泛型实参，所以
 * {@code extends HandCrankBlock implements IBE<CreateCrankBlockEntity>} <b>编译不过</b>。</p>
 *
 * <p>更麻烦的是：即使只覆写 {@code getBlockEntityClass()} 绕过泛型冲突，
 * {@code HandCrankBlock#useItemOn} 内部会调 {@code withBlockEntityDo(level, pos, be -> ...)}，
 * 其泛型实参是 {@code HandCrankBlockEntity}。该方法经 {@code IBE#getBlockEntity} 取到 BE 后，
 * 字节码里会插入 {@code checkcast HandCrankBlockEntity}。我们的 BE 不是它的子类，
 * 玩家右键曲柄时就会 <b>ClassCastException 崩服</b>。</p>
 *
 * <p>所以这里走「组合而非继承」：继承更底层的 {@link DirectionalKineticBlock}，
 * 自己实现手摇曲柄那 7 个必要行为。方法体语义逐条对照 Create 6.0.10 的字节码实现
 * （MIT，版权声明见 {@code THIRD_PARTY_LICENSES.md}）。</p>
 *
 * <h2>为什么不继承 {@code HandCrankBlockEntity}</h2>
 * <p>它的 {@code getStressConfigKey()} 是
 * {@code AllBlocks.HAND_CRANK.has(state) ? HAND_CRANK : COPPER_VALVE_HANDLE}
 * （javap 确认）。我们的方块不是 {@code create:hand_crank}，{@code has(...)} 返回
 * {@code false}，会 fallback 到<b>铜阀门手柄</b>的应力配置 —— 玩家改 Create 的
 * {@code hand_crank} 容量时我们的曲柄不跟着变，违反需求。
 * 见 {@link CreateCrankBlockEntity#getStressConfigKey()}。</p>
 *
 * <h2>素材合规（重要）</h2>
 * <p>Create 的<b>代码</b>是 MIT，但其 <b>素材</b>（{@code src/main/resources/assets/}）
 * 是 <b>All Rights Reserved</b>。本模组<b>不复制任何</b> Create 的 json/png 文件：</p>
 * <ul>
 *   <li>方块模型 → {@code {"parent": "create:block/hand_crank/block"}} 运行时继承；</li>
 *   <li>物品模型 → {@code {"parent": "create:block/hand_crank/item"}} 运行时继承；</li>
 *   <li>掉落物 → {@code AllBlocks.HAND_CRANK.asStack()} 运行时构造；</li>
 *   <li>手柄动画 → {@code AllPartialModels.HAND_CRANK_HANDLE} 运行时引用；</li>
 *   <li>碰撞箱 → {@code AllShapes.CRANK} 运行时引用。</li>
 * </ul>
 * <p>详见 {@code THIRD_PARTY_LICENSES.md}。</p>
 */
public class CreateCrankBlock extends DirectionalKineticBlock
        implements IBE<CreateCrankBlockEntity> {

    /**
     * Create 手摇曲柄的转速（RPM）。
     *
     * <p>取自 {@code HandCrankBlock#getRotationSpeed()} 的当前实现（javap 确认是
     * {@code return 32}）。这里存成常量而不是每次去反射取，是因为
     * {@code getGeneratedSpeed()} 每 tick 都会被调用，反射开销不必要；
     * 若将来 Create 改了这个值，改这一处常量即可。</p>
     */
    public static final int ROTATION_SPEED = 32;

    public CreateCrankBlock(Properties properties) {
        super(properties);
    }

    // ------------------------------------------------------------------
    // 状态定义与放置
    // ------------------------------------------------------------------

    /**
     * 只注册 {@code FACING}。
     *
     * <p>Create 的 {@code HandCrankBlock} 还会注册 {@code WATERLOGGED}
     * （它 implements {@code ProperWaterloggedBlock}）。我们不需要含水行为，
     * 所以<b>故意不注册</b> —— 这样 {@code blockstates/create_crank.json} 的
     * variants 只需按 facing 分 6 种，不必再乘 2 种含水状态。</p>
     */
    @Override
    protected void createBlockStateDefinition(
            StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    /**
     * 放置朝向，逐条对照 Create 的实现：
     * <ul>
     *   <li>{@code getPreferredFacing} 返回 null（无相邻动能轴可对齐）→ 用点击面；</li>
     *   <li>玩家<b>下蹲</b> → 也用点击面（这样能手动指定朝向）；</li>
     *   <li>否则 → 用 {@code getPreferredFacing().getOpposite()}（自动贴着相邻轴）。</li>
     * </ul>
     */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction preferred = getPreferredFacing(context);
        if (preferred == null
                || (context.getPlayer() != null && context.getPlayer().isShiftKeyDown())) {
            return defaultBlockState().setValue(FACING, context.getClickedFace());
        }
        return defaultBlockState().setValue(FACING, preferred.getOpposite());
    }

    /**
     * 必须贴着有碰撞箱的面：曲柄的 {@code FACING} 是「手柄朝外」的方向，
     * 所以支撑面在 {@code FACING.getOpposite()} 一侧。
     */
    @Override
    public boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        Direction supportSide = state.getValue(FACING).getOpposite();
        BlockPos supportPos = pos.relative(supportSide);
        return !level.getBlockState(supportPos)
                .getCollisionShape(level, supportPos)
                .isEmpty();
    }

    // ------------------------------------------------------------------
    // 右键：切换旋转方向
    // ------------------------------------------------------------------

    /**
     * <b>空手 + 下蹲</b>右键切换旋转方向（正转 ⇄ 反转）。
     *
     * <h2>★ 为什么用 {@code useWithoutItem} 而不是 {@code useItemOn}</h2>
     * <p>javap 实证 1.21.1 的调用顺序（{@code ServerPlayerGameMode#useItemOn}）：</p>
     * <pre>
     *  265: BlockState.useItemOn(...)                  // 先试「手持物品」
     *  297: if (result == PASS_TO_DEFAULT_BLOCK_INTERACTION) &amp;&amp; hand == MAIN_HAND
     *  317:     BlockState.useWithoutItem(...)         // 才轮到「空手」
     * </pre>
     * <p>也就是说 {@code useWithoutItem} 的默认语义<b>本来就是「手里没东西，或物品不消费」</b>，
     * 而且它<b>不会</b>抢在 {@code ItemStack.useOn} 之前执行。因此：</p>
     * <ul>
     *   <li>玩家手持方块右键 → {@code useItemOn} 走原版放置逻辑，方块照常放下，
     *       我们<b>不</b>触发方向切换（正合需求：放置优先）；</li>
     *   <li>玩家空手右键 → {@code useItemOn} 返回 {@code PASS_TO_DEFAULT_BLOCK_INTERACTION}，
     *       于是走到这里。</li>
     * </ul>
     * <p>这正是任务书要求的「手持物品时不要抢放置」的行为，无需额外判断
     * {@code player.getMainHandItem().isEmpty()}。</p>
     *
     * <h2>★ 为什么还要额外要求「下蹲」</h2>
     * <p>用户要求切换动作是<b>空手下蹲右键</b>，而不是普通空手右键。
     * 好处是：普通空手右键曲柄仍然<b>什么都不做</b>（交回默认逻辑），
     * 避免玩家在曲柄附近频繁右键时被误触发方向切换；
     * 「下蹲 + 右键」是 Minecraft 里表达「我要对这个方块做特殊操作」的通用约定，
     * 与 Create 自己的扳手、以及本模组 {@link CreateCrankHandler} 的
     * 「下蹲放置」触发条件保持一致的交互语感。</p>
     *
     * <h2>为什么 {@code PASS} 而不是 {@code FAIL}</h2>
     * <p>javap 实证 {@code InteractionResult#consumesAction()}：</p>
     * <pre>
     *   SUCCESS / CONSUME / CONSUME_PARTIAL / SUCCESS_NO_ITEM_USED → true
     *   PASS / FAIL                                               → false
     * </pre>
     * <p>{@code PASS} 表示「这个方块不处理，把交互交回默认逻辑」，
     * 且不消费动作、不播放挥手动画 —— 正是「不下蹲时当作什么都没发生」想要的语义。
     * 而 {@code FAIL} 虽然 {@code consumesAction()} 也是 false，但它带有
     * 「明确失败」的含义，会抑制后续默认处理，语义不对，所以不用。</p>
     *
     * <h2>为什么 {@code !level.isClientSide} 才切</h2>
     * <p>{@code updateGeneratedRotation()} 内部第一句就是
     * {@code if (level == null || level.isClientSide) return;}（javap 确认），
     * 在客户端调它等于白调；而且 {@link CreateCrankBlockEntity#backwards} 是服务端权威数据，
     * 客户端乱翻会立刻被下一个 {@code sendData} 覆盖，造成视觉抖动。
     * 所以只让服务端翻，客户端等数据包。</p>
     *
     * <h2>为什么用 {@code withBlockEntityDo}</h2>
     * <p>{@code IBE#withBlockEntityDo} 的字节码是
     * {@code getBlockEntityOptional(level, pos).ifPresent(action)}（javap 确认），
     * 即<b>BE 不存在时静默跳过</b>，不会 NPE。它的泛型实参是 {@code T = CreateCrankBlockEntity}
     * （本类 {@code implements IBE<CreateCrankBlockEntity>}），
     * 所以 lambda 里拿到的直接就是我们自己的 BE 类型，无需 {@code instanceof} 转换，
     * 也不会像 {@code HandCrankBlock} 那样因泛型实参不匹配而 {@code ClassCastException}。</p>
     */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
            Player player, BlockHitResult hit) {
        // 空手 + 下蹲才切换方向；不下蹲交回默认逻辑（PASS 不消费动作、不挥手）
        if (!player.isShiftKeyDown()) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide) {
            withBlockEntityDo(level, pos, CreateCrankBlockEntity::toggleDirection);
        }
        return InteractionResult.SUCCESS;
    }

    // ------------------------------------------------------------------
    // 动能接口（IRotate 要求）
    // ------------------------------------------------------------------

    /**
     * 只有 {@code FACING} 的反方向（即支撑面那一侧）能接传动轴。
     * 与 Create 的实现一致。
     */
    @Override
    public boolean hasShaftTowards(LevelReader level, BlockPos pos, BlockState state,
            Direction direction) {
        return direction == state.getValue(FACING).getOpposite();
    }

    /** 旋转轴 = 朝向所在的轴。与 Create 的实现一致。 */
    @Override
    public Direction.Axis getRotationAxis(BlockState state) {
        return state.getValue(FACING).getAxis();
    }

    // ------------------------------------------------------------------
    // 形状与渲染
    // ------------------------------------------------------------------

    /**
     * 碰撞箱直接用 Create 的 {@code AllShapes.CRANK}（运行时引用，不复制）。
     */
    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos,
            CollisionContext context) {
        return AllShapes.CRANK.get(state.getValue(FACING));
    }

    /**
     * {@code ENTITYBLOCK_ANIMATED}：方块本体交给
     * {@link CreateCrankRenderer} 渲染（轴 + 会转的手柄），
     * 与 Create 手摇曲柄的做法一致。
     */
    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.ENTITYBLOCK_ANIMATED;
    }

    // ------------------------------------------------------------------
    // IBE：方块实体
    // ------------------------------------------------------------------

    @Override
    public Class<CreateCrankBlockEntity> getBlockEntityClass() {
        return CreateCrankBlockEntity.class;
    }

    @Override
    public BlockEntityType<? extends CreateCrankBlockEntity> getBlockEntityType() {
        return CreateDispatch.CRANK_BE.get();
    }

    // ------------------------------------------------------------------
    // 掉落：掉 Create 的手摇曲柄
    // ------------------------------------------------------------------

    /**
     * 玩家破坏时弹出 <b>Create 的手摇曲柄</b>（不是我们自己的方块物品）。
     *
     * <p>用 {@code AllBlocks.HAND_CRANK.asStack()} 在运行时构造 ItemStack，
     * <b>不复制</b>任何 Create 的资源文件。</p>
     *
     * <p><b>为什么覆写 {@code playerDestroy} 而不是 {@code getDrops}</b>：
     * 1.21.1 的 {@code Block} 没有实例方法 {@code getDrops(BlockState,
     * LootParams.Builder)}（那是 1.20 及更早的签名）；1.21 的掉落走战利品表，
     * 可覆写的实例方法只有 {@code playerDestroy}。javap 确认 1.21.1 的
     * {@code Block} 只有静态 {@code getDrops}/{@code dropResources} 和实例
     * {@code playerDestroy}。</p>
     *
     * <p>本方块<b>不注册战利品表</b>（{@code ModBlockLoot} 只处理骰子方块），
     * 所以原版不会额外掉落任何东西，正好由这里唯一负责。</p>
     */
    @Override
    public void playerDestroy(Level level,
            net.minecraft.world.entity.player.Player player,
            BlockPos pos,
            BlockState state,
            BlockEntity blockEntity,
            net.minecraft.world.item.ItemStack tool) {
        // 父类会做 IBE 的动能网络摘除等清理，必须先跑
        super.playerDestroy(level, player, pos, state, blockEntity, tool);
        if (level.isClientSide || player.isCreative()) {
            return;
        }
        Block.popResource(level, pos, com.simibubi.create.AllBlocks.HAND_CRANK.asStack());
    }
}
