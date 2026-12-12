package com.besson.dice_game.client.entity;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.entity.YouthMountEntity;

import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;

/**
 * 星光摩托的<b>铜引擎循环声</b>（2026-11-20）。
 *
 * <p>素材 {@code sounds/mount/copper_engine.ogg} 复制自 Automobility（飞车奇匠，MIT）。
 * 这是<b>循环</b>音，绑定到一只具体的 {@link YouthMountEntity}：有乘客就响、没乘客/实体消失就停，
 * pitch 随车速变调（低速沉、高速尖）。</p>
 *
 * <h2>★ 2026-11-20 二次修复「引擎声断断续续」</h2>
 * <p><b>断续的真因不是音频本身，而是「实例被反复销毁重建」</b>。原实现在 {@code tick()} 里
 * 只要 {@code getFirstPassenger() == null} 就立刻 {@code stop()}，而管理器的清理条件也把
 * {@code 无乘客} 当作立即移除依据。客户端乘客列表在同步边界上可能出现<b>极短暂的空帧</b>
 * （上下马同步、实体数据包与载具包到达顺序不同、tick 与网络线程交错），
 * 一旦出现 1 tick 的 null：</p>
 * <ol>
 *   <li>实例 {@code stop()} → 声音通道被关闭（听起来"断了"）；</li>
 *   <li>管理器发现实例已停 → 从表里移除；</li>
 *   <li>下一 tick 乘客恢复 → 管理器 <b>new 一个全新实例</b> 并 {@code play()}
 *       → 声音<b>从头开始</b>播（又要重新装载 buffer，还有一帧空隙）。</li>
 * </ol>
 * <p>循环音一旦被停掉就<b>无法原地恢复</b>，只能重建，所以每一次抖动都等于一次可听见的
 * "卡断 + 重来"。这就是断续的来源。</p>
 *
 * <p><b>修法</b>：引入<b>无乘客宽容期</b>（{@link #NO_PASSENGER_GRACE_TICKS} = 20 tick / 1 秒）。
 * 短暂的 null 不再触发停止，而是累加计数；只有<b>连续</b>超过宽容期才真正 stop。
 * 乘客恢复则计数清零，声音继续无缝播放。这样实例生命周期稳定，不会被抖动反复重建。</p>
 *
 * <p>停止的硬条件（立即停，不给宽容期）：实体被移除、或切了 level/维度 —— 这两种情况下
 * 继续放音一定是错的（幽灵音）。</p>
 *
 * <h2>变调公式</h2>
 * <pre>pitch = 0.7 + 0.9 * clamp(speed / MAX_SPEED, 0, 1)</pre>
 * <p>即：静止 0.70（低沉怠速）、巡航 1.0 左右、冲刺满速 1.60（尖锐高转）。
 * 上限 1.6 是刻意的——再高会明显失真刺耳。音量固定 0.8，避免高速时叠加变吵。</p>
 */
public class YouthMountEngineSound extends AbstractTickableSoundInstance {

    /** 最低音调（静止怠速）。 */
    private static final float PITCH_MIN = 0.7F;
    /** 音调随速度的增量（满速时 pitch = 0.7 + 0.9 = 1.6）。 */
    private static final float PITCH_RANGE = 0.9F;
    /** 循环音量（固定，避免高速时越来越吵）。 */
    private static final float VOLUME = 0.45F;

    /**
     * 无乘客宽容期（tick）：20 tick = 1 秒。
     *
     * <p>客户端乘客列表在同步边界上可能短暂为 null。只要空窗不超过这 1 秒，
     * 就<b>不停止</b>循环音，避免「停掉→重建→从头播」造成的断续。
     * 真正下马（持续无人骑）超过 1 秒后才停，听感上依然是「下马即停」。</p>
     */
    private static final int NO_PASSENGER_GRACE_TICKS = 20;

    /**
     * ★ 2026-11-21 引擎音 pitch 的低通系数（≈3 tick 跟到位）。
     *
     * <p><b>为什么加</b>：用户实测「速度到阈值后引擎声时不时中断」。根因是速度读数在
     * {@code DATA_SPEED} 上做过 0 ↔ 2v 的满幅跳变（位置包断档 / 原版 moved-wrongly 回旧位），
     * 而 {@code pitch = 0.7 + 0.9 × clamp(v / MAX_SPEED)} 的<b>饱和点恰好压在巡航值 1.2 上</b>，
     * 于是 norm 每 tick 在 0 ↔ 1 整幅跳 → pitch 0.70 ↔ 1.60 突变，循环声在每个抽头处波形跳变，
     * 听感就是「断断续续」。现在速度源改用 {@link YouthMountEntity#getDisplaySpeed()}
     * （驾驶者本地权威 deltaMovement，零网络噪声），再叠一层低通 + 死区，pitch 才真正连续。</p>
     */
    private static final float PITCH_LP_ALPHA = 0.35F;

