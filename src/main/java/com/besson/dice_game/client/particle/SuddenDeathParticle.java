package com.besson.dice_game.client.particle;

import javax.annotation.Nullable;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/**
 * 猝死状态（{@code modification}）环绕旋转粒子 {@code dice_game:sudden_death}。
 *
 * <p>支持两种模式：</p>
 * <ul>
 *   <li>环绕模式（{@link #createOrbit}）：绑定目标实体，围绕目标水平平稳公转并带轻微呼吸浮动，不再向上飘走；</li>
 *   <li>普通模式（{@link Factory#createParticle}）：保留兼容外部 {@code level.addParticle} 调用。</li>
 * </ul>
 */
public class SuddenDeathParticle extends TextureSheetParticle {

    private final float spinSpeed;
    private final boolean orbitMode;
    private final int targetEntityId;
    private double orbitAngle;
    private final double orbitAngularSpeed;
    private final double orbitRadius;
    private final double yOffset;
    private final double bobPhase;

    protected SuddenDeathParticle(ClientLevel level, double x, double y, double z,
                                  double vx, double vy, double vz) {
        super(level, x, y, z, vx, vy, vz);
        this.xd = vx * 0.25 + (level.random.nextDouble() - 0.5) * 0.02;
        this.yd = 0.025 + level.random.nextDouble() * 0.022;
        this.zd = vz * 0.25 + (level.random.nextDouble() - 0.5) * 0.02;
        this.gravity = 0.0F;
        this.hasPhysics = false;
        this.quadSize = 0.15F + level.random.nextFloat() * 0.05F;
        this.lifetime = 26 + level.random.nextInt(14);
        this.spinSpeed = (level.random.nextFloat() - 0.5F) * 0.10F;
        this.alpha = 0.95F;
        this.orbitMode = false;
        this.targetEntityId = -1;
        this.orbitAngle = 0.0;
        this.orbitAngularSpeed = 0.0;
        this.orbitRadius = 0.0;
        this.yOffset = 0.0;
        this.bobPhase = 0.0;
    }

    private SuddenDeathParticle(ClientLevel level, LivingEntity target,
                                double startAngle, double radius, double yOffset) {
        super(level,
                target.getX() + Math.cos(startAngle) * radius,
                target.getY() + yOffset,
                target.getZ() + Math.sin(startAngle) * radius,
                0.0, 0.0, 0.0);
        this.xd = 0.0;
        this.yd = 0.0;
        this.zd = 0.0;
        this.gravity = 0.0F;
        this.hasPhysics = false;
        this.quadSize = 0.14F + level.random.nextFloat() * 0.04F;
        this.lifetime = 36 + level.random.nextInt(16);
        this.spinSpeed = (level.random.nextFloat() - 0.5F) * 0.04F;
        this.alpha = 0.0F;
        this.orbitMode = true;
        this.targetEntityId = target.getId();
        this.orbitAngle = startAngle;
        this.orbitAngularSpeed = 0.11 + level.random.nextDouble() * 0.04;
        this.orbitRadius = radius;
        this.yOffset = yOffset;
        this.bobPhase = level.random.nextDouble() * Math.PI * 2.0;
    }

    /**
     * 创建环绕指定实体水平旋转的猝死粒子（若粒子贴图集尚未就绪则返回 {@code null}）。
     */
    @Nullable
    public static SuddenDeathParticle createOrbit(ClientLevel level, LivingEntity target,
                                                  double startAngle, double radius, double yOffset) {
        SpriteSet sprites = Factory.cachedSprites;
        if (sprites == null || level == null || target == null) {
            return null;
        }
        SuddenDeathParticle p = new SuddenDeathParticle(level, target, startAngle, radius, yOffset);
        p.pickSprite(sprites);
        return p;
    }

    @Override
    public void tick() {
        if (!this.orbitMode) {
            super.tick();
            this.oRoll = this.roll;
            this.roll += this.spinSpeed;
            this.xd *= 0.95;
            this.zd *= 0.95;
            float progress = (float) this.age / (float) Math.max(1, this.lifetime);
            if (progress < 0.15F) {
                this.alpha = progress / 0.15F;
            } else if (progress > 0.65F) {
                this.alpha = Math.max(0.0F, 1.0F - (progress - 0.65F) / 0.35F);
            } else {
                this.alpha = 0.95F;
            }
            return;
        }

        this.xo = this.x;
        this.yo = this.y;
        this.zo = this.z;
        if (this.age++ >= this.lifetime) {
            this.remove();
            return;
        }
        this.oRoll = this.roll;
        this.roll += this.spinSpeed;

        Entity entity = this.level.getEntity(this.targetEntityId);
        if (!(entity instanceof LivingEntity living) || !living.isAlive() || living.isRemoved() || living.isInvisible()) {
            // 目标消失/死亡/隐身：原地平滑淡出
            this.alpha = Math.max(0.0F, this.alpha - 0.12F);
            if (this.alpha <= 0.01F) {
                this.remove();
            }
            return;
        }

        this.orbitAngle += this.orbitAngularSpeed;
        double bob = Math.sin(this.age * 0.16 + this.bobPhase) * 0.05;
        double nx = living.getX() + Math.cos(this.orbitAngle) * this.orbitRadius;
        double ny = living.getY() + this.yOffset + bob;
        double nz = living.getZ() + Math.sin(this.orbitAngle) * this.orbitRadius;
        this.setPos(nx, ny, nz);
        // 目标瞬移或大跨度传送时重置上一 tick 位置，防止插值拉丝
        double dx = nx - this.xo;
        double dy = ny - this.yo;
        double dz = nz - this.zo;
        if (dx * dx + dy * dy + dz * dz > 9.0) {
            this.xo = nx;
            this.yo = ny;
            this.zo = nz;
        }

        float progress = (float) this.age / (float) Math.max(1, this.lifetime);
        if (progress < 0.15F) {
            this.alpha = (progress / 0.15F) * 0.95F;
        } else if (progress > 0.72F) {
            this.alpha = Math.max(0.0F, (1.0F - (progress - 0.72F) / 0.28F) * 0.95F);
        } else {
            this.alpha = 0.95F;
        }
    }

    @Override
    public int getLightColor(float partialTick) {
        return 0x00F000F0;
    }

    @Override
    public ParticleRenderType getRenderType() {
        return ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;
    }

    public static class Factory implements ParticleProvider<SimpleParticleType> {
        private static SpriteSet cachedSprites;
        private final SpriteSet sprites;

        public Factory(SpriteSet sprites) {
            this.sprites = sprites;
            cachedSprites = sprites;
        }

        @Override
        public Particle createParticle(SimpleParticleType type, ClientLevel level,
                                       double x, double y, double z,
                                       double vx, double vy, double vz) {
            SuddenDeathParticle p = new SuddenDeathParticle(level, x, y, z, vx, vy, vz);
            p.pickSprite(this.sprites);
            return p;
        }
    }
}
