package com.besson.dice_game.client.particle;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.core.particles.SimpleParticleType;

/**
 * 绿色治疗 {@code +} 粒子 {@code dice_game:heal_plus}。
 */
public class HealPlusParticle extends TextureSheetParticle {

    protected HealPlusParticle(ClientLevel level, double x, double y, double z,
                               double vx, double vy, double vz) {
        super(level, x, y, z, vx, vy, vz);
        this.xd = vx * 0.25 + (level.random.nextDouble() - 0.5) * 0.025;
        this.yd = Math.max(0.038, vy) + level.random.nextDouble() * 0.028;
        this.zd = vz * 0.25 + (level.random.nextDouble() - 0.5) * 0.025;
        this.gravity = 0.0F;
        this.hasPhysics = false;
        this.quadSize = 0.13F + level.random.nextFloat() * 0.06F;
        this.lifetime = 20 + level.random.nextInt(12);
        this.alpha = 1.0F;
    }

    @Override
    public void tick() {
        super.tick();
        this.xd *= 0.92;
        this.zd *= 0.92;
        this.yd *= 0.97;
        float progress = (float) this.age / (float) Math.max(1, this.lifetime);
        if (progress > 0.55F) {
            this.alpha = Math.max(0.0F, 1.0F - (progress - 0.55F) / 0.45F);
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
        private final SpriteSet sprites;

        public Factory(SpriteSet sprites) {
            this.sprites = sprites;
        }

        @Override
        public Particle createParticle(SimpleParticleType type, ClientLevel level,
                                       double x, double y, double z,
                                       double vx, double vy, double vz) {
            HealPlusParticle p = new HealPlusParticle(level, x, y, z, vx, vy, vz);
            p.pickSprite(this.sprites);
            return p;
        }
    }
}
