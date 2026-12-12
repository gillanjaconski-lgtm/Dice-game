package com.besson.dice_game.entity;

/**
 * {@link YouthMountEntity} 的<b>转向倾斜 + 车轮角度</b>纯视觉 FX 工具类（2026-11-20 拆分，纯搬移）。
 *
 * <p>职责单一：只负责「转弯倾斜角（lean）」与「车轮滚动角度（wheel angle）」这两类纯视觉量的计算与
 * 同步字段读写，<b>不参与任何物理 / 座位 / 朝向 / 同步字段定义</b>。</p>
 *
 * <ul>
 *   <li>{@link #updateLean(YouthMountEntity)}：仅驾驶者客户端每 tick（物理之后）调用，算倾斜写 DATA_LEAN；</li>
 *   <li>{@link #advanceWheelAngle(YouthMountEntity, double)}：按水平速度累加车轮角度写 DATA_WHEEL_ANGLE；</li>
 *   <li>{@link #getWheelAngle(YouthMountEntity, float)} / {@link #getLean(YouthMountEntity, float)}：渲染读取。</li>
 * </ul>
 *
 * <p><b>搬移约束</b>：方法体逐字复制自原 {@link YouthMountEntity}，仅把隐式 {@code this.} 改为显式
 * {@code mount.}。所有常量（MAX_LEAN / STEER_COEF / WHEEL_* 等）仍留在 {@link YouthMountEntity}；
 * 跨 tick 状态 {@code prevVelocityYaw / currentLean / prevWheelAngle} 保留在实体并放宽为包级可见；
 * 同步字段读写走 {@link YouthMountEntity} 的包级访问器（{@code setLeanSync/getLeanSync/setWheelAngleSync/getWheelAngleSync}）。</p>
 */
final class YouthMountFx {

    private YouthMountFx() {
    }

    /**
     * ★ 转向倾斜计算（仅驾驶者客户端每 tick 调用，物理之后）。
     * <p>用速度矢量航向角 {@code atan2(vz, vx)} 的 tick 间差值度量转向幅度。
     * 取 {@code targetLean = +Δyaw×STEER_COEF×speedFactor}，clamp 到 ±MAX_LEAN，再指数平滑。</p>
     */
    static void updateLean(YouthMountEntity mount) {
        net.minecraft.world.phys.Vec3 dm = mount.getDeltaMovement();
        double hSpeed = Math.sqrt(dm.x * dm.x + dm.z * dm.z);

        float target = 0.0F;
        if (hSpeed >= YouthMountEntity.LEAN_MIN_SPEED) {
            double yawNow = Math.atan2(dm.z, dm.x);   // 速度航向（弧度）
            if (!Double.isNaN(mount.prevVelocityYaw)) {
                // 归一化 Δ 到 [-π, π]，避免 ±180° 环绕跳变引发闪抖。
                double dYaw = yawNow - mount.prevVelocityYaw;
                while (dYaw > Math.PI) dYaw -= Math.PI * 2.0D;
                while (dYaw < -Math.PI) dYaw += Math.PI * 2.0D;
                double dYawDeg = Math.toDegrees(dYaw);
                // 速度系数：满速才允许满倾，低速几乎不倾。
                float speedFactor = (float) Math.min(1.0D, hSpeed / YouthMountEntity.MAX_SPEED) * YouthMountEntity.LEAN_SPEED_FACTOR;
                speedFactor = net.minecraft.util.Mth.clamp(speedFactor, 0.0F, 1.0F);
                target = (float) (dYawDeg * YouthMountEntity.STEER_COEF * speedFactor);
                target = net.minecraft.util.Mth.clamp(target, -YouthMountEntity.MAX_LEAN, YouthMountEntity.MAX_LEAN);
            }
            mount.prevVelocityYaw = yawNow;
        } else {
            // 静止/极慢：不更新航向基准（防止停下来再走时因位置微抖产生假 Δ），lean 目标归零。
            mount.prevVelocityYaw = Double.NaN;
        }

        // 指数平滑逼近（防抖）。
        mount.currentLean = net.minecraft.util.Mth.lerp(YouthMountEntity.LEAN_SMOOTH, mount.currentLean, target);
        // 写同步字段，供两端渲染读取（其他玩家看到的坐骑也倾斜）。
        mount.setLeanSync(mount.currentLean);
    }

    /** 累加车轮角度（度），写入同步字段。转速 = 水平速度线性映射，上限 {@link YouthMountEntity#WHEEL_MAX_DEG_PER_TICK}。 */
    static void advanceWheelAngle(YouthMountEntity mount, double hSpeed) {
        if (hSpeed <= 0.001D) {
            return;   // 静止不转（初始转速 0）
        }
        double degPerTick = Math.min(hSpeed * YouthMountEntity.WHEEL_DEG_PER_SPEED, YouthMountEntity.WHEEL_MAX_DEG_PER_TICK);
        float prev = mount.getWheelAngleSync();
        mount.prevWheelAngle = prev;   // ★ 记录上一 tick 角度，供 partialTick 插值
        float angle = prev + (float) degPerTick;
        angle %= 360.0F;
        mount.setWheelAngleSync(angle);
    }

    /**
     * 渲染用：车轮角度（度）。用 partialTick 在「上一 tick」与「当前 tick」之间插值，
     * 使轮子转动达到渲染帧率平滑（否则整数 tick 更新 = 20fps，看起来一跳一跳）。
     */
    static float getWheelAngle(YouthMountEntity mount, float partialTick) {
        float cur = mount.getWheelAngleSync();
        // ★ 2026-11-20 修复「下马后轮子抽搐」：
        //   插值基准 prevWheelAngle 只在「本端会推进车轮角」时由 advanceWheelAngle 更新
        //   （驾驶者本地客户端 tick 的 L876 / 服务端 tick 的 L948、L970）。
        //   下马后没有驾驶者客户端 → 本端 prevWheelAngle 冻结在旧值，而服务端仍在把
        //   DATA_WHEEL_ANGLE 往前推并同步过来 → prev→cur 的差每帧被 partialTick 放大
        //   → 轮子在「旧值 / 新值」之间来回跳（= 抽搐）。
        //   判据：本端不推进（isControlledByLocalInstance()==false，即无人骑的客户端 / 旁观者）
        //   → 不做插值，直接返回同步值（20fps 阶梯，但绝不抽搐）。
        boolean locallyAdvanced = mount.isControlledByLocalInstance();
        float prev = mount.prevWheelAngle;
        // 处理 360° 环绕：取最短路径插值
        float diff = cur - prev;
        if (diff > 180.0F) diff -= 360.0F;
        if (diff < -180.0F) diff += 360.0F;
        // 兜底：即使本端在推进，diff 也不可能超过一 tick 的最大转角 WHEEL_MAX_DEG_PER_TICK；
        //   超出说明 prev 基准已失效（切端 / 长卡顿 / 刚上马），同样直接返回 cur，避免抽搐。
        if (!locallyAdvanced || Math.abs(diff) > YouthMountEntity.WHEEL_MAX_DEG_PER_TICK + 8.0F) {
            return cur % 360.0F;
        }
        float r = prev + diff * partialTick;
        return r % 360.0F;
    }

    /** 当前平滑倾斜角（度）。渲染器读取。<b>读同步字段</b>而非本地 currentLean，保证非权威端也拿到值。 */
    static float getLean(YouthMountEntity mount, float partialTick) {
        // partialTick 插值：用同步值本身即可（同步值已是驾驶者客户端平滑结果），此处线性不额外插值。
        return mount.getLeanSync();
    }
}
