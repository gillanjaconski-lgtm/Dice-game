package com.besson.dice_game.entity;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.ArenaDamage;
import com.besson.dice_game.compat.touhoulittlemaid.TouhouLittleMaidCompat;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * role_17 青春少女的坐骑（{@code dice_game:youth_mount}，2026-11-18）。
 *
 * <h2>模型</h2>
 * <p>渲染引用<b>原版矿车</b>（{@code minecraft:minecart}）的模型 + 贴图（见
 * {@code client/entity/YouthMountRenderer}）。本类只负责服务端逻辑，客户端渲染是纯视觉层。</p>
 *
 * <h2>移动方式（★ 2026-11-18 改为「客户端权威」物理，参考 Automobility 1.21.1，自己重写）</h2>
 *
 * <p>Automobility（飞车奇匠，{@code automobility-0.5.0.h+1.21.1-neoforge}）是 <b>MIT</b> 许可，允许参考
 * 算法，但本项目<b>不复制任何代码 / 资源</b>。它在 1.21.1 的做法是「<b>驾驶者客户端跑物理</b>（零延迟手感），
 * 服务端接收位置并广播给其他玩家」。本类按 NeoForge 惯用方式复刻这套「客户端权威」模型——</p>
 *
 * <p><b>为什么从服务端权威改成客户端权威</b>：旧实现是「客户端只上报 WASD 输入，服务端跑物理，客户端跟随」，
 * 输入要绕一圈网络延迟才生效 → 手感差。改为客户端权威后，驾驶者本地即时响应，跟手。</p>
 *
 * <h3>★ 分支判据：{@link #isControlledByLocalInstance()}</h3>
 * <p>与原版 {@code Boat#tick} / {@code AbstractMinecart} 完全一致的口径（见
 * {@code Entity#isControlledByLocalInstance}：客户端上「我控制的载具」= 本地玩家；
 * 服务端上为 {@code isEffectiveAi()}，对玩家载具通常 false）：</p>
 * <ul>
 *   <li><b>本地驾驶者的客户端实例（true）</b> → 跑 {@link #physicsTickClient()}：读
 *       {@code Minecraft.player.input} 的 up/down/left/right → 加速 / 摩擦 / 重力 → {@code move(SELF)}。
 *       这就是「零延迟手感」的来源。</li>
 *   <li><b>服务端 / 其他客户端（false）</b> → 不跑物理，仅跟随同步（{@link #followTickNonAuthoritative()}）。
 *       服务端靠原版 {@code ServerboundMoveVehiclePacket}（{@code LocalPlayer.tick} 自动发射）接收
 *       驾驶者位置 → {@code ServerGamePacketListenerImpl#handleMoveVehicle} 校验后
 *       {@code entity.move(MoverType.PLAYER, delta)} + {@code absMoveTo}，并原版追踪广播给其他玩家。</li>
 * </ul>
 *
 * <h3>★ 为什么原版 {@code ServerboundMoveVehiclePacket} 能直接用（本类是裸 {@code Entity} 子类）</h3>
 * <p>该包由 {@code LocalPlayer.tick()} 在 {@code isPassenger} 分支里：
 * {@code if (entity != this && entity.isControlledByLocalInstance()) send(new ServerboundMoveVehiclePacket(entity));}
 * 自动发射；服务端 {@code handleMoveVehicle} 只要求 {@code getRootVehicle().getControllingPassenger() == player
 * && entity == lastVehicle}。本类已 override {@link #getControllingPassenger()} 返回 owner 骑手，
 * 判据天然满足——<b>与是否为 {@code AbstractMinecart}/{@code Boat} 子类无关</b>，裸 {@code Entity} 同样可复用。</p>
 *
 * <h3>物理细节（街机式简化载具手感，不复制 Automobility 代码）</h3>
 * <ol>
 *   <li><b>客户端读输入</b>：{@link net.minecraft.client.player.Input} 的 public 布尔 {@code up/down/left/right}
 *       → forward/strafe，折算成「朝 rider 的 yaw 方向的加速度」。前进键 = 朝视线开。</li>
 *   <li><b>速度上限</b>：水平速度夹在 {@link #MAX_SPEED}（格/tick）以内，防止无限加速。</li>
 *   <li><b>地面摩擦</b>：无输入时水平速度按 {@link #FRICTION} 衰减（约等于原版浮空摩擦）。</li>
 *   <li><b>重力</b>：非地面时 vz 按 {@link #GRAVITY} 下落；落地归零。</li>
 *   <li><b>位置推进</b>：{@code move(MoverType.SELF, deltaMovement)}，原版碰撞箱会挡墙、踩台阶。</li>
 * </ol>
 *
 * <h3>★ 碰撞伤害仍在服务端结算</h3>
 * <p>客户端跑物理后服务端不跑物理（deltaMovement 在服务端多为 0，不可靠）。服务端改用
 * <b>「本 tick 位置 − 上一 tick 位置」</b> 反推驾驶者本 tick 的实际水平位移作为速度口径
 * （{@link #serverMeasuredHSpeed}），再跑 {@link #applyCollisionDamage}。{@code ArenaDamage#apply}
 * 是服务端伤害唯一出口，被动「造成星斗伤害补方块值」照旧触发。</p>
 *
 * <h2>碰撞伤害（参考 MC 1.21.6+/26.2 长矛的 Charge attack：速度和伤害相关）</h2>
 * <p>文案「坐骑在碰到目标时会造成和速度相关的伤害」。实现：</p>
 * <ul>
 *   <li>每 tick 取本坐骑碰撞箱（{@link #getBoundingBox()}）与周围 {@link LivingEntity} 求交；</li>
 *   <li><b>伤害公式（两段式）</b>：非青春少女按速度线性递增（0.3 起、每 0.1 速 +1、满 1.0 达 7 封顶）；
 *       青春少女一段（v ≤ {@link #MAX_SPEED}）按攻击力向下取整（v ≥ 1.0 保底 10），二段（v &gt; {@link #MAX_SPEED}）
 *       按 {@code floor(max(atk, 10) × (1 + x/6 + x²/3))}（{@code x = v − 1.2}，服务端受 {@link #MAX_SERVER_DAMAGE_SPEED} 封顶）；
 *       <b>静止 / 极低速（dmg ≤ 0）不造成伤害</b>；</li>
 *   <li><b>碰撞冷却</b>：同一个目标在 {@link #HIT_COOLDOWN_TICKS}（0.5s=10tick）内只吃一次伤害，
 *       否则每 tick 都判定会秒杀（用户明确要求「不能每 tick 都扣血」）；</li>
 *   <li>伤害走 {@link ArenaDamage#apply}（星斗伤害的唯一出口），因此享受护盾 / 抗性等原版减伤，
 *       并且<b>触发 role_17 被动</b>（造成星斗伤害 → 补方块值）。</li>
 * </ul>
 *
 * <h2>生命周期</h2>
 * <p>{@link #MAX_LIFETIME} = 75s×20 = 1500 tick（lite 为 50s×20 = 1000 tick），到期 {@code dismiss()}。
 * 骑手死亡 / 保留期超时 / 决斗强制结束 → 一并 {@code dismiss()}。</p>
 */
public class YouthMountEntity extends LivingEntity {

    /** 生命上限：75s × 20 tick（★ 2026-11-23 用户要求：坐骑持续时间由 90s 改为 75s）。 */
    public static final int MAX_LIFETIME = 75 * 20;

    /** lite 坐骑（呼啸摩托）默认生命上限：50s × 20 tick。 */
    public static final int LITE_LIFETIME = 50 * 20;

    /** 转向平滑率：每 tick 向骑手朝向逼近的比例（0.25 ≈ 4 tick 跟到位）。 */
    public static final float STEER_SMOOTH = 0.25F;

    /** 水平速度上限（格/tick）。1.2 格/tick = 24 格/秒（86 km/h）。用户 2026-11-18 连续调参：0.5 → 0.8 → 1.2，加速度保持 0.08 不变。 */
    public static final double MAX_SPEED = 1.2D;

    /** 下车落点额外外推距离（格）：在侧向逃逸向量基础上再往外推，避免玩家落点贴车被撞。 */
    public static final double DISM_EXTRA = 0.8D;

    /**
     * ★ 2026-11-18 冲刺动量：每次冲刺在<b>当前水平速度</b>上叠加这么多（格/tick），
     * <b>不是</b>把速度设成某个绝对峰值。
     *
     * <p>用户 2026-11-18 反馈：「每次按冲刺动量越来越高，第一次 1、第二次 2……」——
     * 旧实现把速度直接设成随层数增长的峰值（{@code 3.6 + (层数-1)*0.5}），
     * 于是「跳变幅度」一次比一次大。现在改为固定增量：满速 1.2 时巡航中冲一下 → 2.7；
     * 再冲一下 → 3.9。连按会自然爬升，但每次增量恒为 1.5
     * （★ 2026-11-18 由 1.2 上调至 1.5，单次爆发更明显；增量恒定这一点不变）。</p>
     */
    public static final double DASH_IMPULSE = 1.5D;

    /**
     * ★ 冲刺叠加后的「速度天花板」回落速率：每 tick 把天花板从当前值
     * 乘该系数后逼近「当前方向的基础上限」（见 {@code integrateMotion} 的 groundCap）。
     *
     * <p>用户 2026-11-18 要求冲刺更值钱，从 0.85 提到 <b>0.92</b>，冲刺后速度回落更缓
     * （0.92 → 约 2~3 秒才泄回常规速度，冲刺维持更久，连续冲刺能真正叠上去）。</p>
     *
     * <p>为什么需要天花板：{@code integrateMotion} 平时把水平速度夹到上限，
     * 若不临时抬高上限，冲刺叠上去的动量下一 tick 就被夹没了。</p>
     */
    public static final double DASH_DECAY = 0.92D;

    /**
     * ★ 2026-11-18 冲刺抬天花板余量系数（A 方案）：冲刺时把 {@link #speedCeiling} 抬到
     * 「叠加后速度 × 该系数」，比只等于叠加后速度更高一点，让连续冲刺真正叠上去。
     * 1.05 = 多 5% 余量，兼顾「猛烈加速」手感与不失控。
     */
    public static final double DASH_CEILING_HEADROOM = 1.05D;

    /**
     * ★ 2026-11-18 冲刺附带的小幅向上动量（格/tick）。
     * 仅 +0.15 格/tick 的小幅抬头；不设上限，连续叠加冲刺时竖直分量会累加 ——
     * 按用户 2026-11-18 明确要求，不做封顶。
     */
    public static final double DASH_UP_MOMENTUM = 0.15D;

    /**
     * ★ 爬坡能力（格）：2026-11-18 由 1.05 上调至 <b>1.25</b>，修复「摩托在草径(dirt_path)与
     * 草方块(grass_block)之间 1/16 格高度差处卡住」。
     *
     * <h3>为什么 1.05 会卡（已核实 NeoForge 21.1.262 源码 {@code Entity#collide}）</h3>
     * <p>1.21.1 的台阶抬升是<b>「候选高度选择」</b>而不是旧版「只要差 ≤ maxUpStep 就跨」：
     * {@code collectCandidateStepUpHeights(aabb1, list1, maxUpStep(), ...)} 只收集
     * {@code 0 ≤ f ≤ maxUpStep} 的候选高度；随后对每个候选高度用 {@code collideWithShapes}
     * 做「抬到该高度后水平能否前进更多」的比较，只有当某候选让水平位移<b>严格大于</b>不抬升时
     * 才采用。草径比草方块低 1/16，从草径→草方块是「上抬 0.0625」，本应命中候选；但
     * <b>水平速度分量不足</b>（低速/刚落地那一 tick <b>竖直速度 vy&lt;0 被地面吃掉、水平位移近 0</b>）
     * 时，抬升候选算出来的水平位移 ≤ 原水平位移 → 不满足 {@code vec31.horizontalDistanceSqr() >
     * vec3.horizontalDistanceSqr()} → 放弃抬升，于是卡在接缝处。maxUpStep 略大一点能让候选高度
     * 更容易「盖过」0.0625 并留出余量，实测即消除卡顿。
     *
     * <p>取 <b>1.25</b>（明显大于 1 格但远小于 1.5 格）：既能跨 1 格标准台阶/草径接缝，
     * 又不会离谱地爬上 1.5 格以上的墙（2 格墙仍需 2.0，1.25 上不去）。对齐飞车奇匠
     * （Automobility）「把 maxUpStep 设大以增强爬坡」的思路（MIT，仅借鉴思路不复制代码）。
     *
     * <p><b>备选方案（未能编译期验证，TODO 待实机确认）</b>：若实机 1.25 仍偶发卡，可加「落地吸附」——
     * 在 {@link #physicsTickClient()} 的 {@code move()} 之后，若 {@code onGround()==false} 且正下方
     * 0.0~0.15 格内有可站立面，则把 {@code setPos(y = 面顶部)} 贴地，避免「半空悬浮 1/16 导致下一步
     * 台阶判定失败」。之所以暂不默认启用：物理在客户端权威跑，强制贴地可能与跳跃/上台阶瞬态冲突，
     * 需实机验证后再开。本轮按保守策略<b>只调 maxUpStep</b>。
     */
    public static final float MAX_UP_STEP = 1.25F;

    /** 高速分步 move 的单段最大位移（格）：≤此值逐段 move，让每段能正常踩台阶/碰撞检测，防高速卡台阶/隧道。 */
    public static final double SUBSTEP_MAX = 0.5D;

    /** 客户端单 tick 拆步硬上限：防止异常极大速度导致客户端主线程循环冻结。 */
    public static final int MAX_MOVE_SUBSTEPS = 16;

    /** 客户端冲刺叠加水平速度安全上限（格/tick）：覆盖生存满配 4 连冲（1.2 + 4×1.5 = 7.2）并防创造连冲失控。 */
    public static final double MAX_CLIENT_DASH_SPEED = 7.5D;

    /** 客户端冲刺竖直向上速度安全上限（格/tick）：生存连冲不会触达，仅防止创造无限连冲抛飞。 */
    public static final double MAX_CLIENT_DASH_UP_SPEED = 2.4D;

    /** 服务端单 tick 瞬移判定阈值（格/tick，3D 位移）：超过该值视为瞬移/异常包，跳过本 tick 碰撞并重置历史位置。 */
    public static final double TELEPORT_SPEED_THRESHOLD = 8.0D;

    /** 服务端伤害与速度上报合法硬封顶（格/tick）：覆盖青春少女满配 4 连冲极速（7.2），阻止异常暴伤与越界读数。 */
    public static final double MAX_SERVER_DAMAGE_SPEED = 7.2D;

    /** 碰撞冷却表定期清理间隔（tick，2s），防止长期续杯缓慢积累过期 UUID。 */
    private static final int HIT_COOLDOWN_CLEANUP_INTERVAL = 40;

    // ───────────────────────── 2026-11-22 台阶预抬升 ─────────────────────────
    /**
     * ★ 台阶「预抬升」上限（格）：水平被挡时，若脚上方 ≤ 此高度内存在可容纳的落点，
     * 就先把车抬起再走，从而跨过草径 / 草方块 / 半砖 / 楼梯等 <b>≤1 格</b>的高低差，不触发
     * {@code horizontalCollision}（也就不会被原版 {@code Entity.move} 清零速度）。
     *
     * <p>取 {@code 1.0}：1 格已覆盖全部常见小落差；<b>2 格及以上的墙找不到 ≤1 格的抬升高度</b>
     * （{@link #findStepLift} 用碰撞实测验证），自然退回原生 move 被挡住 —— <b>不会穿墙/爬墙</b>。</p>
     */
    public static final double MAX_STEP_LIFT = 1.0D;

    /**
     * ★ 2026-11-18 跳跃动量（格/tick）：空格按下瞬间（在地面）施加的向上初速。
     * 0.42 对应跳跃高度约 1.1~1.2 格（与 MC 玩家跳跃手感接近：v0≈0.42、g≈0.08 → h≈v0²/2g≈1.10 格，
     * 再加原版 move 的落地贴齐约 1.2 格）。用户第 1 条要求「按空格触发一个小的向上的动量（跳跃）」。
     */
    public static final double JUMP_MOMENTUM = 0.42D;

    /** 跳跃落地宽限（tick）：onGround 一次后，在这么多 tick 内都算「可跳」。5 tick = 0.25s，防高速/掉头漏判，又不至于二段跳。 */
    public static final int JUMP_GROUND_GRACE_TICKS = 5;

    // ───────────────────────── 排气管火焰（客户端，2026-11-20） ─────────────────────────
    /** 排气管火焰触发速度门槛（客户端 DATA_SPEED）：≥ 此值才喷火（巡航即可见）。 */
    public static final double EXHAUST_MIN_SPEED = 1.0D;
    /** 蓝色火焰门槛：速度严格大于此值时改用原版蓝火 {@code ParticleTypes.SOUL_FIRE_FLAME}（>1.2 冲刺才变蓝）。 */
    public static final double EXHAUST_BLUE_SPEED = 1.2D;
    /** 排气管火焰「脉冲」窗口（tick）：每 {@code EXHAUST_PULSE_TICKS} tick 喷一波。★ 2026-11-20 改 2→1，每 tick 都喷更密集。 */
    public static final int EXHAUST_PULSE_TICKS = 1;
    /** 每波排气管火焰粒子数。★ 2026-11-20 改 5→9；★ 再改 9→7（配合更大初速，避免糊成一团）。 */
    public static final int EXHAUST_PARTICLES_PER_PULSE = 7;
    /**
     * 排气管火焰的「向后」初速（格/tick）。
     * ★ 2026-11-20 改 0.25→0.55：当时喷的还是原版 FLAME/SOUL_FIRE_FLAME，寿命由 {@code RisingParticle}
     * 固定（{@code (int)(8/(rand*0.8+0.2))+4} ≈ 5~44 tick，且 {@code friction=0.96} 很快刹住），
     * 无法从外部改寿命，只能靠高初速让粒子在 ~0.2s 内飞出视野 / 散开。
     * ★ 2026-11-20 后续：排气管一度换成自定义贴图粒子，现已回退为原版
     * {@code ParticleTypes.FLAME} / {@code SOUL_FIRE_FLAME}（用户口径「粒子用原版粒子」），
     * 这个初速用于让原版粒子在 ~0.2s 内飞出去，形成短促一股尾焰；数值保持不变以维持原有手感。
     */
    public static final double EXHAUST_SPEED_BACK = 0.55D;
    /** 排气管火焰的横向随机扩散（格/tick）：0.16→0.30，让火焰瞬间炸开而不是一条直线。 */
    public static final double EXHAUST_SPEED_LATERAL = 0.30D;
    /** 排气管火焰的竖直初速（格/tick）：0.04→0.06，略微上飘，避免贴地。 */
    public static final double EXHAUST_SPEED_UP = 0.06D;
    /** 排气管相对车身中心的「后向」距离（格）：后轮 −0.9375 再往后到管口。 */
    public static final double EXHAUST_BACK_OFFSET = 0.95D;
    /**
     * 粒子喷口在 {@link #EXHAUST_BACK_OFFSET} 之外<b>再往后</b>的额外距离（格）。
     *
     * <p><b>2026-11-20 二次修复「粒子还是靠前」</b>：上一版把粒子对齐到尾焰<b>根部</b>
     * （0.95+0.24=1.19），但尾焰是个向后伸 0.375 格的<b>长条</b>，粒子贴在长条<b>前端</b>，
     * 视觉上自然显得比火苗体靠前。这一版改成让粒子落在<b>尾焰体部中点</b>：</p>
     * <pre>
     * 尾焰根部 = 0.95 + FLAME_BACK_EXTRA(0.2375) = 1.1875 格  （= 模型出气口外面 -19px）
     * 尾焰中点 = 1.1875 + FLAME_LENGTH(0.375)/2 = 1.375 格
     * 故 EXTRA_PARTICLE = 1.375 - 0.95 = 0.425
     * </pre>
     * <p>粒子从火苗中段冒出、再向后飞散，与火苗体视觉重合。
     * <b>改 {@code FLAME_LENGTH} 或 {@code FLAME_BACK_EXTRA} 时必须同步改本值</b>
     * （公式：{@code 0.2375 + FLAME_LENGTH/2}）。</p>
     */
    public static final double EXHAUST_BACK_EXTRA_PARTICLE = 0.425D;
    /**
     * 排气管相对车体中轴线的「右向」偏移（格）。
     *
     * <p><b>2026-11-20 二次校正</b>：按模型实测改为 <b>出气口中心</b>。
     * 出气口是 {@code addBox(3,-12,-19, 2,2,1)}（body 骨骼 {@code offset(-0.5,0,0)}），
     * 换算 x∈[2.5,4.5]px → 中心 <b>3.5px = 0.21875 格</b>。
     * 原值 0.35 是早期凭「粒子喷口」估的，比管口实际位置偏外 0.13 格。</p>
     */
    public static final double EXHAUST_RIGHT_OFFSET = 0.21875D;
    /**
     * 排气管口相对脚底的抬升高度（格）。
     *
     * <p><b>2026-11-20 二次校正：0.50 → 0.6875</b>。用户实测反馈「尾焰整个掉到排气管口下方」——
     * 根因就是本值偏低。按模型实测，出气口 {@code addBox(3,-12,-19, 2,2,1)} 的局部
     * y∈[-12,-10]px，中心 <b>-11px = -0.6875 格</b>；渲染时 pose 已 {@code scale(-1,-1,1)}
     * 把局部 -Y 翻成世界向上，故管口世界高度 = <b>+0.6875 格</b>。
     * 原值 0.50 比管口低 0.1875 格，所以尾焰/粒子都吊在管口下方。</p>
     *
     * <p>现在尾焰（{@code FLAME_Y = -本值}，{@code FLAME_DY = 0}）与粒子
     * （{@code py = getY() + 本值}）都严格等于 <b>entity.getY() + 0.6875</b>，
     * 即排气管口中心高度，两者同高且都在管口上。</p>
     */
    public static final double EXHAUST_Y_OFFSET = 0.6875D;

    /** 无输入时的水平摩擦系数（每 tick 速度乘以它）。0.91 ≈ 原版浮空摩擦。 */
    public static final double FRICTION = 0.91D;

    /** 有输入时的加速度（格/tick²）。 */
    public static final double ACCEL = 0.08D;

    /**
     * ★ 2026-11-18 左右平移（A/D）的移动能力缩放：速度与加速度都按 30% 计。
     * 用户要求「模拟摩托车只能直走」——侧向几乎挪不动，只能微调站位。
     */
    public static final double STRAFE_SPEED_SCALE = 0.30D;

    /**
     * ★ 2026-11-18 后退（S）的移动能力缩放：速度与加速度按 50% 计。
     * 用户要求「模拟倒车减速」。
     */
    public static final double BACKWARD_SPEED_SCALE = 0.50D;

    /** 重力（格/tick²，原版约 0.08）。 */
    public static final double GRAVITY = 0.08D;


    // ------------------------------------------------------------------
    // ★ 2026-11-18 转向倾斜（banking / lean）——自研通用做法，不抄 YSM
    // ------------------------------------------------------------------
    //
    // 通用游戏技术（载具/角色转向时沿行进轴 roll 模型，模仿人转弯时向内倾斜以平衡）：
    //   1) 每 tick 用「速度航向角的变化量 Δyaw」度量本 tick 转向幅度；
    //   2) targetLean = clamp(Δyaw × STEER_COEF × 速度系数, ±MAX_LEAN)；
    //   3) currentLean = lerp(currentLean, targetLean, LEAN_SMOOTH)（平滑防抖）；
    //   4) 渲染时绕载具本地行进轴 roll。静止/直行 → Δyaw≈0 → lean 回 0。
    //
    // ⚠️ 不参考 Yes Steve Model（YSM-2.6.5 为 All rights reserved + 混淆 + 素材 CC BY-NC-SA 4.0），
    //    此处仅为「转向倾斜」这一通用效果的独立实现。

    /** 最大倾斜角（度）。手感初值 20°：约等于人快速转弯时躯干的侧倾幅度。 */
    public static final float MAX_LEAN = 20.0F;

    /**
     * 转向幅度 → lean 的换算系数（度 / 每度 Δyaw）。
     * Δyaw 是本 tick 速度航向变化（度）；系数 1.2 表示「航向每急转 1° → 目标 lean 1.2°」，
     * 便于把常见小转角放大到可感知的视觉量，再经 {@link #MAX_LEAN} 夹顶。
     */
    public static final float STEER_COEF = 1.2F;

    /**
     * 速度系数：满速时才允许达到最大 tilt，低速转向几乎不倾。
     * speedFactor = clamp(水平速度 / MAX_SPEED, 0, 1)；target ⊆ Δyaw×系数×speedFactor。
     */
    public static final float LEAN_SPEED_FACTOR = 1.0F;

    /** 平滑率（每 tick 向 target 逼近的比例，0~1）。0.25 → 约 4 tick 到位，起步/回正都不抖。 */
    public static final float LEAN_SMOOTH = 0.25F;

    /** 低于此水平速度视为「没在走」，直接把 lean 往 0 收敛（避免原地转视角抖出倾斜）。 */
    public static final double LEAN_MIN_SPEED = 0.02D;

    /**
     * ★ 速度天花板（格/tick）：平时等于「方向基础上限」（前进 {@link #MAX_SPEED}、后退 50%、纯左右 30%）；
     * 冲刺叠加动量时被抬到「叠加后的实际速度」，之后每 tick 按 {@link #DASH_DECAY} 指数回落。
     * 仅客户端读写（客户端权威物理）。
     */
    private double speedCeiling = MAX_SPEED;

    /**
     * ★ 本次坐骑生效的速度上限（格/tick）：full = {@link #MAX_SPEED}（1.2），lite = 1.0。
     * lite 模式给效果牌「呼啸摩托」用（速度上限 1.0，无冲刺）。
     */
    private double effectiveMaxSpeed() {
        // ★ 2026-11-18：强弱看骑手是不是青春少女，不看 isLite。青春少女骑（full 或 lite）→ 1.2；否则 1.0。
        return this.isYouthRider() ? MAX_SPEED : 1.0D;
    }

    /**
     * ★ 同步字段：转向倾斜角（度）。两端都需要：
     * <ul>
     *   <li>驾驶者客户端：本地 tick 算出并写入，自己看到的即时倾斜；</li>
     *   <li>服务端 / 其他玩家客户端：靠 {@code SynchedEntityData} 同步过去，让<b>别人看到的坐骑也倾斜</b>。</li>
     * </ul>
     * 物理在驾驶者客户端跑，算完 set 到该字段 → 原版同步链广播 → 其他端渲染读取。
     */
    private static final EntityDataAccessor<Float> DATA_LEAN =
            SynchedEntityData.defineId(YouthMountEntity.class, EntityDataSerializers.FLOAT);

    /** 车轮角度（度）同步字段：按速度累加，所有客户端渲染用。 */
    private static final EntityDataAccessor<Float> DATA_WHEEL_ANGLE =
            SynchedEntityData.defineId(YouthMountEntity.class, EntityDataSerializers.FLOAT);

    /**
     * ★ 2026-11-18 速度感广角（用户需求）：服务端每 tick 写入实测水平速度（格/tick），
     * 客户端 {@link com.besson.dice_game.client.entity.MountFovHandler} 读取后换算成 FOV 倍率。
     *
     * <p>为什么走同步字段而不是客户端自己算 deltaMovement：服务端权威下
     * {@code getDeltaMovement()} 在非驾驶者端多为 0，只有同步字段才能让「所有客户端」读到一致速度。
     * 与 {@link #DATA_LEAN} / {@link #DATA_WHEEL_ANGLE} 同一套模式。</p>
     */
    private static final EntityDataAccessor<Float> DATA_SPEED =
            SynchedEntityData.defineId(YouthMountEntity.class, EntityDataSerializers.FLOAT);

    /** lite 模式（效果牌「呼啸摩托」召唤的受限坐骑）：速度1.0、无冲刺/跳跃/减伤、可进决斗、碰撞伤固定3（骑乘任何摩托 +6 方块值上限属于青春少女被动，非青春少女无此加成）。 */
    private static final EntityDataAccessor<Boolean> DATA_LITE =
            SynchedEntityData.defineId(YouthMountEntity.class, EntityDataSerializers.BOOLEAN);

    /** ★ 2026-11-18：骑手是否青春少女（装 role_17 卡）。服务端每 tick 写，客户端读。
     *  为何要同步字段：ROLE_CARD 是不同步的 NeoForge 附件，客户端 getData 恒空 → 客户端 isYouthRider 恒 false
     *  → 速度/跳跃/冲刺全失效。改由服务端判定写同步字段，客户端读它。 */
    private static final EntityDataAccessor<Boolean> DATA_YOUTH_RIDER =
            SynchedEntityData.defineId(YouthMountEntity.class, EntityDataSerializers.BOOLEAN);

    /** ★ 2026-11-18：骑手是否已突破潜能。服务端每 tick 写，客户端读（跳跃判定用）。
     *  同 DATA_YOUTH_RIDER 的原因：hasPotentialClient 原先读不同步的 ROLE_CARD 附件 → 客户端恒 false → 潜能跳失效。 */
    private static final EntityDataAccessor<Boolean> DATA_YOUTH_POTENTIAL =
            SynchedEntityData.defineId(YouthMountEntity.class, EntityDataSerializers.BOOLEAN);

    // ------------------------------------------------------------------
    // ★ 2026-11-19 座位参数改为实体同步数据（SynchedEntityData）
    // ------------------------------------------------------------------
    //
    // 根因：getPassengerAttachmentPoint 在【客户端】也会执行（Entity#positionRider 客户端跑，用来摆骑手
    // 渲染位置）。而 /dice_game_seat 是【服务端命令】，原先只改服务端进程的 static 字段 → 客户端静态
    // 字段没变 → 客户端仍按旧值摆位置 → 看起来"没变化"。重启后又回默认值（未持久化）。
    //
    // 修复：座位偏移改为实体同步字段（define 时以原 static 默认值 0.3 / -0.75 / 1.05 作初值）。
    // getPassengerAttachmentPoint 读【实体同步字段】→ 服务端改 → 原版同步链自动广播到客户端 → 立即生效。
    // static 字段仅保留作为"待 spawn 实体默认值模板"（改默认值供下一次 spawn 用）。

    /** 主驾座位本地 Z 偏移（同步）。默认 0.0 = {@link #SEAT_FRONT_Z}。 */
    private static final EntityDataAccessor<Float> DATA_SEAT_FRONT_Z =
            SynchedEntityData.defineId(YouthMountEntity.class, EntityDataSerializers.FLOAT);

    /** 后座座位本地 Z 偏移（同步）。默认 -0.75 = {@link #SEAT_REAR_Z}。 */
    private static final EntityDataAccessor<Float> DATA_SEAT_REAR_Z =
            SynchedEntityData.defineId(YouthMountEntity.class, EntityDataSerializers.FLOAT);

    /** 座位本地 Y（脚底相对高度，同步）。默认 1.15 = {@link #SEAT_Y}。 */
    private static final EntityDataAccessor<Float> DATA_SEAT_Y =
            SynchedEntityData.defineId(YouthMountEntity.class, EntityDataSerializers.FLOAT);

    /** 主驾座位 Z（同步字段读取）。 */
    public float getSeatFrontZ() {
        return this.entityData.get(DATA_SEAT_FRONT_Z);
    }

    /** 后座座位 Z（同步字段读取）。 */
    public float getSeatRearZ() {
        return this.entityData.get(DATA_SEAT_REAR_Z);
    }

    /** 座位 Y（同步字段读取）。 */
    public float getSeatY() {
        return this.entityData.get(DATA_SEAT_Y);
    }

    /** 设置主驾座位 Z（写同步字段，两端立即生效）。 */
    public void setSeatFrontZ(float z) {
        this.entityData.set(DATA_SEAT_FRONT_Z, z);
    }

    /** 设置后座座位 Z（写同步字段）。 */
    public void setSeatRearZ(float z) {
        this.entityData.set(DATA_SEAT_REAR_Z, z);
    }

    /** 设置座位 Y（写同步字段）。 */
    public void setSeatY(float y) {
        this.entityData.set(DATA_SEAT_Y, y);
    }

    /**
     * ★ 2026-11-18 车轮转速系数：每 1 格/tick 水平速度、每 tick 转多少度。
     * 取 135 使「满速 {@link #MAX_SPEED}=1.2 时正好 9 圈/秒」：1.2 × 135 = 162 度/tick
     * = 3240 度/秒 = 9 圈/秒。静止（速度 0）时为 0 圈/秒。
     */
    public static final float WHEEL_DEG_PER_SPEED = 135.0F;

    /**
     * 车轮转速硬上限（度/tick）= 9 圈/秒。只看速度线性增长，但冲刺叠加后速度会超过 MAX_SPEED，
     * 必须夹住，否则车轮会转成频闪/倒转。9 圈/秒 = 9 × 360 / 20 = 162 度/tick。
     */
    public static final float WHEEL_MAX_DEG_PER_TICK = 162.0F;

    /** 上一 tick 的水平速度航向角（弧度），用于算 Δyaw。双端各自维护（NaN 表示尚未初始化）。★ 包级可见：{@link YouthMountFx} 读写。 */
    double prevVelocityYaw = Double.NaN;

    /** 当前平滑后的倾斜角（度），客户端每 tick 更新并写入 {@link #DATA_LEAN}。★ 包级可见：{@link YouthMountFx} 读写。 */
    float currentLean = 0.0F;

    /** 同一目标两次受击之间的冷却 tick（0.5s=10tick，防止每 tick 扣血秒杀）。 */
    public static final int HIT_COOLDOWN_TICKS = 10;

    /** 同步字段：骑手（owner）的 UUID（客户端渲染 + 服务端校验归属）。 */
    private static final EntityDataAccessor<Optional<UUID>> DATA_OWNER =
            SynchedEntityData.defineId(YouthMountEntity.class, EntityDataSerializers.OPTIONAL_UUID);

    /**
     * ★ 同步字段：潜能冲刺请求序号（int，只增）。客户端权威后冲量必须在客户端施加，
     * 因此服务端 {@link #dash} 只是把这个序号 +1 同步给客户端，客户端 {@link #physicsTickClient}
     * 检测到序号变化就本地施加冲量（用本地实时 deltaMovement，手感零延迟）。
     */
    private static final EntityDataAccessor<Integer> DATA_DASH_SEQ =
            SynchedEntityData.defineId(YouthMountEntity.class, EntityDataSerializers.INT);

    /** 客户端记录「已处理到哪个 dash 序号」，用于检测新冲量请求。仅客户端 tick 读写。 */
    private int clientLastDashSeq = 0;

    /**
     * ★ 2026-11-18 曝光冲刺序号给客户端 FOV 处理器（{@code MountFovHandler}）：
     * 每次冲刺该序号 +1，客户端比对前后值即可检测「刚冲刺」以触发广角脉冲。
     * 读同步字段 {@code DATA_DASH_SEQ}，客户端可安全调用。
     */
    public int getDashSeq() {
        return this.entityData.get(DATA_DASH_SEQ);
    }

    /** lite 模式（效果牌「呼啸摩托」）：受限坐骑，速度 1.0、无冲刺/跳跃/减伤、可进决斗、碰撞伤固定 3（骑乘任何摩托 +6 方块值上限属于青春少女被动，非青春少女无此加成）。 */
    public boolean isLite() {
        return this.entityData.get(DATA_LITE);
    }

    public void setLite(boolean lite) {
        this.entityData.set(DATA_LITE, lite);
    }

    /**
     * ★ 2026-11-18 设置本次坐骑寿命（tick）。lite 摩托 50s = 1000tick（见 {@code spawnFor(rider, true)}）。
     */
    public void setLiteLifetime(int ticks) {
        this.lifetimeTicks = ticks;
    }

    /**
     * ★ 2026-11-18 延长坐骑剩余寿命（tick）。口径是 {@code age > lifetimeTicks} 到期，
     * 因此直接加 {@code lifetimeTicks} 即等价于「剩余时长 +addTicks」——即便坐骑已接近
     * {@code lifetimeTicks}，加完也能续上。呼啸摩托对已骑乘的坐骑用它实现「剩余 +50s」。
     */
    public void extendLifetime(int addTicks) {
        if (addTicks > 0) {
            this.lifetimeTicks += addTicks;
        }
    }

    /** 返回坐骑当前剩余寿命（tick），供 {@code RoleSkills#durFromMount} 等逻辑准确计算黄圆进度。 */
    public int getRemainingLifetimeTicks() {
        return Math.max(0, this.lifetimeTicks - this.age);
    }

    /** 返回坐骑总寿命上限（tick，至少为 1），含呼啸摩托续杯延长后的实际总时长。 */
    public int getTotalLifetimeTicks() {
        return Math.max(1, this.lifetimeTicks);
    }

    // ------------------------------------------------------------------
    // ★ 2026-11-18 空格跳跃（空格按下瞬间在地面 → 施加向上动量）
    // ------------------------------------------------------------------

    /**
     * ★ 2026-11-18 跳跃漏判修复：最近一次 onGround 的宽限计数（仅客户端）。
     *
     * <p>onGround() 是原版按「上一 tick 碰撞结果」算的布尔；高速位移（单 tick 跨越大距离）
     * 或大幅掉头（水平碰撞重算）时，move() 后 onGround() 会短暂变 false。此时恰好按空格
     * 会漏跳。这里记住「最近一次落地」并给一个短宽限窗口（{@link #JUMP_GROUND_GRACE_TICKS}
     * tick），窗口内仍视为可跳。真正离地（跳起后）onGround 会持续 false，宽限自然耗尽 →
     * 不会二段跳。</p>
     */
    private int groundGraceTicks = 0;

    /** 每个目标上次被撞的 gameTime（碰撞冷却）。key = 目标 UUID。仅服务端使用。 */
    private final Map<UUID, Long> hitCooldown = new HashMap<>();

    /** 上一 tick 的位置（服务端碰撞用）：用于高速扫掠 AABB，避免隧道效应漏判。NaN=未初始化。 */
    private double lastCollisionX = Double.NaN;
    private double lastCollisionY = Double.NaN;
    private double lastCollisionZ = Double.NaN;

    /**
     * 骑手上一 tick 上报的 forward（兼容 {@code MountInputPayload}；客户端权威后物理不再读它，
     * 仅保留给服务端可选读取「意图」，不参与位置推进）。默认 0。
     */
    private float mountForward = 0.0F;

    /**
     * 骑手上一 tick 上报的 strafe（同上，仅保留兼容，不驱动物理）。默认 0。
     */
    private float mountStrafe = 0.0F;

    /** 已存活 tick 数。 */
    private int age;

    /**
     * ★ 2026-11-18 本次坐骑寿命（tick）：默认 {@link #MAX_LIFETIME}（full = 75s = 1500tick）。
     * lite 模式（效果牌「呼啸摩托」）由 {@link #setLiteLifetime(int)} 设为 50s = 1000tick，
     * 也可由 {@link #extendLifetime(int)} 延长（呼啸摩托对已骑乘的坐骑「剩余时长 +50s」）。
     *
     * <p>判定口径：{@code age > lifetimeTicks} 到期。因此「增加 lifetimeTicks」= 「延长剩余寿命」。</p>
     */
    private int lifetimeTicks = MAX_LIFETIME;

    /**
     * ★ 2026-11-19 下马保留期（tick）：玩家在摩托持续时间内主动下马后，坐骑不立刻消失，
     * 而是保留 {@link #DROP_GRACE_TICKS}（5s），保留期内可再次骑上（骑上即取消保留）。
     *
     * <p>{@code >0} = 处于保留倒计时中（当前主驾不在车上）；每 tick 递减，到 0 就 dismiss。
     * 若保留期内坐骑【自身寿命】先到（{@code age > lifetimeTicks}，如技能 75s 到点）→ 仍直接消失，
     * 保留期不能延长真实寿命。</p>
     */
    private int dropGraceTicks = 0;

    /** 下马保留时长：5s = 100 tick。 */
    public static final int DROP_GRACE_TICKS = 5 * 20;

    /**
     * ★ 客户端权威的关键：服务端用来反推「驾驶者本 tick 实际速度」的上一 tick 位置。
     * 服务端不跑物理（deltaMovement 多为 0），因此用「本 tick 位置 − 上一 tick 位置」得到真实位移。
     * 仅服务端 tick 维护。
     */
    private Vec3 prevServerPos = null;

    /** 上一次服务端测速所在维度：维度变化时重置位移历史，防跨维瞬移误算速度与巨型扫掠箱。 */
    private Level lastMeasuredLevel = null;

    /** 本 tick 是否检测到瞬移/跨维/异常位移：为 true 时跳过本 tick 碰撞伤害结算。 */
    private boolean skipCollisionThisTick = false;

    /**
     * ★ 服务端本 tick 实测的水平速度（格/tick）。由 {@link #updateServerMeasuredSpeed()} 每 tick 重算，
     * 供碰撞伤害 {@link #applyCollisionDamage} 使用。
     */
    private double serverMeasuredHSpeed = 0.0D;

    /**
     * ★ 2026-11-21 上报用速度：对 {@link #serverMeasuredHSpeed} 做「丢包保持 + 尖峰限幅 + slew 限速」后写
     * 入 {@link #DATA_SPEED}（见 {@link #updateServerMeasuredSpeed()}）。
     *
     * <p><b>为什么不能用原始位置差</b>：{@code serverMeasuredHSpeed} 是「本 tick 位置 − 上 tick 位置」，
     * 而服务端位置只在收到位置包时前进，原版 {@code handleMoveVehicle} 还有 moved-wrongly 回旧位分支，
     * 单 tick 位移会被测成 0 或 2~3 倍。巡航到上限后速度是常数，这点噪声变成满幅方波。</p>
     *
     * <p><b>只作为上报口径</b>：碰撞伤害 {@link #applyCollisionDamage} 仍用<b>原始</b>
     * {@code serverMeasuredHSpeed}（伤害不该被平滑低估）。</p>
     */
    private double serverSpeedSmoothed = 0.0D;

    /**
     * ★ 2026-11-21 上报口径：单 tick 位移的「尖峰限幅倍数」。
     *
     * <p><b>为什么需要</b>：{@code serverMeasuredHSpeed} 是「本 tick 位置 − 上 tick 位置」，而服务端位置
     * <b>只在收到客户端 {@code ServerboundMoveVehiclePacket} 时才前进</b>。原版
     * {@code ServerGamePacketListenerImpl#handleMoveVehicle} 有两条「冻结/回旧位」分支
     * （moved too quickly → 直接 return 不更新位置；moved wrongly → {@code absMoveTo} 回旧位），
     * 加上位置包在某 tick 可能积压 0 个或 2 个，于是「本 tick 位移」会被测成 <b>0 或 2~3 倍</b>。
     *
     * <p>cap 以下速度是斜坡，这点噪声被趋势掩盖；一旦被 {@link #speedCeiling} 夹成常数，
     * 噪声就变成 0 ↔ 2v 的满幅方波 —— 而 {@link #DATA_SPEED} 的消费方（引擎音 pitch、广角、
     * 尾焰配色）阈值恰好压在巡航值上，于是同时抽搐/断续。故上报值必须限幅。</p>
     */
    public static final double SPEED_REPORT_SPIKE_CAP = 1.45D;

    /**
     * ★ 2026-11-21 上报口径：每 tick 允许的最大变化量（slew rate，格/tick）。
     *
     * <p>把 0↔2v 的方波化成斜坡：真实起步/停车的加减速量级约 0.08~0.1 格/tick，
     * 取 0.10 既跟得上真实变化，又不会让单 tick 尖峰直接打到消费方。</p>
     */
    public static final double SPEED_REPORT_MAX_STEP = 0.10D;

    /** ★ 2026-11-21 上报口径：「本 tick 位置没动」的判定阈值（格/tick）。 */
    public static final double SPEED_REPORT_ZERO_EPS = 1.0E-3D;

    /**
     * ★ 2026-11-21 上报口径：位置包断档时保持读数的最大 tick 数（≈0.1s）。
     *
     * <p>有一 tick 没收到位置包不等于「车停了」，短暂保持可避免读数掉 0；
     * 但必须设上限，否则真·停车时读数会卡住不降。</p>
     */
    public static final int SPEED_REPORT_MAX_HOLD_TICKS = 2;

    /** ★ 2026-11-21 上报口径：位置包断档保持的连续计数（见 {@link #SPEED_REPORT_MAX_HOLD_TICKS}）。 */
    private int speedHoldTicks = 0;

    /** 排气管火焰脉冲计时（仅客户端）：每 {@link #EXHAUST_PULSE_TICKS} tick 喷一波。★ 包级可见：由同包 {@link YouthMountParticles} 读写。 */
    int exhaustPulseTimer = 0;

    /** 服务端实测的水平位移分量（供下马滑行初速使用，见 updateServerMeasuredSpeed / coastTickServer）。 */
    private double serverMeasuredDX = 0.0D;
    private double serverMeasuredDZ = 0.0D;

    public YouthMountEntity(EntityType<? extends YouthMountEntity> type, Level level) {
        super(type, level);
        // 载具不应被流体推动 / 不应受普通实体重力以外的物理（我们手动控制）
        this.setNoGravity(true);
    }

    /**
     * ★ 2026-11-20 转 {@code LivingEntity}：属性表（在 {@code EntityAttributeCreationEvent} 注册）。
     *
     * <ul>
     *   <li>{@code MAX_HEALTH = 20}：名义血量 20，但本车全免伤（{@link #hurt} 恒 false），实际打不死；</li>
     *   <li>{@code MOVEMENT_SPEED = 0}：速度完全走本车自写物理 {@code setDeltaMovement}，不靠属性移速；</li>
     *   <li>{@code ATTACK_DAMAGE / ARMOR / FOLLOW_RANGE = 0}：载具不攻击、不穿甲、不追人；</li>
     *   <li>{@code KNOCKBACK_RESISTANCE = 1.0}：不被击退（同原版铁傀儡/监守者口径）。</li>
     * </ul>
     * <p>基类用 {@link LivingEntity#createLivingAttributes()}（而非 {@code Mob.createMobAttributes()}），
     * 因为本类直接继承 {@code LivingEntity}，没有 Mob 的寻路/跟随属性默认值。</p>
     */
    public static net.minecraft.world.entity.ai.attributes.AttributeSupplier.Builder createAttributes() {
        return LivingEntity.createLivingAttributes()
                .add(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH, 20.0D)
                .add(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED, 0.0D)
                .add(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE, 0.0D)
                .add(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR, 0.0D)
                .add(net.minecraft.world.entity.ai.attributes.Attributes.FOLLOW_RANGE, 0.0D)
                .add(net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE, 1.0D);
    }

    /**
     * ★ 爬坡：override 到 {@link #MAX_UP_STEP}（2026-11-18 由 1.05 → 1.25），
     * 让 {@code move(MoverType.SELF)} 自动跨上 1 格台阶/草径接缝。
     *
     * <p>反编译 {@code neoforge-21.1.262-sources.jar} 的 {@code net.minecraft.world.entity.Entity} 确认：
     * {@code Entity.move} 对所有 MoverType（含 {@code SELF}）都调用 {@code collide()}，而 {@code collide()}
     * 第 894 行 {@code if (this.maxUpStep() > 0.0F && (flag3 || this.onGround()) && (flag || flag2))}
     * 就是自动台阶抬升入口（{@code flag3} = 竖直向下被挡，{@code flag/flag2} = 水平被挡）。其内部
     * 用 {@code collectCandidateStepUpHeights(..., this.maxUpStep(), ...)} 收集 ≤ maxUpStep 的候选高度。
     * 原版 {@code Entity.maxUpStep()} 默认返回 0（见 Entity.java:3456），故裸 Entity 载具默认爬不了；
     * 这里补齐即可，<b>SELF 下确实生效</b>，无需自写爬坡。</p>
     */
    @Override
    public float maxUpStep() {
        return MAX_UP_STEP;
    }


    /** 服务端工厂：由施法者创建一个坐骑并投放到世界，骑手立即骑上去。 */
    public static YouthMountEntity spawnFor(ServerPlayer rider) {
        return spawnFor(rider, false);
    }

    /**
     * 服务端工厂（带 lite 标志）：{@code lite=true} 召唤效果牌「呼啸摩托」的受限坐骑
     * （速度 1.0、无冲刺/跳跃/减伤、可进决斗、碰撞伤固定 3；骑乘任何摩托 +6 方块值上限属于青春少女被动，非青春少女无此加成）。
     */
    public static YouthMountEntity spawnFor(ServerPlayer rider, boolean lite) {
        YouthMountEntity mount = new YouthMountEntity(DiceGameMod.YOUTH_MOUNT.get(), rider.level());
        mount.setLite(lite);
        if (lite) {
            // lite 摩托 50s = 1000tick（呼啸摩托）。full 保持 MAX_LIFETIME 默认 75s。
            mount.setLiteLifetime(LITE_LIFETIME);
        }
        mount.setOwnerUuid(rider.getUUID());
        // 出现在骑手脚下略前方一点；若前探位置发生方块碰撞（如面向墙壁召唤），回退到骑手当前坐标防卡墙。
        Vec3 look = rider.getLookAngle();
        double hx = look.x;
        double hz = look.z;
        double hLen = Math.sqrt(hx * hx + hz * hz);
        double x = rider.getX();
        double z = rider.getZ();
        if (hLen > 1.0E-4D) {
            x += (hx / hLen) * 0.5D;
            z += (hz / hLen) * 0.5D;
        }
        mount.moveTo(x, rider.getY(), z, rider.getYRot(), 0.0F);
        if (!rider.level().noCollision(mount)) {
            mount.moveTo(rider.getX(), rider.getY(), rider.getZ(), rider.getYRot(), 0.0F);
        }
        // ★ 2026-11-18：立即写一次「骑手是青春少女 / 已突破潜能」同步字段，
        //   避免召唤首 tick 客户端还没收到同步值 → 误判为 1.0 速度 / 不能跳。
        mount.entityData.set(DATA_YOUTH_RIDER,
                com.besson.dice_game.data.role.YouthGirlSkillAdapter.isYouthGirl(rider));
        mount.entityData.set(DATA_YOUTH_POTENTIAL,
                com.besson.dice_game.data.RoleState.potential(rider));
        rider.level().addFreshEntity(mount);
        // 玩家骑上去（startRiding 默认 force）
        rider.startRiding(mount, true);
        return mount;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        // ★ 2026-11-20 转 LivingEntity：必须先调 super 定义 LivingEntity 自身同步字段
        //   （DATA_HEALTH_ID / DATA_LIVING_ENTITY_FLAGS 等），否则原版同步初始化缺字段会崩溃。
        super.defineSynchedData(builder);
        builder.define(DATA_OWNER, Optional.empty());
        builder.define(DATA_DASH_SEQ, 0);
        builder.define(DATA_LEAN, 0.0F);
        builder.define(DATA_WHEEL_ANGLE, 0.0F);
        builder.define(DATA_SPEED, 0.0F);
        builder.define(DATA_LITE, false);
        builder.define(DATA_YOUTH_RIDER, false);
        builder.define(DATA_YOUTH_POTENTIAL, false);
        // ★ 2026-11-19 座位参数同步字段（初值取原 static 默认值，保证与改动前视觉一致）。
        builder.define(DATA_SEAT_FRONT_Z, (float) SEAT_FRONT_Z);
        builder.define(DATA_SEAT_REAR_Z, (float) SEAT_REAR_Z);
        builder.define(DATA_SEAT_Y, (float) SEAT_Y);
    }

    // ------------------------------------------------------------------
    // 骑乘几何：主驾 + 后座（★ 2026-11-19 双座位）
    // ------------------------------------------------------------------

    /**
     * ★ 2026-11-19 双座位：照原版 Boat 的座位口径（本地 Z 前后排 + yRot(-getYRot) 旋转）。
     */
    /** 主驾座位本地 Z 偏移：0 = 碰撞箱中心（主驾居正，单人/双人一致）。 */
    public static final double SEAT_FRONT_Z = 0.0D;

    /** 后座座位本地 Z 偏移（- = 车尾，往中心收）。 */
    public static final double SEAT_REAR_Z = -0.75D;

    /** 座位本地 Y（脚底相对高度）。用户确认：主驾与后座两人均 1.15。 */
    public static final double SEAT_Y = 1.15D;

    // ---- 非青春少女摩托「碰撞伤害随速度」参数 ----
    /** 开始造成伤害的最低速度。 */
    public static final double DMG_SPEED_MIN = 0.3D;
    /** 达到最高伤害的速度。 */
    public static final double DMG_SPEED_MAX = 1.0D;
    /** 最低伤害。 */
    public static final int DMG_MIN = 1;
    /** 最高伤害。 */
    public static final int DMG_MAX = 7;

    /** 该实体是否为本坐骑的主人（按 owner UUID 匹配）。 */
    public boolean isOwner(Entity entity) {
        if (entity == null) {
            return false;
        }
        Optional<UUID> ownerId = this.getOwnerUuid();
        return ownerId.isPresent() && ownerId.get().equals(entity.getUUID());
    }

    /** 查找当前仍在车上的 owner 乘客（不依赖其在 passengers 中的下标）。 */
    private LivingEntity findOwnerPassenger() {
        Optional<UUID> ownerId = this.getOwnerUuid();
        if (ownerId.isEmpty()) {
            return null;
        }
        UUID id = ownerId.get();
        for (Entity passenger : this.getPassengers()) {
            if (passenger instanceof LivingEntity living && id.equals(living.getUUID())) {
                return living;
            }
        }
        return null;
    }

    /** 主驾（owner）当前是否在车上。 */
    public boolean hasOwnerPassenger() {
        return this.findOwnerPassenger() != null;
    }

    /** 按 owner UUID 在服务端在线玩家列表中查找车主（仅服务端可用）。 */
    private ServerPlayer findOnlineOwner() {
        UUID ownerId = this.getOwnerUuid().orElse(null);
        if (ownerId == null || this.level().getServer() == null) {
            return null;
        }
        return this.level().getServer().getPlayerList().getPlayer(ownerId);
    }

    /**
     * ★ 双座位偏移（照原版 {@code Boat#getPassengerAttachmentPoint} 本地 Z 前后排 + {@code yRot(-getYRot)}）：
     * <ul>
     *   <li>若存在 owner UUID：owner 恒坐主驾位（{@code DATA_SEAT_FRONT_Z}），非 owner 恒坐后座位
     *       （{@code DATA_SEAT_REAR_Z}）——即使主驾下车后座前移为 index 0，或主驾随后重新上车落在 index 1，
     *       前后座位仍保持严格一致，不会互换座位。</li>
     *   <li>若无 owner UUID（极端兜底）：退回按乘客下标（index 0 为前座，其余后座）。</li>
     * </ul>
     */
    @Override
    protected Vec3 getPassengerAttachmentPoint(Entity passenger, net.minecraft.world.entity.EntityDimensions dimensions, float partialTick) {
        boolean isRearSeat;
        if (this.getOwnerUuid().isPresent()) {
            isRearSeat = !this.isOwner(passenger);
        } else {
            boolean multi = this.getPassengers().size() > 1;
            isRearSeat = multi && this.getPassengers().indexOf(passenger) != 0;
        }
        double f = isRearSeat
                ? this.entityData.get(DATA_SEAT_REAR_Z)
                : this.entityData.get(DATA_SEAT_FRONT_Z);
        double y = this.entityData.get(DATA_SEAT_Y);
        return new Vec3(0.0D, y, f)
                .yRot(-this.getYRot() * (float) (Math.PI / 180.0D));
    }

    /**
     * ★ 2026-11-19 双座位：允许最多 2 名乘客（1 主驾 owner + 1 后座），且同一实体不得重复乘。
     * <p>主驾下车后若后座仍有人/女仆，保留主驾位给 owner，禁止第二名非 owner 占满双座导致 owner 无法回座。</p>
     */
    @Override
    public boolean canAddPassenger(Entity passenger) {
        if (passenger == null || this.getPassengers().size() >= 2) {
            return false;
        }
        if (this.getPassengers().contains(passenger)) {
            return false;
        }
        // 已有 owner 归属时：非 owner 只能占 1 个后座，始终为主驾预留位置。
        if (this.getOwnerUuid().isPresent() && !this.isOwner(passenger)) {
            int nonOwnerCount = 0;
            for (Entity existing : this.getPassengers()) {
                if (!this.isOwner(existing)) {
                    nonOwnerCount++;
                }
            }
            if (nonOwnerCount >= 1) {
                return false;
            }
        }
        return true;
    }

    @Override
    public LivingEntity getControllingPassenger() {
        // 只有 owner 能操控，无论 owner 在乘客列表中的下标；非 owner 后座前移为 index 0 时绝不能驾驶。
        return this.findOwnerPassenger();
    }

    // ------------------------------------------------------------------
    // 每 tick：客户端权威物理（驾驶者侧）/ 跟随（其余）+ 服务端碰撞伤害 + 生命周期
    // ------------------------------------------------------------------

    @Override
    public void tick() {
        super.tick();

        // ★ 2026-11-20 转 LivingEntity：载具 yaw 用 rotLerp 平滑逼近骑手视线朝向。
        //   改 LivingEntity 后骑手「身子」由 LivingEntity 默认渲染自动跟随【载具 yaw】，
        //   而骑手「头」仍自由跟鼠标准星（rider.getYRot()）——这正是原版马/扫帚的「身子跟车、
        //   头可自由扭」效果。载具 yaw 平滑（而非瞬时拷贝）让快速甩头时身子略滞后再追上，
        //   头部相对身子的可见转动更自然；yRotO 保留旧值供渲染插值（视觉不硬折）。
        LivingEntity controlling = this.getControllingPassenger();
        if (controlling != null) {
            this.yRotO = this.getYRot();
            this.setYRot(net.minecraft.util.Mth.rotLerp(STEER_SMOOTH, this.getYRot(), controlling.getYRot()));
            // ★ 2026-11-20 正解：维护【载具自身】yBodyRot —— LivingEntityRenderer.render 在骑乘时
            //   (shouldSit && vehicle instanceof LivingEntity) 用【载具.yBodyRot】决定骑手整体朝向
            //   (见 LivingEntityRenderer L62-63: f = rotLerp(livingentity.yBodyRotO, livingentity.yBodyRot))。
            this.yBodyRotO = this.yRotO;
            this.yBodyRot = this.getYRot();
        }

        // ★ 服务端 + 主驾不在车上（无论后座是否仍有女仆/第二玩家）→ 跳过非权威清零，交给保留期 coastTickServer 滑行。
        boolean serverCoasting = !this.level().isClientSide() && !this.hasOwnerPassenger();

        // ★ 客户端权威：本地驾驶者的客户端实例跑物理；其余（服务端 / 其他客户端）只跟随。
        //   判据与 Boat/AbstractMinecart 完全一致（Entity#isControlledByLocalInstance）。
        if (!serverCoasting && this.isControlledByLocalInstance()) {
            // 驾驶者本地实例：零延迟物理（服务端 AI 分支理论上也会进这里，但玩家载具服务端
            // isEffectiveAi() 为 false，故实际只有驾驶者客户端进入）。
            if (this.level().isClientSide()) {
                this.physicsTickClient();
                this.advanceWheelAngle(this.getDeltaMovement().horizontalDistance());
                // ★ 转向倾斜：物理跑完（deltaMovement 已是本 tick 最终速度）后算 lean，
                //   写入 DATA_LEAN → 原版同步链广播给其他玩家，别人看到的坐骑也倾斜。
                this.updateLean();
            } else {
                // 服务端 authority 兜底（理论上进不来，防御性留空：不重复跑客户端物理）。
                this.setDeltaMovement(Vec3.ZERO);
            }
        } else {
            // 非本地权威实例：不跑物理，位置由原版 ServerboundMoveVehiclePacket 同步跟随。
            this.followTickNonAuthoritative();
        }

        // 以下是「服务端专属」逻辑：生命周期 / 骑手校验 / 位置驱动的碰撞伤害结算。
        if (this.level().isClientSide()) {
            // ★ 2026-11-20 排气管火焰（客户端）：读同步速度 DATA_SPEED。
            //   ≥1.0 喷原版橙火 FLAME，>1.2 由渲染器绘制连续蓝色自发光流光拖尾；每 EXHAUST_PULSE_TICKS tick 一波。
            //   贴图尾焰（管口那个 3D 立方体）在渲染器里画，不在这里。
            YouthMountParticles.tickExhaustParticles(this);
            return;
        }
        if (!(this.level() instanceof ServerLevel level)) {
            this.discard();
            return;
        }

        // ① 生命上限：到点结束（full 默认 75s = 1500tick；lite 默认 50s = 1000tick；可被 extendLifetime 延长）。
        if (++this.age > this.lifetimeTicks) {
            DiceGameMod.LOGGER.info("[青春少女·坐骑] 达到 {}s 上限，结束（owner={}）",
                    this.lifetimeTicks / 20, uuidStr(this.getOwnerUuid()));
            dismiss();
            return;
        }

        // 定期清理已过期的碰撞冷却条目，防止长期续杯刷怪导致 hitCooldown 缓慢涨内存。
        if (this.age % HIT_COOLDOWN_CLEANUP_INTERVAL == 0 && !this.hitCooldown.isEmpty()) {
            long now = level.getGameTime();
            this.hitCooldown.entrySet().removeIf(entry -> now - entry.getValue() >= HIT_COOLDOWN_TICKS);
        }

        // ② 主驾校验：统一按 owner 是否在乘客列表中判断（不依赖 passenger index == 0）。
        //   · owner 在车上且存活 → 取消保留期并正常同步；
        //   · owner 不在车上（即便后座仍有女仆或第二玩家）：
        //       - 若 owner 在线但已死亡 → 直接 dismiss（不留 5s 保留期）；
        //       - 否则进入/继续 5s 保留期滑行，同步 DATA_SPEED 并允许 owner 重新上车回主驾。
        ServerPlayer rider = (this.findOwnerPassenger() instanceof ServerPlayer sp) ? sp : null;
        if (rider != null) {
            if (rider.isRemoved() || !rider.isAlive()) {
                dismiss();
                return;
            }
            this.dropGraceTicks = 0;
        } else {
            ServerPlayer onlineOwner = this.findOnlineOwner();
            if (onlineOwner != null && (!onlineOwner.isAlive() || onlineOwner.isRemoved())) {
                dismiss();
                return;
            }
            if (this.dropGraceTicks <= 0) {
                this.dropGraceTicks = DROP_GRACE_TICKS;
            }
            if (--this.dropGraceTicks <= 0) {
                DiceGameMod.LOGGER.info("[青春少女·坐骑] 下马保留期结束（5s 内未重新骑上），结束（owner={}）",
                        uuidStr(this.getOwnerUuid()));
                dismiss();
                return;
            }
            this.coastTickServer(level);
            this.updateServerMeasuredSpeed();
            // ★ 滑行期每 tick 同步 DATA_SPEED，确保停稳后火焰、粒子与蓝色光墙立即收敛归零。
            this.entityData.set(DATA_SPEED, (float) this.serverSpeedSmoothed);
            this.advanceWheelAngle(this.serverMeasuredHSpeed);
            applyCollisionDamage(level);
            return;
        }

        // ③ ★ 服务端不跑物理，但要用「位置差」反推驾驶者本 tick 实际速度（碰撞伤害口径）。
        this.updateServerMeasuredSpeed();

        // ③-c ★ 速度同步：写【上报口径】速度（丢包保持 + 尖峰限幅 + slew），不再广播原始位置差。
        //   用户 2026-11-21 实测：巡航到 MAX_SPEED 后引擎声断续 + 广角抽搐，根因就是这里广播了
        //   「0 ↔ 2v 方波」（位置包断档/原版 moved-wrongly 回旧位都会造成），而 pitch/FOV/尾焰阈值
        //   恰好压在巡航值 1.2 上。原始值仍供碰撞伤害使用（见 updateServerMeasuredSpeed 注释）。
        this.entityData.set(DATA_SPEED, (float) this.serverSpeedSmoothed);

        // ③-d ★ 同步「骑手是否青春少女 / 是否已突破潜能」给客户端（客户端速度/跳跃/冲刺判定要用）。
        //   附件 ROLE_CARD 不同步，客户端 getData 恒空 → 原先客户端 isYouthRider/潜能判定恒 false。
        this.entityData.set(DATA_YOUTH_RIDER,
                com.besson.dice_game.data.role.YouthGirlSkillAdapter.isYouthGirl(rider));
        this.entityData.set(DATA_YOUTH_POTENTIAL,
                com.besson.dice_game.data.RoleState.potential(rider));

        // ④ ★ 车轮角度：服务端用「位置差实测速度」累加并同步，所有客户端看到的一致。
        this.advanceWheelAngle(this.serverMeasuredHSpeed);

        // ⑤ 碰撞伤害（速度相关，带每目标冷却）—— 仍在服务端结算。
        applyCollisionDamage(level);
    }

    /**
     * ★ 客户端权威物理：仅在「驾驶者本地客户端」的 tick 里调用。
     *
     * <p>直接读 {@link net.minecraft.client.player.Input} 的 public 布尔字段
     * {@code up/down/left/right}（Automobility 1.21.1 同款），折算 forward/strafe，喂给
     * {@link #integrateMotion} 得到 deltaMovement，再 {@code move(MoverType.SELF, dm)}。
     * 位置一变，原版 {@code LocalPlayer.tick()} 会自动发 {@code ServerboundMoveVehiclePacket}
     * 把位置上报服务端。</p>
     */
    private void physicsTickClient() {
        if (net.neoforged.fml.loading.FMLEnvironment.dist == net.neoforged.api.distmarker.Dist.CLIENT) {
            com.besson.dice_game.client.entity.YouthMountClientHooks.tickLocalDriver(this);
        }
    }

    /**
     * 由 {@code YouthMountClientHooks} 在客户端读取本地输入后回调执行。
     * 参数仅使用通用类型，避免实体类持有任何 {@code net.minecraft.client.*} 符号引用。
     */
    public void applyClientDriverPhysics(
            net.minecraft.world.entity.player.Player rider,
            float forward,
            float strafe,
            boolean spaceHeldNow) {
        if (rider == null || rider.getVehicle() != this) {
            return;
        }

        // 朝 rider 的 yaw 方向加速（前进键 = 朝视线开）。
        this.integrateMotion(forward, strafe, rider.getYRot());

        // ★ 潜能冲刺：服务端把请求序号 +1 同步下来，客户端检测到新序号 → 本地施加冲量（零延迟）。
        //   lite 模式无冲刺：硬排除（双保险，服务端 onSub / dash 也已拦）。
        int dashSeq = this.entityData.get(DATA_DASH_SEQ);
        if (this.isYouthRider() && dashSeq != this.clientLastDashSeq) {
            this.clientLastDashSeq = dashSeq;
            this.applyDashImpulseClient(rider);
        }

        // ★ 2026-11-18 跳跃（语义 B：按住可补跳 + 落地宽限，修高速/掉头漏判）
        //   · 每 tick 更新落地宽限：本 tick onGround → 重置满；否则递减。
        //   · 跳跃条件：按住空格 && (onGround || 宽限>0) && 竖直速度未向上（vy<=0，防二段跳）。
        //   · 不做「按下边沿」限制——按住空格落地即自动跳（语义 B）。
        //   · 防二段跳靠两点：① 跳起后 onGround 持续 false，宽限 5 tick 内耗尽；② vy>0（向上）时不重复给动量。
        if (this.onGround()) {
            this.groundGraceTicks = JUMP_GROUND_GRACE_TICKS;
        } else if (this.groundGraceTicks > 0) {
            this.groundGraceTicks--;
        }
        boolean canJumpGround = this.onGround() || this.groundGraceTicks > 0;
        Vec3 dmBefore = this.getDeltaMovement();
        // ★ 2026-11-18 跳跃改为「骑手是青春少女 + 已突破潜能」才有：
        //   · 青春少女骑（full 或 lite）+ 骑手已突破潜能 → 才能按空格跳；
        //   · 非青春少女骑 → 永远不跳（硬排除 !isYouthRider()，即便骑手本身有潜能）。
        //   ★ potential 改读同步字段 DATA_YOUTH_POTENTIAL（服务端每 tick 写入）：旧实现读 ROLE_CARD
        //     附件，但该附件不同步 → 客户端恒空 → potential 恒 false → 潜能跳失效。现两端口径一致。
        boolean youth = this.isYouthRider();
        boolean potential = youth && this.hasYouthPotential();
        if (youth && potential && spaceHeldNow && canJumpGround && dmBefore.y <= 0.0D) {
            this.setDeltaMovement(dmBefore.x, JUMP_MOMENTUM, dmBefore.z);
        }

        // 原版推进（会撞墙、踩台阶）。
        // ★ 2026-11-22 台阶「预抬升」式推进（参考 Automobility 的 collide 台阶补充思路，独立实现，不复制代码）：
        //   vanilla Entity.move 的 step-up 在「1.3×1.6 大碰撞箱 + 草径 1/16 接缝」这种场景下经常过不了
        //   `vec31.horizontalDistanceSqr() > vec3.horizontalDistanceSqr()` 的严格比较（见 Entity.java:905-910），
        //   于是这一 tick 水平被挡 → move() 末尾把 deltaMovement 的水平分量清零（Entity.java:663-665）
        //   → 下一 tick 速度从 0 起 → 用户看到的「被绊住并明显减速」。分步 move 反而让这种「被挡→清零」
        //   在一 tick 内发生多次，更明显。
        //   修法：逐小段推进前，若水平被挡且脚上方 ≤1 格内有可容纳的抬升高度，就把该段改成
        //   「先抬 y 再水平」一次性 move（等价于自己实现台阶），从根上避免产生 horizontalCollision，
        //   速度不被清零；抬升高度用 collideBoundingBox 实测保证路径全通畅 → 不会穿墙。
        this.moveWithStepUp(this.getDeltaMovement());
    }

    /**
     * ★ 2026-11-22 台阶友好推进：把本 tick 位移拆成 ≤ {@link #SUBSTEP_MAX} 的小段逐段推进；
     * 每小段先尝试「预抬升」跨过 ≤1 格的高低差，跨不过再走原生 {@code move}。
     *
     * <p>保留分步（{@link #SUBSTEP_MAX}）：高速单 tick 位移可达数格，逐段推进能保证每段都做碰撞检测，
     * 避免「一步跨过薄墙/目标」的隧道效应。与旧版差别只在「每段先试预抬升」。</p>
     */
    private void moveWithStepUp(Vec3 delta) {
        if (delta == null
                || !Double.isFinite(delta.x)
                || !Double.isFinite(delta.y)
                || !Double.isFinite(delta.z)) {
            this.setDeltaMovement(Vec3.ZERO);
            return;
        }
        double len = delta.length();
        if (!Double.isFinite(len) || len < 1.0E-7D) {
            return;
        }
        int n = 1;
        if (len > SUBSTEP_MAX) {
            double rawSteps = Math.ceil(len / SUBSTEP_MAX);
            n = (rawSteps >= MAX_MOVE_SUBSTEPS) ? MAX_MOVE_SUBSTEPS : Math.max(1, (int) rawSteps);
        }
        double sx = delta.x / n;
        double sy = delta.y / n;
        double sz = delta.z / n;
        for (int s = 0; s < n; s++) {
            this.horizontalCollision = false;
            this.moveOneSubstep(new Vec3(sx, sy, sz));
            if (this.horizontalCollision) {
                // 水平撞墙后提前中止剩余水平子步，仅补完剩余竖直位移，避免重复碰撞开销与卡死。
                int remain = n - 1 - s;
                if (remain > 0 && Math.abs(sy) > 1.0E-6D) {
                    this.move(net.minecraft.world.entity.MoverType.SELF, new Vec3(0.0D, sy * remain, 0.0D));
                }
                break;
            }
        }
    }

    /**
     * 推进一小段：若能跨台阶则「抬 y + 水平」一步到位，否则原生 {@code move}。
     *
     * <p>只在「贴地 / 落地宽限内」尝试抬升，避免空中乱爬；抬升高度经
     * {@link net.minecraft.world.entity.Entity#collideBoundingBox} 实测，保证抬起后水平路径完全通畅，
     * 因此<b>不会穿墙</b>（2 格以上墙找不到 ≤1 格的抬升高度，自然退回原生 move 被挡住）。</p>
     */
    private void moveOneSubstep(Vec3 sub) {
        double horizSq = sub.x * sub.x + sub.z * sub.z;
        // 只在「贴地/落地宽限内」且「不在向上飞（跳跃）」时尝试抬升，避免空中乱爬或吃掉跳跃初速。
        if (horizSq > 1.0E-6D && sub.y <= 1.0E-3D && (this.onGround() || this.groundGraceTicks > 0)) {
            double lift = this.findStepLift(sub);
            if (lift > 0.0D) {
                double sx = this.getX();
                double sy = this.getY();
                double sz = this.getZ();
                this.move(net.minecraft.world.entity.MoverType.SELF, new Vec3(sub.x, lift, sub.z));
                double wantH = Math.sqrt(horizSq);
                double dxm = this.getX() - sx;
                double dzm = this.getZ() - sz;
                double gotH = Math.sqrt(dxm * dxm + dzm * dzm);
                if (gotH >= wantH - 1.0E-3D) {
                    return;   // 已抬升跨过，且水平也走满 → 本段完成（不产生 horizontalCollision，速度不被清零）
                }
                // 抬升后仍走不满（极少见，通常是侧向还卡着别的方块）→ 还原位置再做原生 move
                this.setPos(sx, sy, sz);
            }
        }
        this.move(net.minecraft.world.entity.MoverType.SELF, sub);
    }

    /**
     * 探测跨台阶所需的抬升高度（格）。返回 0 表示「无需 / 无法」抬升。
     *
     * <p>做法（与 Automobility 的 collide 台阶补充同思想，独立实现）：
     * <ol>
     *   <li>先用 {@code collideBoundingBox} 算「不抬升」时的水平位移；若水平没被挡 → 直接返回 0；</li>
     *   <li>从 1/16 格起逐步试抬升高度 L（≤ {@link #MAX_STEP_LIFT}）：先验证能垂直升起 L（头顶无阻挡），
     *       再验证在抬起 L 的碰撞箱上能走完本次水平位移且不碰任何方块；两者都满足即采用该 L。</li>
     * </ol>
     * 抬升上限 {@link #MAX_STEP_LIFT}=1.0 格：只跨 1 格以内台阶；2 格墙恒返回 0（climb 不上去）。</p>
     */
    private double findStepLift(Vec3 sub) {
        AABB box = this.getBoundingBox();
        double wantH = Math.sqrt(sub.x * sub.x + sub.z * sub.z);
        if (wantH < 1.0E-6D) {
            return 0.0D;
        }
        // ① 不抬升时的水平位移：没被挡就不用抬。
        Vec3 plain = net.minecraft.world.entity.Entity.collideBoundingBox(
                this, new Vec3(sub.x, 0.0D, sub.z), box, this.level(), java.util.Collections.emptyList());
        double plainH = Math.sqrt(plain.x * plain.x + plain.z * plain.z);
        if (plainH >= wantH - 1.0E-3D) {
            return 0.0D;
        }
        // ② 逐步试抬升高度（1/16 格粒度：覆盖 15/16→1 的草径接缝、半砖、楼梯等）。
        final double step = 0.0625D;
        for (double lift = step; lift <= MAX_STEP_LIFT + 1.0E-6D; lift += step) {
            // 头顶能否升起 lift？（若上方有天花板，up.y 会小于 lift）
            Vec3 up = net.minecraft.world.entity.Entity.collideBoundingBox(
                    this, new Vec3(0.0D, lift, 0.0D), box, this.level(), java.util.Collections.emptyList());
            if (up.y < lift - 1.0E-4D) {
                continue;   // 这个高度上不去，试更高也没意义（继续让循环自然结束）
            }
            AABB raised = box.move(0.0D, up.y, 0.0D);
            Vec3 h = net.minecraft.world.entity.Entity.collideBoundingBox(
                    this, new Vec3(sub.x, 0.0D, sub.z), raised, this.level(), java.util.Collections.emptyList());
            double hh = Math.sqrt(h.x * h.x + h.z * h.z);
            if (hh >= wantH - 1.0E-3D) {
                return up.y;   // 抬起后水平走满 → 采用此高度
            }
        }
        return 0.0D;
    }

    /**
     * ★ 2026-11-18：原 {@code hasPotentialClient(Player)} 已删除。
     *
     * <p><b>为什么删</b>：它读骑手 {@code ROLE_CARD} 附件（{@code AttachmentType<ItemStack>}）取
     * potential 标记，但该附件注册时<b>没有 {@code .sync(...)}</b> → 客户端 {@code getData} 恒空 →
     * 客户端潜能判定恒 false → 潜能跳失效。现改为服务端每 tick 写同步字段 {@link #DATA_YOUTH_POTENTIAL}，
     * 客户端经 {@link #hasYouthPotential()} 读取，两端口径一致。</p>
     */

    /**
     * ★ 2026-11-18：「骑手是不是青春少女（装备 role_17 卡）」。<b>读同步字段</b>（服务端每 tick 由
     * {@link #tick()} 的 ③-d 写入，{@code spawnFor} 也写一次）。
     *
     * <p><b>为什么改成读同步字段</b>：ROLE_CARD 是 NeoForge {@code AttachmentType}，注册时<b>没有</b>
     * {@code .sync(...)}，是纯服务端权威的。客户端 {@code getData(ROLE_CARD)} 恒读到默认
     * {@code ItemStack.EMPTY} → 旧实现（读附件）在客户端恒 false → 客户端物理里的速度上限 / 跳跃 /
     * 冲刺冲量判定全失效（服务端侧却正确）。现改由服务端判定写同步字段，客户端读它，两端口径一致。</p>
     *
     * <p>public：{@code LayerStore} / {@code MountSpeedDamageShield} / {@code ArenaBattles} /
     * {@code NetHackerSkillAdapter} 都要调用（均为服务端，读同步字段同样正确）。</p>
     */
    public boolean isYouthRider() {
        return this.entityData.get(DATA_YOUTH_RIDER);
    }

    /** 客户端：骑手是否已突破潜能（读同步字段 DATA_YOUTH_POTENTIAL）。 */
    public boolean hasYouthPotential() {
        return this.entityData.get(DATA_YOUTH_POTENTIAL);
    }

    /**
     * ★ 2026-11-18 潜能冲刺：在<b>当前水平速度</b>上叠加一个固定动量 {@link #DASH_IMPULSE}，
     * 而不是把速度设成某个绝对峰值。
     *
     * <p><b>旧实现（已修）</b>：把速度直接写成 {@code 方向 × (3.6 + (层数-1)×0.5)}，
     * 再让上限按窗口衰减。层数每涨一层，「冲刺瞬间」的速度跳变就大 0.5，用户体感即
     * 「第一次 1、第二次 2、第三次 3……动量越来越高」。</p>
     *
     * <p><b>新机制</b>：{@code 新速度 = 当前速度 + 方向 × DASH_IMPULSE}（<b>加法</b>），
     * 单次增量恒定；连按会自然累加变快（用户要的「可叠加、无封顶」）。叠加后的实际速度
     * 写入 {@link #speedCeiling}，由 {@link #integrateMotion} 每 tick 按 {@link #DASH_DECAY}
     * 指数泄回 {@link #MAX_SPEED} —— 不能直接 clamp 到 MAX_SPEED，否则下一 tick 就把刚加的
     * 动量吃掉。</p>
     *
     * <p>竖直方向照旧叠加 {@link #DASH_UP_MOMENTUM}（不封顶，按用户 2026-11-18 要求）。
     * 实际可连冲次数仍由方块值决定：每次冲刺消耗 {@code DASH_COST=5}、方块值上限 20 → 最多 4 次。</p>
     *
     * <p>方向/归一化思路参考 Create: Rail Grinding 的「目标速度 vs 当前速度分离」思想
     * （MIT，作者 Juni Knytt）；本实现只借鉴算法思想，不复制其代码。</p>
     */
    private void applyDashImpulseClient(net.minecraft.world.entity.player.Player rider) {
        Vec3 look = rider.getLookAngle();
        // 水平单位方向（忽略俯仰分量）。
        double hx = look.x;
        double hz = look.z;
        double hlen = Math.sqrt(hx * hx + hz * hz);
        if (hlen < 1e-4D) {
            // 视线几乎垂直（抬头/低头）：退回骑手 yaw 的水平前向，避免除零。
            double yaw = Math.toRadians(rider.getYRot());
            hx = -Math.sin(yaw);
            hz = Math.cos(yaw);
            hlen = 1.0D;
        }
        hx /= hlen;
        hz /= hlen;

        // ★ 叠加动量：在「当前速度」上加，同时施加安全速度上限防创造无限连冲失控/卡顿。
        Vec3 dm = this.getDeltaMovement();
        double baseX = Double.isFinite(dm.x) ? dm.x : 0.0D;
        double baseY = Double.isFinite(dm.y) ? dm.y : 0.0D;
        double baseZ = Double.isFinite(dm.z) ? dm.z : 0.0D;
        double vx = baseX + hx * DASH_IMPULSE;
        double vz = baseZ + hz * DASH_IMPULSE;
        double newHSpeed = Math.sqrt(vx * vx + vz * vz);
        if (newHSpeed > MAX_CLIENT_DASH_SPEED) {
            double scale = MAX_CLIENT_DASH_SPEED / newHSpeed;
            vx *= scale;
            vz *= scale;
            newHSpeed = MAX_CLIENT_DASH_SPEED;
        }
        // 向上动量照旧 +0.15，附带极高安全上限（生存连冲触达不到，仅防创造无限连冲抛飞）。
        double vy = Math.min(MAX_CLIENT_DASH_UP_SPEED, Math.max(baseY, 0.0D) + DASH_UP_MOMENTUM);
        this.setDeltaMovement(vx, vy, vz);

        double boosted = Math.min(MAX_CLIENT_DASH_SPEED, newHSpeed * DASH_CEILING_HEADROOM);
        if (boosted > this.speedCeiling) {
            this.speedCeiling = boosted;
        }
    }

    /**
     * 非本地权威实例（服务端 / 其他客户端玩家看到别人的坐骑）：不跑物理，只做跟随。
     *
     * <p>服务端：位置由 {@code ServerboundMoveVehiclePacket} → {@code handleMoveVehicle}
     * → {@code entity.move(MoverType.PLAYER, ...)} + {@code absMoveTo} 驱动，我们能做的只是
     * 清零本地 deltaMovement（避免原版默认重力/摩擦干扰）。其他客户端：位置由服务端
     * 位置包插值跟随（原版 Entity 追踪 + {@code lerpTo}），这里同样清零 deltaMovement。</p>
     */
    private void followTickNonAuthoritative() {
        // 服务端 + 主驾不在车上（保留期滑行，无论后座是否有女仆/第二玩家）→ 保留动量给 coastTickServer，不清零。
        if (!this.level().isClientSide() && !this.hasOwnerPassenger()) {
            return;
        }
        // 服务端主驾在车上 / 其他客户端：清掉 deltaMovement，位置交给同步链路。
        this.setDeltaMovement(Vec3.ZERO);
    }

    /**
     * ★ 2026-11-19 下马保留期内的「服务端滑行」：保持下马瞬间的动量，按摩擦衰减、重力落地。
     */
    private void coastTickServer(net.minecraft.server.level.ServerLevel level) {
        Vec3 dm = this.getDeltaMovement();
        double curX = Double.isFinite(dm.x) ? dm.x : 0.0D;
        double curY = Double.isFinite(dm.y) ? dm.y : 0.0D;
        double curZ = Double.isFinite(dm.z) ? dm.z : 0.0D;
        // 服务端权威下 deltaMovement 平时是 0，下马瞬间用服务端实测的上一 tick 位移初始化滑行动量（受合法极速封顶）。
        if (Math.abs(curX) < 1.0E-4D && Math.abs(curZ) < 1.0E-4D) {
            double hdx = Double.isFinite(this.serverMeasuredDX) ? this.serverMeasuredDX : 0.0D;
            double hdz = Double.isFinite(this.serverMeasuredDZ) ? this.serverMeasuredDZ : 0.0D;
            double hSq = hdx * hdx + hdz * hdz;
            if (hSq > 1.0E-6D) {
                double hLen = Math.sqrt(hSq);
                if (hLen > MAX_SERVER_DAMAGE_SPEED) {
                    double scale = MAX_SERVER_DAMAGE_SPEED / hLen;
                    hdx *= scale;
                    hdz *= scale;
                }
                curX = hdx;
                curZ = hdz;
            }
        }
        // 竖直：落地归零，否则施重力（与 physicsTickClient 同口径）。
        double vy = curY;
        if (this.onGround()) {
            vy = 0.0D;
        } else {
            vy = Math.max(-1.2D, vy - GRAVITY);
        }
        // 水平：摩擦衰减。
        double vx = curX * FRICTION;
        double vz = curZ * FRICTION;
        // 速度极低时直接归零，避免无限滑行。
        if (Math.abs(vx) < 0.001D) {
            vx = 0.0D;
        }
        if (Math.abs(vz) < 0.001D) {
            vz = 0.0D;
        }
        this.setDeltaMovement(vx, vy, vz);
        this.move(net.minecraft.world.entity.MoverType.SELF, this.getDeltaMovement());
    }

    /**
     * ★ 2026-11-19 右键上摩托：让车主在「下马保留期」内经右键重新骑回主驾位（即使后座仍有女仆/第二玩家）。
     */
    @Override
    public net.minecraft.world.InteractionResult interact(net.minecraft.world.entity.player.Player player,
                                                          net.minecraft.world.InteractionHand hand) {
        if (player instanceof ServerPlayer sp
                && !this.hasOwnerPassenger()
                && this.isOwner(sp)
                && this.canAddPassenger(sp)) {
            if (!this.isRemoved() && this.isAlive()) {
                if (sp.startRiding(this, true)) {
                    this.dropGraceTicks = 0;   // 重新骑上，取消保留期
                    return net.minecraft.world.InteractionResult.CONSUME;
                }
            }
        }
        return super.interact(player, hand);
    }

    /**
     * 接收骑手本 tick 的 WASD 输入（由 {@code MountInputPayload} 的服务端处理器调用）。
     *
     * <p>★ 客户端权威后，服务端不再需要输入来跑物理（物理已在客户端跑），本方法仅<b>保留兼容</b>：
     * 把值 clamp 存下，供服务端在需要时读取「骑手意图」（如日志 / 未来判定）。<b>不驱动物理位置</b>。</p>
     *
     * @param forward 前进量（1=W，-1=S）
     * @param strafe  左右量（1=左，-1=右）
     */
    public void setMountInput(float forward, float strafe) {
        float safeForward = Float.isFinite(forward) ? forward : 0.0F;
        float safeStrafe = Float.isFinite(strafe) ? strafe : 0.0F;
        this.mountForward = net.minecraft.util.Mth.clamp(safeForward, -1.0F, 1.0F);
        this.mountStrafe = net.minecraft.util.Mth.clamp(safeStrafe, -1.0F, 1.0F);
    }

    /**
     * 速度积分：forward/strafe 输入 + rider yaw → 加速度 / 摩擦 / 重力 → 写回 deltaMovement。
     * 纯算法，客户端调用；服务端不再调用。整体是街机式简化载具手感（不复制 Automobility 代码）。
     *
     * @param forward 前进量（1=前进，-1=后退），已折算为布尔键状态
     * @param strafe  左右量（1=左，-1=右）
     * @param riderYaw 骑手 yaw（度）
     */
    private void integrateMotion(float forward, float strafe, float riderYaw) {
        Vec3 rawDm = this.getDeltaMovement();
        double dmX = Double.isFinite(rawDm.x) ? rawDm.x : 0.0D;
        double dmY = Double.isFinite(rawDm.y) ? rawDm.y : 0.0D;
        double dmZ = Double.isFinite(rawDm.z) ? rawDm.z : 0.0D;
        Vec3 dm = new Vec3(dmX, dmY, dmZ);

        double yaw = Math.toRadians(riderYaw);
        // MC 坐标：yaw=0 朝 +Z；cossin 与 getLookAngle 水平分量一致。
        double sin = Math.sin(yaw);
        double cos = Math.cos(yaw);
        // ★ 2026-11-18 修复「左右反」：直接照搬原版 Entity#getInputVector 的映射。
        //   getInputVector(strafe=xxa, forward=zza, yaw) 的世界输出为：
        //     worldX = strafe*cos − forward*sin
        //     worldZ = forward*cos + strafe*sin
        //   其中 xxa（=Input.leftImpulse）在「按 A（left）」时为 +1（见 KeyboardInput#calculateImpulse），
        //   与本方法的 strafe（A=+1、D=−1）口径一致；zza（forward）W=+1。
        //   即：前进方向 = (-sin, +cos)（= getLookAngle 水平分量）；
        //       玩家左方 = (+cos, +sin)（面向 +Z 时 = +X 东，正是玩家左手边）✅
        //   旧代码把左方写成 (-cos, -sin)（X、Z 两个分量都反了）→ 按 A 往右走。
        // ★ 2026-11-18 方向权重：前进 100%，后退 50%，左右 30%。
        //   旧代码把方向强行归一到单位长度再乘 ACCEL，会把「侧移/倒车更弱」的差异抹平，
        //   所以这里先按权重合成输入向量，只在「对角线模长 > 1」时归一化（防止斜着走超速）。
        double fw = (forward < 0.0F) ? forward * BACKWARD_SPEED_SCALE : forward;
        double st = strafe * STRAFE_SPEED_SCALE;
        double ax = 0.0D;
        double az = 0.0D;
        if (fw != 0.0D || st != 0.0D) {
            ax = (-sin * fw) + (cos * st);
            az = (cos * fw) + (sin * st);
            double inLen = Math.sqrt(fw * fw + st * st);
            if (inLen > 1.0D) {
                ax /= inLen;
                az /= inLen;
            }
            ax *= ACCEL;
            az *= ACCEL;
        }
        double vx = dm.x + ax;
        double vz = dm.z + az;

        // 无输入时施加摩擦（有输入时摩擦更小，手感更「跟脚」）。
        double fric = (forward == 0.0F && strafe == 0.0F) ? FRICTION : 0.98D;
        vx *= fric;
        vz *= fric;

        // ★ 方向基础上限：前进满速；后退 50%；纯左右 30%；无输入沿用满速（滑行靠摩擦收敛）。
        //   ⚠️ 冲刺仍是「沿视线方向加速」，不受方向权重影响（冲刺是技能，不是平移输入）；
        //      但冲刺完后天花板会朝当前方向的上限回落，所以「边侧移边冲刺」会有一次爆发，
        //      然后速度回落到 30%，不会让侧移长期保持冲刺速度。
        double groundCap;
        if (forward > 0.0F) {
            groundCap = effectiveMaxSpeed();
        } else if (forward < 0.0F) {
            groundCap = effectiveMaxSpeed() * BACKWARD_SPEED_SCALE;
        } else if (strafe != 0.0F) {
            groundCap = effectiveMaxSpeed() * STRAFE_SPEED_SCALE;
        } else {
            groundCap = effectiveMaxSpeed();
        }

        // ★ 非青春少女（速度上限 1.0）：天花板钳到 effectiveMaxSpeed，避免首 tick 短暂超速。
        //   青春少女（速度上限 1.2）正常由冲刺抬升，无需此处钳制。
        if (!this.isYouthRider()) {
            this.speedCeiling = Math.min(this.speedCeiling, effectiveMaxSpeed());
        }

        // ★ 速度天花板每 tick 向「方向基础上限」指数回落 —— 冲刺叠加的动量靠它平滑泄掉。
        //   回落目标不是固定 MAX_SPEED，否则「边侧移边冲刺」时动量会被一刀切到 30%。
        if (this.speedCeiling > groundCap) {
            this.speedCeiling = groundCap + (this.speedCeiling - groundCap) * DASH_DECAY;
            if (this.speedCeiling < groundCap + 1.0E-4D) {
                this.speedCeiling = groundCap;
            }
        } else {
            this.speedCeiling = groundCap;
        }
        double cap = this.speedCeiling;
        double hSpeed = Math.sqrt(vx * vx + vz * vz);
        if (hSpeed > cap) {
            double scale = cap / hSpeed;
            vx *= scale;
            vz *= scale;
        }

        // 重力 + 落地归零。
        double vy = dm.y;
        if (this.onGround()) {
            vy = 0.0D;
        } else {
            vy = Math.max(-1.2D, vy - GRAVITY);
        }

        this.setDeltaMovement(vx, vy, vz);
    }

    /**
     * ★ 转向倾斜计算（仅驾驶者客户端每 tick 调用，物理之后）。
     *
     * <h3>为什么用「速度航向变化 Δyaw」而不是 {@code getYRot()}</h3>
     * <p>本载具是裸 {@code Entity}：{@code getYRot()} 只在 {@code spawnFor} 时初始化为骑手 yaw，
     * {@code move(MoverType.SELF)} <b>不会</b>随移动方向更新 yaw。真正随转向变化的是<b>速度方向</b>
     * （{@link #integrateMotion} 按 rider 视线方向加速）。因此用速度矢量航向角
     * {@code atan2(vz, vx)} 的 tick 间差值度量转向幅度最可靠、最不抖（静止时速度为 0 → 视为无转向）。</p>
     *
     * <h3>符号约定</h3>
     * <p>MC 坐标 x 向东、z 向南，水平速度方向角 {@code atan2(vz, vx)} 增大 = 顺时针偏转（俯视看往右）。
     * 本实现取 {@code targetLean = +Δyaw×...}：左转（Δ 减小，负）→ 负 lean，右转 → 正 lean ——
     * 即「向内倾」的视觉直觉：右转车体向右（自身 +X 侧）压，左转向左压。若实机看反，只需把
     * {@link #STEER_COEF} 取负即可翻转。</p>
     */
    private void updateLean() {
        YouthMountFx.updateLean(this);
    }

    /** 累加车轮角度（度），写入同步字段。转速 = 水平速度线性映射，上限 {@link #WHEEL_MAX_DEG_PER_TICK}。 */
    private void advanceWheelAngle(double hSpeed) {
        YouthMountFx.advanceWheelAngle(this, hSpeed);
    }

    /** 上一 tick 的车轮角度（渲染插值用）。★ 包级可见：{@link YouthMountFx} 读写。 */
    float prevWheelAngle = 0.0F;

    /**
     * 渲染用：车轮角度（度）。用 partialTick 在「上一 tick」与「当前 tick」之间插值，
     * 使轮子转动达到渲染帧率平滑（否则整数 tick 更新 = 20fps，看起来一跳一跳）。
     */
    public float getWheelAngle(float partialTick) {
        return YouthMountFx.getWheelAngle(this, partialTick);
    }

    /** 当前平滑倾斜角（度）。渲染器读取。<b>读同步字段</b>而非本地 currentLean，保证非权威端也拿到值。 */
    public float getLean(float partialTick) {
        return YouthMountFx.getLean(this, partialTick);
    }

    /** 渲染/客户端逻辑用：当前水平速度（格/tick），读同步字段。 */
    public float getSpeed() {
        return this.entityData.get(DATA_SPEED);
    }

    /**
     * ★ 2026-11-21 新增：显示/音效/广角用的速度读数。
     *
     * <p><b>为什么不能直接用 {@link #getSpeed()}</b>：那是服务端「每 tick 位置差」的上报值，
     * 受位置包到达节奏与原版 moved-wrongly 回旧位影响，即便做了限幅+slew 仍有残余步进。
     * 而驾驶者的本地客户端<b>自己就是权威物理</b>，{@code getDeltaMovement().horizontalDistance()}
     * 就是精确的当 tick 速度（{@link #tick()} 里的轮角也是同一口径），零网络噪声。</p>
     *
     * <p>非驾驶者端（旁观者 / 服务端）仍读同步值 —— 他们本来也没跑物理。</p>
     */
    public float getDisplaySpeed() {
        if (this.level().isClientSide()
                && net.neoforged.fml.loading.FMLEnvironment.dist == net.neoforged.api.distmarker.Dist.CLIENT
                && com.besson.dice_game.client.entity.YouthMountClientHooks.isLocalDriver(this)) {
            return (float) this.getDeltaMovement().horizontalDistance();
        }
        return this.entityData.get(DATA_SPEED);
    }

    /**
     * ★ 2026-11-21 对外暴露本车速度上限（格/tick）：full = {@link #MAX_SPEED}（1.2），
     * lite / 非青春少女 = 1.0。
     *
     * <p>给音效 pitch 与广角做归一化用 —— 之前它们都写死 {@link #MAX_SPEED}，
     * 导致 lite 车（上限 1.0）永远到不了标称的最高音调/最大广角。</p>
     */
    public double getEffectiveMaxSpeed() {
        return this.effectiveMaxSpeed();
    }

    /** 重置服务端位移与扫掠箱历史（传送/切维/读档时调用，防误算速度或构造巨型扫掠 AABB）。 */
    private void resetServerMotionTracking() {
        this.prevServerPos = null;
        this.lastMeasuredLevel = this.level();
        this.serverMeasuredHSpeed = 0.0D;
        this.serverMeasuredDX = 0.0D;
        this.serverMeasuredDZ = 0.0D;
        this.serverSpeedSmoothed = 0.0D;
        this.speedHoldTicks = 0;
        this.lastCollisionX = Double.NaN;
        this.lastCollisionY = Double.NaN;
        this.lastCollisionZ = Double.NaN;
        this.skipCollisionThisTick = true;
    }

    @Override
    public void teleportTo(double x, double y, double z) {
        super.teleportTo(x, y, z);
        this.resetServerMotionTracking();
    }

    @Override
    public boolean teleportTo(ServerLevel level, double x, double y, double z,
            java.util.Set<net.minecraft.world.entity.RelativeMovement> relativeMovements,
            float yRot, float xRot) {
        boolean moved = super.teleportTo(level, x, y, z, relativeMovements, yRot, xRot);
        if (moved) {
            this.resetServerMotionTracking();
        }
        return moved;
    }

    @Override
    public Entity changeDimension(net.minecraft.world.level.portal.DimensionTransition transition) {
        this.resetServerMotionTracking();
        Entity moved = super.changeDimension(transition);
        if (moved instanceof YouthMountEntity newMount) {
            newMount.resetServerMotionTracking();
        }
        return moved;
    }

    /**
     * ★ 服务端用「位置差」反推驾驶者本 tick 的实际水平速度（格/tick）。
     *
     * <p>含瞬移/切维/非有限位移保护：单 tick 3D 位移超过 {@link #TELEPORT_SPEED_THRESHOLD}
     * 或维度发生变化、或坐标非有限值时，视为瞬移，跳过本 tick 碰撞并立即重置历史坐标。</p>
     */
    private void updateServerMeasuredSpeed() {
        Vec3 cur = this.position();
        if (!Double.isFinite(cur.x) || !Double.isFinite(cur.y) || !Double.isFinite(cur.z)
                || (this.lastMeasuredLevel != null && this.lastMeasuredLevel != this.level())) {
            this.resetServerMotionTracking();
            this.prevServerPos = (Double.isFinite(cur.x) && Double.isFinite(cur.y) && Double.isFinite(cur.z)) ? cur : null;
            return;
        }
        this.lastMeasuredLevel = this.level();

        if (this.prevServerPos != null) {
            double dx = cur.x - this.prevServerPos.x;
            double dy = cur.y - this.prevServerPos.y;
            double dz = cur.z - this.prevServerPos.z;
            double dist3DSq = dx * dx + dy * dy + dz * dz;
            if (!Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)
                    || !Double.isFinite(dist3DSq)
                    || dist3DSq > TELEPORT_SPEED_THRESHOLD * TELEPORT_SPEED_THRESHOLD) {
                // 单 tick 超阈位移：视为瞬移/异常包，跳过本 tick 碰撞并立即重置历史位置与扫掠起点。
                this.serverMeasuredHSpeed = 0.0D;
                this.serverMeasuredDX = 0.0D;
                this.serverMeasuredDZ = 0.0D;
                this.serverSpeedSmoothed = 0.0D;
                this.speedHoldTicks = 0;
                this.prevServerPos = cur;
                this.lastCollisionX = Double.NaN;
                this.lastCollisionY = Double.NaN;
                this.lastCollisionZ = Double.NaN;
                this.skipCollisionThisTick = true;
                return;
            }
            this.serverMeasuredDX = dx;
            this.serverMeasuredDZ = dz;
            this.serverMeasuredHSpeed = Math.sqrt(dx * dx + dz * dz);
        } else {
            this.serverMeasuredHSpeed = 0.0D;
            this.serverMeasuredDX = 0.0D;
            this.serverMeasuredDZ = 0.0D;
        }
        this.prevServerPos = cur;

        // 上报口径限幅改用服务端合法常量（不再读取仅客户端维护的 speedCeiling）。
        double reportCap = this.isYouthRider()
                ? MAX_SERVER_DAMAGE_SPEED
                : this.effectiveMaxSpeed() * SPEED_REPORT_SPIKE_CAP;
        boolean riding = this.hasOwnerPassenger();
        if (!riding) {
            // 服务端自主滑行期无网络位置包抖动：直接跟踪实测速度，撞墙停稳立即归零停火。
            this.speedHoldTicks = 0;
            this.serverSpeedSmoothed = Math.min(this.serverMeasuredHSpeed, reportCap);
            return;
        }

        boolean packetGap = this.serverMeasuredHSpeed < SPEED_REPORT_ZERO_EPS
                && this.serverSpeedSmoothed > SPEED_REPORT_ZERO_EPS;
        if (packetGap && this.speedHoldTicks < SPEED_REPORT_MAX_HOLD_TICKS) {
            this.speedHoldTicks++;
        } else {
            this.speedHoldTicks = 0;
            double target = Math.min(this.serverMeasuredHSpeed, reportCap);
            double step = net.minecraft.util.Mth.clamp(
                    target - this.serverSpeedSmoothed, -SPEED_REPORT_MAX_STEP, SPEED_REPORT_MAX_STEP);
            this.serverSpeedSmoothed += step;
        }
    }

    /** 包级可见：暴露 {@code Entity.random}（protected）给同包 {@link YouthMountParticles} 使用。语义等同原 {@code this.random}。 */
    net.minecraft.util.RandomSource rng() {
        return this.random;
    }

    /** 包级可见：读同步速度字段 {@code DATA_SPEED}（private）给同包 {@link YouthMountParticles} 使用。语义等同原 {@code this.entityData.get(DATA_SPEED)}。 */
    float rawSyncSpeed() {
        return this.entityData.get(DATA_SPEED);
    }

    /** 包级可见：写同步倾斜字段 {@code DATA_LEAN}（private）给同包 {@link YouthMountFx} 使用。语义等同原 {@code this.entityData.set(DATA_LEAN, v)}。 */
    void setLeanSync(float v) {
        this.entityData.set(DATA_LEAN, v);
    }

    /** 包级可见：读同步倾斜字段 {@code DATA_LEAN}（private）给同包 {@link YouthMountFx} 使用。 */
    float getLeanSync() {
        return this.entityData.get(DATA_LEAN);
    }

    /** 包级可见：写同步车轮角度字段 {@code DATA_WHEEL_ANGLE}（private）给同包 {@link YouthMountFx} 使用。语义等同原 {@code this.entityData.set(DATA_WHEEL_ANGLE, v)}。 */
    void setWheelAngleSync(float v) {
        this.entityData.set(DATA_WHEEL_ANGLE, v);
    }

    /** 包级可见：读同步车轮角度字段 {@code DATA_WHEEL_ANGLE}（private）给同包 {@link YouthMountFx} 使用。 */
    float getWheelAngleSync() {
        return this.entityData.get(DATA_WHEEL_ANGLE);
    }

    /** 碰撞伤害：AABB 相交 + 每目标 0.5s 冷却 + 速度相关伤害（服务端合法极速封顶 + 瞬移保护）。 */
    private void applyCollisionDamage(ServerLevel level) {
        try {
            if (this.skipCollisionThisTick) {
                this.skipCollisionThisTick = false;
                return;
            }
            if (!Double.isFinite(this.serverMeasuredHSpeed) || this.serverMeasuredHSpeed <= 0.0D) {
                return;
            }
            // 服务端伤害用速度硬封顶（覆盖满配 4 连冲极速 7.2，阻止瞬移/异常包暴伤）。
            double hSpeed = Math.min(this.serverMeasuredHSpeed, MAX_SERVER_DAMAGE_SPEED);
            int dmg;
            if (!this.isYouthRider()) {
                // 非青春少女（骑呼啸摩托等）：常规线性 DMG_SPEED_MIN(0.3) 起、每 0.1 速 +1、满 DMG_SPEED_MAX(1.0) 达 DMG_MAX(7) 封顶。
                if (hSpeed < DMG_SPEED_MIN) {
                    return;
                }
                double clampedSpeed = Math.min(hSpeed, DMG_SPEED_MAX);
                dmg = Math.min(DMG_MAX, Math.max(DMG_MIN,
                        (int) Math.floor(DMG_MIN + (clampedSpeed - DMG_SPEED_MIN) / 0.1D)));
            } else {
                // 青春少女两段式伤害（2026-11-19 / 2026-11-21 定稿口径，公式与注释严格一致）：
                //   一段（v ≤ MAX_SPEED=1.2）：v < 0.3 不造成伤害；其余 dmg = floor(atk)，v ≥ 1.0 且不足 10 保底 10。
                //   二段（v > MAX_SPEED=1.2）：base1 = max(floor(atk), 10)，x = v − 1.2，
                //       M(v) = 1 + x/6 + x²/3（锚点：v=1.2→M=1.0, 2.7→M=2.0, 4.2→M=4.5, 5.7→M=8.5, 7.2→M=14.0），
                //       dmg = floor(base1 × M(v))，v 受 MAX_SERVER_DAMAGE_SPEED(7.2) 硬封顶。
                ServerPlayer yRider = (this.getControllingPassenger() instanceof ServerPlayer sp) ? sp : null;
                double atk = (yRider != null)
                        ? yRider.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE)
                        : 0.0D;
                int base1 = Math.max(10, (int) Math.floor(atk));
                if (hSpeed <= MAX_SPEED) {
                    if (hSpeed < DMG_SPEED_MIN) {
                        return;
                    }
                    int base = (int) Math.floor(atk);
                    if (hSpeed >= 1.0D && base < 10) {
                        base = 10;
                    }
                    dmg = base;
                } else {
                    double x = hSpeed - MAX_SPEED;
                    double mult = 1.0D + x / 6.0D + x * x / 3.0D;
                    dmg = (int) Math.floor(base1 * mult);
                }
            }
            if (dmg <= 0) {
                return;
            }

            long now = level.getGameTime();
            // 扫掠 AABB：仅当上一 tick 坐标有限且位移在瞬移阈值以内时才合并，彻底杜绝巨型扫掠箱。
            AABB box = this.getBoundingBox().inflate(0.3D);
            if (Double.isFinite(this.lastCollisionX)
                    && Double.isFinite(this.lastCollisionY)
                    && Double.isFinite(this.lastCollisionZ)) {
                double cdx = this.getX() - this.lastCollisionX;
                double cdy = this.getY() - this.lastCollisionY;
                double cdz = this.getZ() - this.lastCollisionZ;
                if (cdx * cdx + cdy * cdy + cdz * cdz <= TELEPORT_SPEED_THRESHOLD * TELEPORT_SPEED_THRESHOLD) {
                    AABB prevBox = new AABB(
                            this.lastCollisionX - this.getBbWidth() * 0.5D, this.lastCollisionY, this.lastCollisionZ - this.getBbWidth() * 0.5D,
                            this.lastCollisionX + this.getBbWidth() * 0.5D, this.lastCollisionY + this.getBbHeight(), this.lastCollisionZ + this.getBbWidth() * 0.5D)
                            .inflate(0.3D);
                    box = box.minmax(prevBox);
                }
            }

            net.minecraft.world.entity.Entity hurtSource = this.getControllingPassenger();
            if (!(hurtSource instanceof ServerPlayer)) {
                hurtSource = null;   // 下马滑行：无来源星斗伤害（ArenaDamage 返回无攻击者的 dice_game:arena）
            }

            for (LivingEntity target : level.getEntitiesOfClass(
                    LivingEntity.class, box, e -> this.canHit(e))) {
                Long last = hitCooldown.get(target.getUUID());
                if (last != null && now - last < HIT_COOLDOWN_TICKS) {
                    continue;
                }
                hitCooldown.put(target.getUUID(), now);
                // 仅当星斗伤害实际扣血（applied > 0）时才推飞、播粒子与音效，防止推飞 ArenaFreeze 冻结目标或无敌目标。
                int applied = ArenaDamage.apply(target, hurtSource, dmg);
                if (applied > 0) {
                    Vec3 diff = target.position().subtract(this.position());
                    Vec3 dir = diff.lengthSqr() > 1.0E-6D ? diff.normalize() : Vec3.ZERO;
                    Vec3 push = dir.scale(Math.min(0.6D, hSpeed));
                    target.push(push.x, Math.min(0.3D, hSpeed * 0.4D), push.z);
                    level.sendParticles(ParticleTypes.CRIT,
                            target.getX(), target.getY() + target.getEyeHeight() * 0.5D, target.getZ(),
                            6, 0.2D, 0.2D, 0.2D, 0.05D);
                    level.playSound(null, target.blockPosition(), SoundEvents.PLAYER_ATTACK_CRIT,
                            SoundSource.PLAYERS, 0.8F, 1.2F);
                    DiceGameMod.LOGGER.info("[青春少女·坐骑] 碰撞命中 {}：速度={} 公式伤害={} 实伤={}",
                            target.getName().getString(), String.format("%.3f", hSpeed), dmg, applied);
                }
            }
        } finally {
            // 无论本 tick 是否提前返回，均刷新上一 tick 碰撞坐标，避免低速移动后残留旧点撑出巨型扫掠箱。
            this.lastCollisionX = this.getX();
            this.lastCollisionY = this.getY();
            this.lastCollisionZ = this.getZ();
        }
    }

    /**
     * 可碰撞命中目标校验：排除非存活/已移除、自身、盔甲架、创造/旁观玩家、同车乘客/乘骑实体、
     * 车主本人、PvP 关闭时的玩家、队友不可伤玩家、车主驯服宠物及同主车万女仆（软联动零硬依赖）。
     */
    private boolean canHit(LivingEntity e) {
        if (e == null || e == this) {
            return false;
        }
        if (!e.isAlive() || e.isRemoved()) {
            return false;
        }
        if (e instanceof net.minecraft.world.entity.decoration.ArmorStand) {
            return false;
        }
        if (e instanceof net.minecraft.world.entity.player.Player p && (p.isCreative() || p.isSpectator())) {
            return false;
        }
        if (this.hasPassenger(e) || e.getVehicle() != null) {
            return false;
        }
        if (this.isOwner(e)) {
            return false;
        }

        UUID ownerId = this.getOwnerUuid().orElse(null);
        LivingEntity controlling = this.getControllingPassenger();
        net.minecraft.world.entity.player.Player ownerPlayer =
                (controlling instanceof net.minecraft.world.entity.player.Player cp) ? cp : this.findOnlineOwner();

        if (e instanceof net.minecraft.world.entity.player.Player targetPlayer) {
            if (this.level().getServer() != null && !this.level().getServer().isPvpAllowed()) {
                return false;
            }
            if (ownerPlayer != null && !ownerPlayer.canHarmPlayer(targetPlayer)) {
                return false;
            }
        }

        if (e instanceof net.minecraft.world.entity.TamableAnimal tamable) {
            if (ownerPlayer != null && tamable.isOwnedBy(ownerPlayer)) {
                return false;
            }
            if (ownerId != null && ownerId.equals(tamable.getOwnerUUID())) {
                return false;
            }
        }
        if (e instanceof net.minecraft.world.entity.OwnableEntity ownable) {
            if (ownerId != null && ownerId.equals(ownable.getOwnerUUID())) {
                return false;
            }
        }
        if (ownerId != null && isOwnedTouhouMaid(e, ownerId)) {
            return false;
        }
        return true;
    }

    /** 软联动判断目标是否为归属指定 owner 的车万女仆（仅用类名/反射/NBT，零硬依赖）。 */
    private static boolean isOwnedTouhouMaid(LivingEntity target, UUID ownerId) {
        if (!TouhouLittleMaidCompat.isMaid(target)) {
            return false;
        }
        if (target instanceof net.minecraft.world.entity.OwnableEntity ownable) {
            UUID maidOwner = ownable.getOwnerUUID();
            if (maidOwner != null) {
                return ownerId.equals(maidOwner);
            }
        }
        try {
            java.lang.reflect.Method m = target.getClass().getMethod("getOwnerUUID");
            Object res = m.invoke(target);
            if (res instanceof UUID maidOwner) {
                return ownerId.equals(maidOwner);
            }
        } catch (ReflectiveOperationException ignored) {
            // 反射不可用时继续尝试 NBT 兜底
        }
        try {
            CompoundTag nbt = new CompoundTag();
            target.saveWithoutId(nbt);
            if (nbt.hasUUID("Owner")) {
                return ownerId.equals(nbt.getUUID("Owner"));
            }
            if (nbt.contains("OwnerUUID")) {
                return ownerId.toString().equalsIgnoreCase(nbt.getString("OwnerUUID"));
            }
        } catch (RuntimeException ignored) {
            // 兜底失败时按非同主处理
        }
        return false;
    }

    /**
     * 潜能冲刺：沿骑手朝向施加一次水平冲量（突破潜能时「再按主动键 → 消耗 5 方块值冲刺」的服务端执行）。
     *
     * @return 是否冲了（没骑手时 false）
     */
    public boolean dash(ServerPlayer rider) {
        if (rider == null || this.isRemoved()) {
            return false;
        }
        // ★ 非青春少女无冲刺：直接拒绝（不递增 DATA_DASH_SEQ，客户端也就不会有冲量）。
        //   青春少女骑 full 或 lite 均可冲。
        if (!this.isYouthRider()) {
            return false;
        }
        // ★ 客户端权威：冲量必须在客户端施加（服务端不跑物理）。这里只把请求序号 +1 同步给客户端，
        //   客户端 physicsTickClient 检测到序号变化就用本地实时速度施加冲量（零延迟手感）。
        this.entityData.set(DATA_DASH_SEQ, this.entityData.get(DATA_DASH_SEQ) + 1);
        if (this.level() instanceof ServerLevel level) {
            level.sendParticles(ParticleTypes.CLOUD, this.getX(), this.getY() + 0.5D, this.getZ(),
                    12, 0.3D, 0.2D, 0.3D, 0.1D);
        }
        return true;
    }

    /** 结束坐骑：先让全部乘客下马，按 UUID 比对清理骑手 NBT（防旧车误删新车），再 discard 并同步技能环与方块值上限。 */
    public void dismiss() {
        if (this.isRemoved()) {
            return;
        }
        ServerPlayer owner = this.findOnlineOwner();
        // ① 先拷贝列表并逐个让全部乘客下马，避免遍历期间修改 passengers 触发并发修改异常。
        for (Entity passenger : new java.util.ArrayList<>(this.getPassengers())) {
            passenger.stopRiding();
        }
        // ② 仅当持久化 KEY_MOUNT_UUID 与本坐骑 UUID 匹配时才清理，防止旧车销毁误删新车 NBT。
        if (owner != null) {
            String key = com.besson.dice_game.data.role.YouthGirlSkillAdapter.KEY_MOUNT_UUID;
            String savedUuid = owner.getPersistentData().getString(key);
            if (this.getUUID().toString().equals(savedUuid)) {
                owner.getPersistentData().remove(key);
            }
        }
        // ③ 移除本实体，再通知技能环与方块值上限刷新。
        this.discard();
        if (owner != null) {
            com.besson.dice_game.combat.RoleSkills.push(owner);
            com.besson.dice_game.chip.layer.ChipLayerSync.push(owner);
        }
    }

    // ------------------------------------------------------------------
    // 同步字段 + 存档
    // ------------------------------------------------------------------

    public Optional<UUID> getOwnerUuid() {
        return this.entityData.get(DATA_OWNER);
    }

    public void setOwnerUuid(UUID uuid) {
        this.entityData.set(DATA_OWNER, Optional.ofNullable(uuid));
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        this.getOwnerUuid().ifPresent(u -> tag.putUUID("Owner", u));
        tag.putInt("Age", this.age);
        tag.putInt("LifetimeTicks", this.lifetimeTicks);
        tag.putBoolean("Lite", this.isLite());
        tag.putInt("DropGraceTicks", this.dropGraceTicks);
        tag.putBoolean("YouthRider", this.isYouthRider());
        tag.putBoolean("YouthPotential", this.hasYouthPotential());
        tag.putFloat("WheelAngle", this.entityData.get(DATA_WHEEL_ANGLE));
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.hasUUID("Owner")) {
            this.setOwnerUuid(tag.getUUID("Owner"));
        }
        this.age = Math.max(0, tag.getInt("Age"));
        boolean lite = tag.getBoolean("Lite");
        this.setLite(lite);
        if (tag.contains("LifetimeTicks")) {
            this.lifetimeTicks = Math.max(1, tag.getInt("LifetimeTicks"));
        } else {
            this.lifetimeTicks = lite ? LITE_LIFETIME : MAX_LIFETIME;
        }
        this.dropGraceTicks = Math.max(0, tag.getInt("DropGraceTicks"));
        if (tag.contains("YouthRider")) {
            this.entityData.set(DATA_YOUTH_RIDER, tag.getBoolean("YouthRider"));
        }
        if (tag.contains("YouthPotential")) {
            this.entityData.set(DATA_YOUTH_POTENTIAL, tag.getBoolean("YouthPotential"));
        }
        this.entityData.set(DATA_WHEEL_ANGLE, tag.getFloat("WheelAngle"));
        this.resetServerMotionTracking();
        this.skipCollisionThisTick = false;
    }

    @Override
    public boolean shouldRenderAtSqrDistance(double distSqr) {
        return distSqr < 256.0D * 256.0D;
    }

    @Override
    public boolean isPickable() {
        // ★ 2026-11-19：改为 true —— 否则玩家右键「选不中」坐骑，interact() 不会被调用，
        //   下马后无法右键重新骑上。坐骑 isInvulnerableTo 恒 true（无敌），左键打它也不掉血，
        //   所以「可选中」只是让右键交互/骑乘生效，不会变成可被攻击的战斗目标。
        return true;
    }

    /** 载具常规免伤，但放行 {@code BYPASSES_INVULNERABILITY}（如 {@code /kill}、虚空）。 */
    @Override
    public boolean isInvulnerableTo(net.minecraft.world.damagesource.DamageSource source) {
        if (source != null && source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            return false;
        }
        return true;
    }

    // ==================================================================
    // ★ 2026-11-20 转 LivingEntity 的适配覆盖（保留本车自写物理 + 常规免伤）
    // ==================================================================

    /**
     * ★ 保留本车自写物理：{@code LivingEntity} 每 tick（{@code aiStep}→）会调 {@code travel} 按
     * 属性移速 / 输入重算位移。本车速度完全由自写物理 {@code setDeltaMovement} + {@code move(SELF)}
     * 驱动（见 {@link #physicsTickClient} / {@link #coastTickServer}），因此把 {@code travel} 盖成
     * <b>空实现，不调 {@code super.travel}</b>，避免 LivingEntity 默认移动把本车位移清掉或叠加。
     */
    @Override
    public void travel(net.minecraft.world.phys.Vec3 movement) {
        // 空实现：不调用 super.travel。本车位移全走自写物理。
    }

    /**
     * ★ 常规免伤，但放行 {@code BYPASSES_INVULNERABILITY}（{@code /kill}、虚空等）走 {@link #dismiss()} 干净销毁。
     */
    @Override
    public boolean hurt(net.minecraft.world.damagesource.DamageSource source, float amount) {
        if (source != null && source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            if (!this.level().isClientSide()) {
                this.dismiss();
            } else {
                this.discard();
            }
            return true;
        }
        return false;
    }

    /** ★ 响应 {@code /kill} 指令：走 {@link #dismiss()} 干净让乘客下马并清理车主状态。 */
    @Override
    public void kill() {
        if (!this.level().isClientSide()) {
            this.dismiss();
        } else {
            this.discard();
        }
    }

    /** ★ 跌落虚空兜底销毁：防止坐骑在虚空中无限下坠不消失。 */
    @Override
    protected void onBelowWorld() {
        if (!this.level().isClientSide()) {
            this.dismiss();
        } else {
            this.discard();
        }
    }

    /** ★ 载具免疫火焰/岩浆灼烧与着火视觉。 */
    @Override
    public boolean fireImmune() {
        return true;
    }

    /** ★ 常规无敌标记（{@code /kill} 与虚空已由 {@link #isInvulnerableTo} / {@link #kill} / {@link #onBelowWorld} 放行）。 */
    @Override
    public boolean isInvulnerable() {
        return true;
    }

    /**
     * ★ 2026-11-20：禁止摩托作为「乘客」被任何载具（船/矿车/其它）骑载。
     *
     * <p>改 {@code extends LivingEntity} 后本车也是 LivingEntity，原版 {@code startRiding} 默认
     * 允许 LivingEntity 当乘客 → 摩托会骑上船/矿车（两套物理打架）。这里 {@link #canRide(Entity)}
     * 恒 false，令 {@code startRiding} 拒绝：摩托只能载别人，不能被载。</p>
     */
    @Override
    protected boolean canRide(net.minecraft.world.entity.Entity vehicle) {
        return false;
    }

    /** 下车候选落点与对应姿态（避免在探寻过程中提前修改乘客姿态）。 */
    private record DismountSpot(Vec3 pos, net.minecraft.world.entity.Pose pose) {
    }

    /**
     * ★ 安全下车落点（防卡墙/穿墙）：
     * <ol>
     *   <li>优先在非主手侧、其次主手侧，沿车侧由近到远步进探测，遇实心碰撞阻挡立即截断，禁止跨墙落地；</li>
     *   <li>若贴墙/窄矿道无法拉开全距离，再尝试同侧更贴近车体的可达落点；</li>
     *   <li>两侧寻点均失败时，优先回退到乘客当前安全位置或 {@code this.position()}（校验碰撞），
     *       严禁无视方块碰撞强行外推 1.75 格塞进实心墙。</li>
     * </ol>
     */
    @Override
    public net.minecraft.world.phys.Vec3 getDismountLocationForPassenger(LivingEntity passenger) {
        boolean right = passenger.getMainArm() == net.minecraft.world.entity.HumanoidArm.RIGHT;
        float otherSide = this.getYRot() + (right ? -90.0F : 90.0F);
        float mainSide = this.getYRot() + (right ? 90.0F : -90.0F);

        // 第一轮：优先落车外侧（拉开安全距离）
        DismountSpot spot = dismountAtAngle(otherSide, passenger, true);
        if (spot == null) {
            spot = dismountAtAngle(mainSide, passenger, true);
        }
        // 第二轮：窄道/贴墙时允许更贴近车侧（仍严格校验路径无实心阻挡）
        if (spot == null) {
            spot = dismountAtAngle(otherSide, passenger, false);
        }
        if (spot == null) {
            spot = dismountAtAngle(mainSide, passenger, false);
        }
        if (spot != null) {
            passenger.setPose(spot.pose());
            return spot.pos();
        }
        // 兜底：优先回退乘客当前位置或车体位置（校验站立/下蹲碰撞），禁止盲目外推塞进墙内。
        DismountSpot fallback = findSafeFallbackSpot(passenger);
        if (fallback != null) {
            passenger.setPose(fallback.pose());
            return fallback.pos();
        }
        return this.position();
    }

    /** 沿车头朝向 ±90° 的车侧由近到远探测可达落点，最远外推 {@link #DISM_EXTRA} 格；遇实心墙立即截断。 */
    private DismountSpot dismountAtAngle(float yaw, LivingEntity passenger, boolean requireClearOfBike) {
        Vec3 escape = net.minecraft.world.entity.Entity.getCollisionHorizontalEscapeVector(
                (double) this.getBbWidth(), (double) passenger.getBbWidth(), yaw);
        double baseLen = Math.sqrt(escape.x * escape.x + escape.z * escape.z);
        double ux;
        double uz;
        if (baseLen < 1.0E-4D) {
            double rad = Math.toRadians(yaw);
            ux = -Math.sin(rad);
            uz = Math.cos(rad);
            baseLen = Math.max(0.5D, (this.getBbWidth() + passenger.getBbWidth()) * 0.5D);
        } else {
            ux = escape.x / baseLen;
            uz = escape.z / baseLen;
        }
        double maxDist = baseLen + DISM_EXTRA;
        double minDist = requireClearOfBike ? Math.min(baseLen, 0.75D) : 0.25D;
        double baseY = this.getBoundingBox().minY;
        final double step = 0.25D;

        DismountSpot best = null;
        for (double d = step; d <= maxDist + 1.0E-6D; d += step) {
            double probeDist = Math.min(d, maxDist);
            // 沿下车方向近到远射线检测：若上下两层均在到达前撞上实心方块，立即截断，禁止跨墙落地。
            if (isHorizontalRayWallBlocked(passenger, ux, uz, baseY, probeDist)) {
                break;
            }
            if (probeDist >= minDist - 1.0E-4D) {
                DismountSpot cand = dismountInDirection(new Vec3(ux * probeDist, 0.0D, uz * probeDist), passenger);
                if (cand != null) {
                    best = cand;
                }
            }
            if (probeDist >= maxDist - 1.0E-6D) {
                break;
            }
        }
        return best;
    }

    /** 沿逃逸方向逐 pose 寻找可站立且路径无阻挡的落脚点。 */
    private DismountSpot dismountInDirection(Vec3 dir, LivingEntity passenger) {
        double dx = this.getX() + dir.x;
        double baseY = this.getBoundingBox().minY;
        double dz = this.getZ() + dir.z;
        net.minecraft.core.BlockPos.MutableBlockPos pos = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (net.minecraft.world.entity.Pose pose : passenger.getDismountPoses()) {
            pos.set(dx, baseY, dz);
            double maxY = this.getBoundingBox().maxY + 0.75D;
            do {
                double floor = this.level().getBlockFloorHeight(pos);
                if ((double) pos.getY() + floor > maxY) {
                    break;
                }
                if (net.minecraft.world.entity.vehicle.DismountHelper.isBlockFloorValid(floor)) {
                    AABB aabb = passenger.getLocalBoundsForPose(pose);
                    Vec3 cand = new Vec3(dx, (double) pos.getY() + floor, dz);
                    if (net.minecraft.world.entity.vehicle.DismountHelper.canDismountTo(this.level(), passenger, aabb.move(cand))
                            && hasClearDismountPath(passenger, aabb, baseY, cand)) {
                        return new DismountSpot(cand, pose);
                    }
                }
                pos.move(net.minecraft.core.Direction.UP);
            } while (pos.getY() < maxY);
        }
        return null;
    }

    /** 检查从车体位置到目标下车点之间是否存在完整无阻挡路径（防跨 1 格实心墙/薄墙穿墙）。 */
    private boolean hasClearDismountPath(LivingEntity passenger, AABB localBounds, double baseY, Vec3 dest) {
        double startY = Math.max(baseY, dest.y);
        if (dest.y > baseY + 0.05D) {
            double rise = dest.y - baseY;
            AABB startBox = localBounds.move(this.getX(), baseY, this.getZ());
            Vec3 up = net.minecraft.world.entity.Entity.collideBoundingBox(
                    passenger, new Vec3(0.0D, rise, 0.0D), startBox, this.level(), java.util.Collections.emptyList());
            if (up.y < rise - 0.05D) {
                return false;
            }
        }
        double dx = dest.x - this.getX();
        double dz = dest.z - this.getZ();
        double wantH = Math.sqrt(dx * dx + dz * dz);
        if (wantH > 1.0E-4D) {
            AABB horizStart = localBounds.move(this.getX(), startY, this.getZ());
            Vec3 moved = net.minecraft.world.entity.Entity.collideBoundingBox(
                    passenger, new Vec3(dx, 0.0D, dz), horizStart, this.level(), java.util.Collections.emptyList());
            if (moved.horizontalDistance() < wantH - 0.05D) {
                return false;
            }
            double rayY = startY + Math.min(0.5D, Math.max(0.2D, localBounds.getYsize() * 0.4D));
            if (isColliderBlockedBetween(
                    new Vec3(this.getX(), rayY, this.getZ()),
                    new Vec3(dest.x, rayY, dest.z),
                    passenger)) {
                return false;
            }
        }
        return true;
    }

    /** 探测车体水平方向上下两层是否均已撞上实心墙体（单格台阶只挡下层不挡上层，不误截断）。 */
    private boolean isHorizontalRayWallBlocked(LivingEntity passenger, double ux, double uz, double baseY, double dist) {
        double lowerY = baseY + 0.5D;
        double upperY = baseY + 1.35D;
        boolean lowerHit = isColliderBlockedBetween(
                new Vec3(this.getX(), lowerY, this.getZ()),
                new Vec3(this.getX() + ux * dist, lowerY, this.getZ() + uz * dist),
                passenger);
        boolean upperHit = isColliderBlockedBetween(
                new Vec3(this.getX(), upperY, this.getZ()),
                new Vec3(this.getX() + ux * dist, upperY, this.getZ() + uz * dist),
                passenger);
        return lowerHit && upperHit;
    }

    /** 检查两点连线之间是否被方块碰撞箱（COLLIDER）阻挡。 */
    private boolean isColliderBlockedBetween(Vec3 from, Vec3 to, LivingEntity passenger) {
        net.minecraft.world.phys.BlockHitResult hit = this.level().clip(
                new net.minecraft.world.level.ClipContext(
                        from, to,
                        net.minecraft.world.level.ClipContext.Block.COLLIDER,
                        net.minecraft.world.level.ClipContext.Fluid.NONE,
                        passenger));
        return hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS;
    }

    /** 两侧寻点均失败时的安全兜底：依次校验乘客当前位置、车体位置、车顶位置的无碰撞落点。 */
    private DismountSpot findSafeFallbackSpot(LivingEntity passenger) {
        Vec3[] candidates = new Vec3[] {
                passenger.position(),
                this.position(),
                new Vec3(this.getX(), this.getBoundingBox().maxY, this.getZ())
        };
        for (Vec3 cand : candidates) {
            if (!Double.isFinite(cand.x) || !Double.isFinite(cand.y) || !Double.isFinite(cand.z)) {
                continue;
            }
            for (net.minecraft.world.entity.Pose pose : passenger.getDismountPoses()) {
                AABB box = passenger.getLocalBoundsForPose(pose).move(cand);
                if (this.level().noCollision(passenger, box)) {
                    return new DismountSpot(cand, pose);
                }
            }
        }
        return null;
    }

    /** ★ 不被击退：属性 {@code KNOCKBACK_RESISTANCE=1.0} 已是主手段，这里空实现双保险（不改位移/不动机动）。 */
    @Override
    public void knockback(double strength, double x, double z) {
        // 空实现：不施加击退位移与速度。
    }

    /** ★ 免摔：载具不该摔伤，直接返回 false（不结算摔落伤害）。 */
    @Override
    public boolean causeFallDamage(float fallDistance, float multiplier, net.minecraft.world.damagesource.DamageSource source) {
        return false;
    }

    /**
     * ★ LivingEntity 抽象方法 {@code getMainArm}：载具没有手臂，返回 {@code RIGHT}（占位，不影响任何逻辑）。
     * 本车永不攻击 / 不渲染手部动作，该值不被使用，仅为满足抽象方法。
     */
    @Override
    public net.minecraft.world.entity.HumanoidArm getMainArm() {
        return net.minecraft.world.entity.HumanoidArm.RIGHT;
    }

    // ---- 以下为 LivingEntity 抽象/装备槽方法的最小实现（载具没有装备栏，全部空转，不影响功能）----

    /** 载具无装备槽：读槽恒空。 */
    @Override
    public net.minecraft.world.item.ItemStack getItemBySlot(net.minecraft.world.entity.EquipmentSlot slot) {
        return net.minecraft.world.item.ItemStack.EMPTY;
    }

    /** 载具无装备槽：写入槽忽略。 */
    @Override
    public void setItemSlot(net.minecraft.world.entity.EquipmentSlot slot, net.minecraft.world.item.ItemStack stack) {
        // 空实现：载具不持有任何装备。
    }

    /** 载具无护甲栏：返回空列表。 */
    @Override
    public Iterable<net.minecraft.world.item.ItemStack> getArmorSlots() {
        return java.util.Collections.emptyList();
    }

    /**
     * ★ 免摔：{@code LivingEntity#checkFallDamage} 会累加下落距离 / 写落地粒子 / 触发摔落。
     * 本车竖直运动由自写物理管（落地归零），盖成空实现避免 LivingEntity 额外摔落逻辑干扰。
     * 注意：我们仍<b>照旧调用 {@code super.tick()}（LivingEntity.tick → Entity.tick → baseTick）</b>，
     * 落地判定用 {@code onGround()}（原版 move 后更新）即可，不依赖此处。
     */
    @Override
    protected void checkFallDamage(double y, boolean onGround, net.minecraft.world.level.block.state.BlockState state, net.minecraft.core.BlockPos pos) {
        // 空实现：不累加下落距离、不结算摔落。载具不需要。
    }

    private static String uuidStr(Optional<UUID> u) {
        return u == null || u.isEmpty() ? "null" : u.get().toString();
    }

    // ==================================================================
    // ★ 判定归属速查（谁判定 / 在哪判定）
    // ==================================================================
    //
    //  ① 跳跃（按住空格 + (在地面 || 落地宽限>0) + vy<=0 → vy = JUMP_MOMENTUM）
    //     → 判定方：驾驶者客户端本地。位置：physicsTickClient() 里（integrateMotion 之后、move 之前）。
    //     依据：options.keyJump.isDown() 按住 + onGround()/groundGraceTicks 落地宽限 + dm.y<=0 防二段跳（语义 B）。
    //
    //  ② 速度减伤（乘算受伤值）
    //     → 判定方：服务端事件。位置：data/role/MountSpeedDamageShield 的 LivingDamageEvent.Pre。
    //     依据：受害者是玩家 && getVehicle() instanceof YouthMountEntity → 读 mount.getSpeed()（DATA_SPEED 同步字段）。
    //     排除：dice_game:arena（不影响决斗）、GENERIC_KILL / OUT_OF_WORLD（/kill、虚空）。
    //
    //  —— ① 纯客户端（手感），② 在服务端（同步/权威）。互不覆盖。
}
