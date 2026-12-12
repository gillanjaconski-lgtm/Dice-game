package com.besson.dice_game.compat.create.mixin;

import com.besson.dice_game.compat.create.CrankStressBonus;

import com.besson.dice_game.compat.create.CrankStressTiers;

import com.simibubi.create.content.kinetics.base.GeneratingKineticBlockEntity;
import com.simibubi.create.content.kinetics.crank.HandCrankBlockEntity;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 给 Create 的<b>手摇曲柄方块实体</b>加上「女仆装」应力加成。
 *
 * <h2>★ 为什么是「新增覆写方法」而不是 {@code @Inject} / {@code @WrapOperation}</h2>
 * <p>{@code HandCrankBlockEntity} <b>自身没有声明</b> {@code calculateAddedStressCapacity()}
 * （javap 确认：它继承自 {@code GeneratingKineticBlockEntity} → {@code KineticBlockEntity}，
 * 方法声明在后者上）。{@code @Inject} 只能注入到<b>目标类自己声明</b>的方法里，
 * 所以对它注入这条路走不通。</p>
 *
 * <p>但 Mixin 允许<b>新增方法</b>。Create 的调用点是：</p>
 * <pre>
 *   KineticNetwork.updateCapacityFor / KineticNetwork.&lt;init&gt;
 *       → invokevirtual KineticBlockEntity.calculateAddedStressCapacity:()F
 * </pre>
 * <p>（javap 实证，两个调用点都是 {@code invokevirtual}）。
 * {@code invokevirtual} 按<b>运行时类型</b>选方法，所以只要目标类上存在一个同名同签名的方法，
 * 就会分派到我们新增的这个 —— 这是实测确认的（Mixin 前 8.0 → Mixin 后 999.0），
 * 线上也有 44 个先例。</p>
 *
 * <h2>★ 为什么 {@code extends GeneratingKineticBlockEntity}</h2>
 * <p>本类要调 {@code super.calculateAddedStressCapacity()} 拿 Create 的基础容量。
 * Mixin 类的 {@code extends} 必须是<b>目标的父类</b>，而不是目标类本身
 * （{@code extends HandCrankBlockEntity} 会让 {@code super.xxx} 指错对象，
 * 且目标类构造器不可用）。{@code HandCrankBlockEntity} 的直接父类就是
 * {@code GeneratingKineticBlockEntity}（javap 确认）。</p>
 *
 * <p>这个写法的线上先例：Iron's Spells 的 {@code LecternBlockEntityMixin}
 * 给 {@code LecternBlockEntity} 新增覆写父类 {@code BlockEntity} 的三个方法，
 * 结构与本类完全一致（{@code extends} 父类 + 普通 public 方法 + 直接访问继承字段）。</p>
 *
 * <h2>★ 为什么新增的是 public 方法且<b>不加</b> {@code @Unique}</h2>
 * <p>{@code @Unique} 会让 Mixin 把方法改名以避免冲突 —— 一改名就<b>不再覆写</b>
 * 父类的同名方法，虚分派就落回 Create 的原实现，整个功能失效。
 * 所以 {@code calculateAddedStressCapacity} 必须是普通 public 方法。</p>
 *
 * <p>反过来说，{@code @Unique} 只加在<b>我们自己的</b>字段和方法上
 * （{@code dice_game$maidBonusCapacity} / {@code dice_game$setMaidBonusCapacity} …），
 * 避免与 Create 或别的 Mixin 撞名。</p>
 *
 * <h2>条件加载</h2>
 * <p>本类只由 {@code dice_game.create.mixins.json} 加载，而该配置在
 * {@code neoforge.mods.toml} 里带 {@code requiredMods = ["create"]}：
 * 未装 Create 时整个配置文件不会被应用，本类<b>永远不会被触碰</b>，
 * 所以 {@code com.simibubi.*} 引用不会造成 {@code NoClassDefFoundError}。</p>
 */
@Mixin(HandCrankBlockEntity.class)
public abstract class HandCrankStressMixin extends GeneratingKineticBlockEntity implements CrankStressBonus {

    /**
     * 女仆装提供的 capacity 增量（<b>不是</b> SU）。
     *
     * <p>只由 {@link HandCrankUseMixin} 在玩家右键摇动时写入；
     * 玩家卸下女仆装后下一次右键会被写成 0，所以不需要额外的失效扫描。</p>
     *
     * <p><b>为什么不需要「正在摇」的判定</b>：容量只在转速非 0 时有意义，
     * 而手摇曲柄的转速在 {@code inUse == 0} 时就是 0
     * （{@code getGeneratedSpeed()} 字节码第一段判定 {@code inUse}）。
     * 所以「不摇的时候加成自然不起作用」是 Create 自己保证的，这里不用重复判断。</p>
     */
    @Unique
    private float dice_game$maidBonusCapacity = 0f;

