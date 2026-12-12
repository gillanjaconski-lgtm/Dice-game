package com.besson.dice_game.entity;

/**
 * {@link YouthMountEntity} 的<b>纯客户端视觉</b>粒子特效工具类（2026-11-20 拆分）。
 *
 * <p>职责单一：负责排气管火焰粒子的脉冲调度与生成，不参与任何物理 / 同步 / 座位 / 朝向逻辑。</p>
 *
 * <ul>
 *   <li><b>排气管火焰</b>：{@link #tickExhaustParticles(YouthMountEntity)} 脉冲调度 +
 *       {@link #spawnExhaustParticles(YouthMountEntity, boolean)}——读同步速度 {@code DATA_SPEED}。</li>
 * </ul>
 */
final class YouthMountParticles {

    private YouthMountParticles() {
    }

    /**
     * 排气管火焰脉冲调度（仅客户端）：读同步速度 {@code DATA_SPEED}。
     * <ul>
     *   <li>速度 ≥ {@link YouthMountEntity#EXHAUST_MIN_SPEED}(1.0) → 喷火焰（每 {@link YouthMountEntity#EXHAUST_PULSE_TICKS} tick 一波）；</li>
     *   <li>速度 &gt; {@link YouthMountEntity#EXHAUST_BLUE_SPEED}(1.2) → 改用原版蓝色火焰
     *       {@link net.minecraft.core.particles.ParticleTypes#SOUL_FIRE_FLAME}；</li>
     *   <li>速度 &lt; 1.0 → 计时归零，立即停止产生新粒子（已喷出的自然消散）。</li>
     * </ul>
     */
    static void tickExhaustParticles(YouthMountEntity mount) {
        float speed = mount.rawSyncSpeed();
        if (speed < YouthMountEntity.EXHAUST_MIN_SPEED) {
            mount.exhaustPulseTimer = 0;   // 减速立即停：条件不满足就不再有新粒子
            return;
        }
        if (++mount.exhaustPulseTimer >= YouthMountEntity.EXHAUST_PULSE_TICKS) {
            mount.exhaustPulseTimer = 0;
            spawnExhaustParticles(mount, speed > YouthMountEntity.EXHAUST_BLUE_SPEED);
        }
    }

