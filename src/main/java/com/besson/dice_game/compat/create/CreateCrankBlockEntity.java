package com.besson.dice_game.compat.create;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.kinetics.base.GeneratingKineticBlockEntity;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 永动曲柄的方块实体：永远以 Create 手摇曲柄的转速旋转，并输出与手摇曲柄
 * 完全一致的应力容量。
 *
 * <h2>应力跟随 Create 配置（核心需求）</h2>
 * <p>Create 的应力公式是：</p>
 * <pre>
 *   实际 SU = calculateAddedStressCapacity() × |getGeneratedSpeed()|
 * </pre>
 * <p>{@code calculateAddedStressCapacity()} 的实现（javap 确认）是
 * {@code BlockStressValues.getCapacity(getStressConfigKey())}。所以只要让
 * {@link #getStressConfigKey()} 返回 {@code AllBlocks.HAND_CRANK}，
 * 玩家改 {@code create-server.toml} 里的
 * {@code stressValues.v2.capacity.hand_crank}（默认 {@code 8.0}）时，
 * 我们的曲柄就同步变化：{@code 8.0 × 32 RPM = 256 SU}。</p>
 *
 * <h2>为什么不继承 {@code HandCrankBlockEntity}</h2>
 * <p>它的 {@code getStressConfigKey()} 字节码是：</p>
 * <pre>
 *   AllBlocks.HAND_CRANK.has(this.getBlockState())
 *       ? AllBlocks.HAND_CRANK.get()
 *       : AllBlocks.COPPER_VALVE_HANDLE.get()
 * </pre>
 * <p>我们的方块是 {@code dice_game:create_crank}，不是
 * {@code create:hand_crank}，{@code has(...)} 返回 {@code false}，于是会
 * fallback 到<b>铜阀门手柄</b>的容量。玩家改 {@code hand_crank} 配置时我们的曲柄
 * 不会跟着变 —— 直接违反需求。所以自己重写，<b>无条件</b>返回
 * {@code HAND_CRANK}。</p>
 *
 * <p>注意这与「不要继承 {@code HandCrankBlockEntity}」不矛盾：问题不在继承本身，
 * 而在它那个「不匹配就 fallback」的判定。我们绕开继承、自己写死正确的 key，
 * 就同时拿到了正确行为和跟随配置的能力。</p>
 *
 * <h2>为什么不继承 {@code HandCrankBlockEntity} 的另一个原因</h2>
 * <p>它的 {@code getGeneratedSpeed()} 里有 {@code inUse} 计数：玩家不摇的时候
 * {@code inUse == 0}，转速就是 0。我们要的是<b>永远旋转</b>，所以转速必须恒为
 * {@code 32 RPM}（经朝向换算符号）。</p>
 *
 * <h2>许可</h2>
 * <p>继承自 Create 的 {@link GeneratingKineticBlockEntity}。Create 的<b>代码</b>是
 * MIT 许可（Copyright (c) The Create Team / The Creators of Create），允许继承与
 * 修改，前提是保留版权声明 —— 见 {@code THIRD_PARTY_LICENSES.md}。
 * Create 的<b>素材</b>是 All Rights Reserved，本类<b>不复制</b>任何素材。</p>
 */
public class CreateCrankBlockEntity extends GeneratingKineticBlockEntity {

    /**
     * 是否反向旋转（右键切换）。
     *
     * <p>语义与 Create 的 {@code HandCrankBlockEntity#backwards} 一致（javap 确认该字段
     * 是 {@code public boolean backwards}）。区别只在于我们不用它表达「玩家往哪边摇」，
     * 而是表达「这个永动曲柄朝哪个方向转」—— 由玩家空手右键切换。</p>
     *
     * <p><b>必须持久化</b>：不写进 NBT 的话，区块卸载 / 重启游戏后方向会退回正转，
     * 玩家会以为「右键没生效」。见 {@link #write}/{@link #read}。</p>
     */
    private boolean backwards = false;

    /**
     * 放置时快照的「女仆装应力加成」capacity <b>增量</b>。
     *
     * <p>{@code 0} 表示放置时玩家没装备女仆装 —— 此时曲柄只提供 Create 手摇曲柄的
     * 基础容量（默认 {@code 8.0}，即 256 SU），行为与加女仆装之前完全一致。</p>
     *
     * <h2>★ 放置时快照，之后固定</h2>
     * <p>玩家后续装 / 卸女仆装、改变方块值上限，都<b>不影响已放置的曲柄</b>。
     * 这是用户明确要求的（见 {@code 开发日志/备忘录-摇柄筹码.md} §1.7），
     * 同时封死一条套利路径：若不快照，玩家可以「先放一堆永动曲柄，再吃筹码拉上限」
     * 白嫖高应力。</p>
     *
     * <h2>为什么是 capacity 而不是 SU</h2>
     * <p>{@link #calculateAddedStressCapacity()} 的返回值单位是 capacity；
     * 实际 SU = capacity × 转速。换算与档位表全部集中在
     * {@link CrankStressTiers}，本字段只存换算后的结果。</p>
     *
     * <p><b>必须持久化</b>：不写进 NBT 的话，区块卸载 / 重启游戏后加成会丢，
     * 表现为「曲柄转着转着应力变回 256」。见 {@link #write}/{@link #read}。</p>
     */
    private float maidBonusCapacity = 0f;

    /** 是否反向旋转。供渲染 / 调试 / 将来护目镜文案使用。 */
    public boolean isBackwards() {
        return backwards;
    }

    /**
     * 快照写入女仆装加成（由 {@link CreateCrankHandler} 在替换方块后调用）。
     *
     * <p><b>三步缺一不可</b>：</p>
     * <ol>
     *   <li>写 {@link #maidBonusCapacity}；</li>
     *   <li>{@code notifyStressCapacityChange(新总容量)} —— 只改字段不通知，
     *       动能网络里记的还是旧容量，表现为「写了但机器没反应」。这里<b>不</b>用
     *       {@code updateGeneratedRotation()}，因为转速没变（恒 32 RPM），
     *       它内部只在速度变化时才重算容量，见下；</li>
     *   <li>{@code setChanged()} 标记区块存档。</li>
     * </ol>
     *
     * <h2>为什么不用 {@code updateGeneratedRotation()}</h2>
     * <p>javap 实证它的字节码是「取 {@code getGeneratedSpeed()} 与当前 {@code speed}
     * 比较 → 不同才 {@code applyNewSpeed}」，之后才进
     * {@code notifyStressCapacityChange(calculateAddedStressCapacity())} 分支。
     * 我们的永动曲柄转速恒定 32 RPM，速度<b>永远相同</b>，
     * {@code applyNewSpeed} 不会走，但容量通知那段在 {@code hasNetwork() && 速度 != 0}
     * 时仍会执行 —— 也就是「能生效但绕了一大圈」。直接调
     * {@code notifyStressCapacityChange} 更精确、更省，且不依赖那个副作用。</p>
     *
     * <p><b>注意</b>：{@code notifyStressCapacityChange} 是
     * {@code GeneratingKineticBlockEntity} 上的 {@code protected void}（javap 确认），
     * 只能在服务端调 —— 它在客户端也会去动网络对象，没有意义。
     * 外面还套了一层 {@code hasNetwork()}，与 {@code updateGeneratedRotation} 里
     * 「{@code hasNetwork() && 速度 != 0} 才通知容量」的判据保持一致：
     * 刚放下、网络还没建好时不必通知，网络建好时 {@code initialize()} 会走一次
     * {@code updateGeneratedRotation}，那时自然读到正确的容量。</p>
     *
     * @param capacity capacity 增量（{@code <= 0} 表示无加成）
     */
    public void setMaidBonusCapacity(float capacity) {
        float value = Math.max(0f, capacity);
        if (Math.abs(this.maidBonusCapacity - value) < 1e-4f) {
            // 同值重复写入（例如放置流程被重跑）：不必惊动动能网络
            return;
        }
        this.maidBonusCapacity = value;
        if (level != null && !level.isClientSide && hasNetwork()) {
            notifyStressCapacityChange(calculateAddedStressCapacity());
        }
        setChanged();
        sendData();
    }

    /** 当前快照的 capacity 增量（供调试 / 护目镜文案用）。 */
    public float getMaidBonusCapacity() {
        return maidBonusCapacity;
    }

    /**
     * 切换旋转方向，<b>立即生效</b>并标记存档。
     *
     * <p>三步缺一不可：</p>
     * <ol>
     *   <li>翻 {@link #backwards}；</li>
     *   <li>{@code updateGeneratedRotation()} —— 它内部先取 {@code getGeneratedSpeed()}
     *       与当前 {@code speed} 比较，不同则 {@code applyNewSpeed(old, new)} 并通知
     *       动能网络重算。javap 确认该方法<b>在客户端直接 return</b>
     *       （{@code level.isClientSide} 判断在最前面），所以只能服务端调；</li>
     *   <li>{@code setChanged()} 标记区块存档。</li>
     * </ol>
     *
     * <p><b>为什么还要 {@code sendData()}</b>：{@link #backwards} 只在服务端翻，
     * 客户端渲染器靠 {@code getAngleForBe} 读的是 BE 同步下来的 {@code speed}
     * （{@code updateGeneratedRotation} 会经网络同步速度），所以视觉上会跟着反转。
     * 但为了让客户端也拿到 {@code Backwards} 标记本身（例如将来做护目镜文案），
     * 这里补一次 {@code sendData()} 把 {@link #write} 的内容推给客户端。
     * javap 确认 {@code SyncedBlockEntity#sendData()} 只在 {@code ServerLevel} 上真正发包。</p>
     */
    public void toggleDirection() {
        backwards = !backwards;
        updateGeneratedRotation();
        setChanged();
        sendData();
    }

    /**
     * 两参构造器，符合 {@code BlockEntityType.Builder.of} 要求的
     * {@code (BlockPos, BlockState) -> BE} 签名。
     *
     * <p><b>为什么能从 {@link CreateDispatch#CRANK_BE} 取类型</b>：
     * {@code DeferredRegister.register(...)} 在<b>调用当刻</b>就返回 holder 并赋给该字段，
     * 而本构造器只在<b>世界加载、需要造 BE 时</b>才被调用 —— 那时字段早已赋值。
     * 所以 {@code CRANK_BE.get()} 安全，不会 NPE，也不会造成循环初始化。</p>
     *
     * <p>这样写的好处是：不必在 {@code CreateDispatch} 里搞一个「工厂引用自己」
     * 的别扭结构，也不必给 BE 暴露三参构造器。</p>
     */
    public CreateCrankBlockEntity(BlockPos pos, BlockState state) {
        super(CreateDispatch.CRANK_BE.get(), pos, state);
    }

    /**
     * 放下 / 区块加载时立刻起转。
     *
     * <p><b>为什么必须调 {@code updateGeneratedRotation()}</b>：BE 刚构造时
     * {@code speed} 字段是 0，如果不主动触发一次，动能网络里这个源的速度就是 0，
     * 表现为「轴在空转、不带动任何东西」。{@code GeneratingKineticBlockEntity#tick}
     * 只在 {@code reActivateSource} 为真时才更新，构造期不会自动发生。</p>
     *
     * <p>判定条件照抄 {@code CreativeMotorBlockEntity#initialize}（javap 确认）：
     * {@code !hasSource() || getGeneratedSpeed() > getTheoreticalSpeed()}。</p>
     */
    @Override
    public void initialize() {
        super.initialize();
        if (!hasSource() || getGeneratedSpeed() > getTheoreticalSpeed()) {
            updateGeneratedRotation();
        }
    }

    /**
     * 恒定转速：Create 手摇曲柄的 32 RPM，按朝向换算正负号，再按 {@link #backwards} 取反。
     *
     * <p><b>状态防御</b>：先确认当前方块确实是 {@link CreateCrankBlock}。
     * 如果方块被 {@code /setblock} 换成别的、而 BE 还没来得及移除，这里返回 0，
     * 避免「幽灵 BE 凭空发电」。这个 {@code instanceof} 判定照抄
     * {@code CreativeMotorBlockEntity#getGeneratedSpeed} 与
     * {@code HandCrankBlockEntity#getGeneratedSpeed} 的做法。</p>
     *
     * <p>转速取自 {@link CreateCrankBlock#ROTATION_SPEED}（= Create 当前
     * {@code HandCrankBlock#getRotationSpeed()} 的 32），而不是写死字面量，
     * 便于将来一处调整。</p>
     *
     * <p><b>★ 反向的实现方式</b>：{@code convertToDirection(float, Direction)} 的语义是
     * 「正轴方向原样、负轴方向取反」（javap 确认字节码为
     * {@code axisDirection == POSITIVE ? speed : -speed}）。所以传负数进去，
     * 负轴一侧就自然变正 —— 这正是我们要的「整体反向」。
     * 不要在外面再乘一次符号，否则会和朝向抵消、出现「只有一半朝向能反转」的怪现象。</p>
     */
    @Override
    public float getGeneratedSpeed() {
        if (!(getBlockState().getBlock() instanceof CreateCrankBlock)) {
            return 0;
        }
        int rpm = CreateCrankBlock.ROTATION_SPEED;
        return convertToDirection(backwards ? -rpm : rpm,
                getBlockState().getValue(CreateCrankBlock.FACING));
    }

    /**
     * 应力配置键：<b>无条件</b>返回 Create 的手摇曲柄。
     *
     * <p>这是「应力跟随 Create 配置」的唯一实现点。详见类注释。</p>
     */
    @Override
    protected Block getStressConfigKey() {
        return AllBlocks.HAND_CRANK.get();
    }

    /**
     * 应力容量：Create 手摇曲柄的基础值 + 女仆装快照加成。
     *
     * <h2>为什么覆写而不是用 {@code BlockStressValues.CAPACITIES}</h2>
     * <p>{@code CAPACITIES} 是「<b>方块类型</b> → 容量」的映射
     * （{@link CreateDispatch#commonSetup()} 里已经用它把我们的方块挂到
     * {@code hand_crank} 的配置值上）。它按方块类型查表，<b>拿不到「是哪个玩家放的」</b>，
     * 而女仆装加成依赖放置者当时的方块值上限，必须存在 BE 上。
     * 所以基础值走 {@code CAPACITIES}（即 {@code super}），加成走 BE 字段。</p>
     *
     * <h2>★ {@code lastCapacityProvided} 必须同步</h2>
     * <p>javap 实证 {@code KineticBlockEntity#calculateAddedStressCapacity()} 的字节码是：</p>
     * <pre>
     *   getStressConfigKey → BlockStressValues.getCapacity → d2f
     *   → fstore_1 → aload_0, fload_1, putfield lastCapacityProvided
     *   → fload_1, freturn
     * </pre>
     * <p>即「查表 + 写 {@code lastCapacityProvided}」两件事。绕开它却不补写，
     * 护目镜 / 应力表会读到旧值，<b>区块重载时应力网漂移</b>（这是从 muhc 学到的坑）。
     * 所以返回自定义值前必须把同一个值写进该字段。</p>
     *
     * <p>{@code lastCapacityProvided} 是 {@code KineticBlockEntity} 的
     * {@code protected float}（javap 确认），本类作为子类可直接赋值。</p>
     *
     * <p><b>{@code super} 的语义</b>：走 {@code BlockStressValues.getCapacity(
     * getStressConfigKey())}，即 {@code hand_crank} 配置的 {@code 8.0}。
     * 这是<b>正确</b>的 —— 基础应力跟随 Create 配置，玩家改
     * {@code create-server.toml} 后立即生效，我们只在其上叠固定增量。</p>
     */
    @Override
    public float calculateAddedStressCapacity() {
        float base = super.calculateAddedStressCapacity();
        if (maidBonusCapacity <= 0f) {
            return base;
        }
        float total = base + maidBonusCapacity;
        this.lastCapacityProvided = total;
        return total;
    }

    // ------------------------------------------------------------------
    // NBT 持久化
    // ------------------------------------------------------------------

    /**
     * <b>★ 1.21.1 + Create 6.0.10 的正确序列化入口是 {@code write} / {@code read}，
     * 不是 {@code saveAdditional} / {@code loadAdditional}。</b>
     *
     * <p>javap 实证的调用链：</p>
     * <pre>
     *   SmartBlockEntity.saveAdditional(CompoundTag, Provider)   ← public final
     *       → write(tag, provider, false)                        ← 我们要覆写的
     *   SmartBlockEntity.loadAdditional(CompoundTag, Provider)
     *       → read(tag, provider, false)
     * </pre>
     * <p>注意 {@code saveAdditional} 在 {@code SmartBlockEntity} 里是
     * {@code public final}（javap 确认），<b>根本不能覆写</b>；
     * 而 {@code write}/{@code read} 是 {@code protected}，可以覆写。
     * 所以任务书里「可能是 {@code saveAdditional}/{@code loadAdditional}」的猜测
     * 在 Create 的 BE 体系下<b>不成立</b> —— 那两个是 vanilla {@code BlockEntity}
     * 的入口，被 Create 的 {@code SmartBlockEntity} 用 final 封死并转调
     * {@code write}/{@code read}。</p>
     *
     * <p>字段名 {@code "Backwards"} 与 Create 的 {@code HandCrankBlockEntity} 保持一致，
     * 便于将来做存档迁移或对照调试。</p>
     */
    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.putBoolean("Backwards", backwards);
        tag.putFloat("MaidBonus", maidBonusCapacity);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        backwards = tag.getBoolean("Backwards");
        // 旧存档没有这个键：getFloat 返回 0，等价于「无加成」，向后兼容
        maidBonusCapacity = tag.getFloat("MaidBonus");
    }
}