    // 父类只有一个三参构造器，Mixin 类必须声明签名一致的构造器
    // （Mixin 会丢弃它，只用于通过 javac 的检查）。
    protected HandCrankStressMixin(net.minecraft.world.level.block.entity.BlockEntityType<?> type,
            net.minecraft.core.BlockPos pos,
            net.minecraft.world.level.block.state.BlockState state) {
        super(type, pos, state);
    }

    /**
     * 应力容量 = Create 手摇曲柄的基础容量 + 女仆装加成。
     *
     * <p>{@code super} 走 {@code BlockStressValues.getCapacity(getStressConfigKey())}，
     * 即 {@code hand_crank} 配置的 {@code 8.0}（256 SU）—— 基础值<b>跟随 Create 配置</b>，
     * 我们只在其上叠固定增量。数值换算见 {@link CrankStressTiers}。</p>
     *
     * <p><b>★ {@code lastCapacityProvided} 必须同步</b>：javap 实证
     * {@code KineticBlockEntity#calculateAddedStressCapacity()} 的字节码是
     * 「查表 → 写 {@code lastCapacityProvided} → 返回」。绕开它却不补写，
     * 护目镜 / 应力表读到旧值，<b>区块重载时应力网漂移</b>（muhc 的坑）。</p>
     */
    @Override
    public float calculateAddedStressCapacity() {
        float base = super.calculateAddedStressCapacity();
        if (dice_game$maidBonusCapacity <= 0f) {
            // 无加成时完全不干预，保持与 Create 原实现逐字节一致的行为
            return base;
        }
        float total = base + dice_game$maidBonusCapacity;
        this.lastCapacityProvided = total;
        return total;
    }

    /**
     * 写入加成并<b>立即通知动能网络重算</b>。
     *
     * <p><b>为什么必须通知</b>：{@code KineticNetwork} 把每个源的容量缓存在
     * {@code sources} 映射里（{@code updateCapacityFor} 的字节码就是
     * {@code sources.put(be, capacity)} + {@code updateCapacity()}）。
     * 只改字段不通知，网络里记的还是旧容量，表现为「加了但机器没反应」。</p>
     *
     * <p>用 {@code notifyStressCapacityChange} 而不是 {@code updateGeneratedRotation}：
     * 后者会先比转速，转速没变时虽然最终也会走到容量通知，但绕一圈且依赖副作用；
     * 我们只改容量，直接通知更精确。判据沿用
     * {@code updateGeneratedRotation} 里的 {@code hasNetwork()} 守卫。</p>
     */
    @Override
    public void dice_game$setMaidBonusCapacity(float capacity) {
        float value = Math.max(0f, capacity);
        if (Math.abs(this.dice_game$maidBonusCapacity - value) < 1e-4f) {
            return;
        }
        this.dice_game$maidBonusCapacity = value;
        if (this.level != null && !this.level.isClientSide && hasNetwork()) {
            notifyStressCapacityChange(calculateAddedStressCapacity());
        }
        setChanged();
    }

    @Override
    public float dice_game$getMaidBonusCapacity() {
        return dice_game$maidBonusCapacity;
    }

    /**
     * NBT 持久化：区块卸载 / 重启后加成不丢。
     *
     * <p>注入到 {@code HandCrankBlockEntity} <b>自己声明的</b> {@code write}
     * （javap 确认它是 {@code public void write(CompoundTag, Provider, boolean)}）。
     * 注意不能用 {@code saveAdditional} —— 它在 Create 的 {@code SmartBlockEntity}
     * 里是 {@code public final}，被封死了。</p>
     */
    @Inject(method = "write", at = @At("TAIL"))
    private void dice_game$writeMaidBonus(CompoundTag tag, HolderLookup.Provider registries,
            boolean clientPacket, CallbackInfo ci) {
        tag.putFloat("DiceGameMaidBonus", dice_game$maidBonusCapacity);
    }

    @Inject(method = "read", at = @At("TAIL"))
    private void dice_game$readMaidBonus(CompoundTag tag, HolderLookup.Provider registries,
            boolean clientPacket, CallbackInfo ci) {
        // 旧存档没有这个键：getFloat 返回 0，等价于「无加成」，向后兼容
        dice_game$maidBonusCapacity = tag.getFloat("DiceGameMaidBonus");
    }
}