    /**
     * 在排气管口喷一簇<b>原版</b>火焰粒子（会逸散到世界、自然消散）。只在客户端调用。
     *
     * <p><b>2026-11-20 回退</b>：这里重新用原版 {@code FLAME} / {@code SOUL_FIRE_FLAME}
     * （中间一度换成自定义贴图粒子，已随该方案整体删除）。
     * 蓝 / 橙靠<b>两个不同的 ParticleType</b> 区分（{@code addParticle} 只传坐标与速度，
     * 粒子构造参数传不进去）。</p>
     *
     * <p>位置 = 管口（{@link YouthMountEntity#EXHAUST_BACK_OFFSET} 后向 +
     * {@link YouthMountEntity#EXHAUST_RIGHT_OFFSET} 右向 + {@link YouthMountEntity#EXHAUST_Y_OFFSET} 抬高）；
     * 初速 = {@link YouthMountEntity#EXHAUST_SPEED_BACK} 后向 + 横向随机 + 轻微上飘。</p>
     *
     * <p><b>★ 2026-11-20 三次修复「粒子靠前，像提前算好位置」</b>：不是坐标常量错，而是
     * <b>tick 位置与渲染插值位置的时差</b>。渲染画车体用 {@code lerp(partialTick, xOld, getX())}
     * （起点→终点插值），而本方法在 tick 内 {@code move()} 之后取 {@code getX()}（已是终点），
     * 于是粒子恒比尾焰靠前 {@code (1-partialTick)·v} 格，平均 {@code v/2}。现改为
     * <b>取本 tick 中点</b>（{@code lerp(0.5, xOld, x)}、{@code rotLerp(0.5, yRotO, yRot)}），
     * 偏差在 0 两侧对称、无系统性靠前。详见方法内注释。</p>
     *
     * @param blue true = 原版蓝火 {@code SOUL_FIRE_FLAME}（速度 &gt; 1.2）；false = 原版橙火 {@code FLAME}
     */
    static void spawnExhaustParticles(YouthMountEntity mount, boolean blue) {
        // ★★ 2026-11-20 三次修复「粒子还是靠前，像提前算好位置」——根因是【tick 位置 vs 渲染位置】的时差。
        //
        //   原版渲染链路（LevelRenderer#renderEntity）画车体用的是插值位置：
        //       pos_render = lerp(partialTick, xOld, getX())        // xOld = 本 tick 起点
        //       yaw_render = lerp(partialTick, yRotO, getYRot())
        //   而本方法在 tick 里、move() 之后调用，读到的 getX() 是【本 tick 终点】。
        //   于是同一时刻：
        //       粒子 = 车体终点；尾焰 = 车体插值点（落后 (1-partialTick)·v）
        //   ⇒ 粒子恒比尾焰靠前 (1-partialTick)·v 格，永远偏前、平均值 = v/2。
        //   实测巡航 v=1.2 → 平均偏前 0.6 格 = 1.6 倍尾焰长度，正好是截图里「粒子跑到火苗前面」。
        //
        //   修法：粒子也按【本 tick 中点】(partialTick = 0.5) 取位置与朝向，即 lerp(0.5, xOld, x)。
        //   这样偏差变成 (0.5-partialTick)·v，在 0 两侧对称、平均 0，不再有系统性靠前。
        //   注意：这是纯视觉时序对齐，不改变任何物理/速度/位置推进逻辑。
        double rad = Math.toRadians(net.minecraft.util.Mth.rotLerp(0.5F, mount.yRotO, mount.getYRot()));
        double fwdX = -Math.sin(rad);   // 车头前向
        double fwdZ = Math.cos(rad);
        // ★ 2026-11-20 修复「左右反了」：右向取反（等价 EXHAUST_RIGHT_OFFSET 取负），把管口移到排气管所在的那一侧。
        double rightX = -Math.cos(rad);
        double rightZ = -Math.sin(rad);
        // 车体基准点：本 tick 中点（与渲染插值同口径），见上面时序说明。
        double baseX = net.minecraft.util.Mth.lerp(0.5D, mount.xOld, mount.getX());
        double baseY = net.minecraft.util.Mth.lerp(0.5D, mount.yOld, mount.getY());
        double baseZ = net.minecraft.util.Mth.lerp(0.5D, mount.zOld, mount.getZ());
        // 管口：后向退 + 右向偏 + 抬高
        // 后向额外加 EXHAUST_BACK_EXTRA_PARTICLE，与渲染器尾焰对齐 → 后向合计 0.95+0.425 = 1.375 格
        // = 尾焰立方体【体部中点】（根部 1.1875 + 长度 0.375/2），粒子从火苗中段冒出。
        double px = baseX - fwdX * (YouthMountEntity.EXHAUST_BACK_OFFSET + YouthMountEntity.EXHAUST_BACK_EXTRA_PARTICLE) + rightX * YouthMountEntity.EXHAUST_RIGHT_OFFSET;
        double pz = baseZ - fwdZ * (YouthMountEntity.EXHAUST_BACK_OFFSET + YouthMountEntity.EXHAUST_BACK_EXTRA_PARTICLE) + rightZ * YouthMountEntity.EXHAUST_RIGHT_OFFSET;
        // ★ 2026-11-20 修复「粒子 Y 还是低」：去掉原先固定的 +0.05 补偿，
        //   粒子世界高度 = EXHAUST_Y_OFFSET，与渲染器尾焰（FLAME_DY=0、FLAME_Y 也去掉了 +0.05）完全同高。
        double py = baseY + YouthMountEntity.EXHAUST_Y_OFFSET;
        // 原版粒子：>1.2 用灵魂蓝火，否则橙火
        net.minecraft.core.particles.SimpleParticleType type = blue
                ? net.minecraft.core.particles.ParticleTypes.SOUL_FIRE_FLAME
                : net.minecraft.core.particles.ParticleTypes.FLAME;
        for (int i = 0; i < YouthMountEntity.EXHAUST_PARTICLES_PER_PULSE; i++) {
            double ox = (mount.rng().nextDouble() - 0.5D) * 0.14D;
            double oy = (mount.rng().nextDouble() - 0.5D) * 0.10D;
            double oz = (mount.rng().nextDouble() - 0.5D) * 0.14D;
            // 初速沿用既有参数（EXHAUST_SPEED_*）：原版 FLAME 寿命/摩擦改不了，
            // 靠这个初速让粒子在 ~0.2s 内飞出去，形成短促一股尾焰。
            double lateralX = (mount.rng().nextDouble() - 0.5D) * YouthMountEntity.EXHAUST_SPEED_LATERAL;
            double lateralZ = (mount.rng().nextDouble() - 0.5D) * YouthMountEntity.EXHAUST_SPEED_LATERAL;
            mount.level().addParticle(type,
                    px + ox, py + oy, pz + oz,
                    -fwdX * YouthMountEntity.EXHAUST_SPEED_BACK + lateralX,
                    YouthMountEntity.EXHAUST_SPEED_UP,
                    -fwdZ * YouthMountEntity.EXHAUST_SPEED_BACK + lateralZ);
        }
    }
}