    /**
     * ★ 2026-11-21 pitch 死区（格/tick）：与「上次真正采用的音调源速度」差小于此值就不改 pitch，
     * 杜绝巡航时在小数末位上来回触发重采样。
     */
    private static final float PITCH_DEADBAND = 0.05F;

    private final YouthMountEntity mount;

    /** 连续无乘客的 tick 计数（用于宽容期判定）。 */
    private int noPassengerTicks;

    /** ★ 2026-11-21 速度读数的一级低通状态（pitch 用）。 */
    private float speedSmoothed;

    /** ★ 2026-11-21 上次真正用于算 pitch 的速度（死区比较对象）。 */
    private float pitchSpeed;

    /**
     * 构造：<b>固定用铜引擎音</b>（{@link DiceGameMod#SND_MOUNT_ENGINE} → {@code copper_engine}）。
     *
     * <p><b>2026-11-21 用户定稿</b>：引擎音就用铜，不再提供 6 选 1 切换。
     * 原先「读 {@code MountEngineConfig} 决定材质 + 重载构造 + {@code material()} 字段」已全部删除，
     * 管理器也不再检测材质变化重建 —— 实例生命周期只由「有乘客 / 下马 / 移除 / 换 level」决定。</p>
     */
    public YouthMountEngineSound(YouthMountEntity mount) {
        super(DiceGameMod.SND_MOUNT_ENGINE.get(), SoundSource.NEUTRAL, RandomSource.create());
        this.mount = mount;
        this.looping = true;          // 循环播放
        this.volume = VOLUME;
        this.pitch = PITCH_MIN;
        this.relative = false;        // 世界坐标音（有距离衰减），不是贴耳音
        this.attenuation = net.minecraft.client.resources.sounds.SoundInstance.Attenuation.LINEAR;
        updatePosition();
        // ★ 2026-11-21：上车第一帧就取当前速度，避免开场从 0.70 扫频到 1.60（那一声「呜——」）。
        this.pitchSpeed = this.mount.getDisplaySpeed();
        this.speedSmoothed = this.pitchSpeed;
        this.pitch = PITCH_MIN + PITCH_RANGE * net.minecraft.util.Mth.clamp(
                (float) (this.pitchSpeed / Math.max(this.mount.getEffectiveMaxSpeed(), 1.0E-4D)), 0.0F, 1.0F);
    }

    /** 把音源位置同步到车体当前位置（循环音必须每 tick 跟车）。 */
    private void updatePosition() {
        this.x = this.mount.getX();
        this.y = this.mount.getY();
        this.z = this.mount.getZ();
    }

    @Override
    public void tick() {
        // ── 硬停止：实体没了 / 换 level（继续放一定是幽灵音，不给宽容期）──
        if (this.mount.isRemoved()) {
            this.stop();
            return;
        }
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.level == null || this.mount.level() != mc.level) {
            this.stop();
            return;
        }

        // ── 无乘客：宽容期。短暂 null 不打断，避免「停→重建→从头播」的断续 ──
        if (this.mount.getFirstPassenger() == null) {
            if (++this.noPassengerTicks > NO_PASSENGER_GRACE_TICKS) {
                this.stop();
                return;
            }
        } else {
            this.noPassengerTicks = 0;   // 乘客回来：计数清零，声音无缝继续
        }

        updatePosition();

        // ── 变调：速度越高音调越高 ──
        // ★ 2026-11-21：源改为「显示速度」（本地权威，零网络噪声）+ 一级低通 + 死区；
        //   归一化分母用【本车实际上限】而不是写死的 MAX_SPEED（lite/非青春少女上限是 1.0，
        //   旧代码让它们的音调永远到不了满值）。
        float target = this.mount.getDisplaySpeed();
        this.speedSmoothed += (target - this.speedSmoothed) * PITCH_LP_ALPHA;
        if (Math.abs(this.speedSmoothed - this.pitchSpeed) > PITCH_DEADBAND) {
            this.pitchSpeed = this.speedSmoothed;
        }
        float norm = (float) net.minecraft.util.Mth.clamp(
                (float) (this.pitchSpeed / Math.max(this.mount.getEffectiveMaxSpeed(), 1.0E-4D)), 0.0D, 1.0D);
        this.pitch = PITCH_MIN + PITCH_RANGE * norm;
        this.volume = VOLUME;
    }

    /** 给外部判断「这个实例是不是已经在放这只车的引擎声」。 */
    public YouthMountEntity mount() {
        return this.mount;
    }

    /**
     * 外部停止入口（管理器用）。
     *
     * <p>{@link AbstractTickableSoundInstance#stop()} 是 {@code protected}，
     * 管理器在别的类里调不到，所以这里开一个 {@code public} 的薄包装。</p>
     */
    public void stopInstance() {
        this.stop();
    }
}
