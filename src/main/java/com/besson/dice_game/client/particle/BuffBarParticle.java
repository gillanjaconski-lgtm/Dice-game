package com.besson.dice_game.client.particle;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.core.particles.SimpleParticleType;

/**
 * 增益上浮竖条粒子 {@code dice_game:buff_bar}。
 *
 * <p>约定：通过 {@code vx, vy, vz} 传入 0~1 的 RGB 染色值（均 <= 0 时默认使用暖金色），
 * 粒子自身以缓慢平稳的速度竖直上浮并渐隐。</p>
 */
public class BuffBarParticle extends TextureSheetParticle {

    protected BuffBarParticle(ClientLevel level, double x, double y, double z,
                              double r, double g, double b) {
        super(level, x, y, z, 0.0, 0.0, 0.0);
        this.xd = (level.random.nextDouble() - 0.5) * 0.006;
        this.yd = 0.042 + level.random.nextDouble() * 0.022;
        this.zd = (level.random.nextDouble() - 0.5) * 0.006;
        this.gravity = 0.0F;
        this.hasPhysics = false;
        this.quadSize = 0.14F + level.random.nextFloat() * 0.05F;
        this.lifetime = 22 + level.random.nextInt(10);

        boolean hasColor = r > 0.001 || g > 0.001 || b > 0.001;
        this.rCol = hasColor ? clamp01((float) r) : 1.0F;
        this.gCol = hasColor ? clamp01((float) g) : 0.85F;
        this.bCol = hasColor ? clamp01((float) b) : 0.35F;
        this.alpha = 0.95F;
    }

    private static float clamp01(float v) {
        return Math.max(0.0F, Math.min(1.0F, v));
    }

    @Override
    public void tick() {
        super.tick();
        this.xd *= 0.96;
        this.zd *= 0.96;
        float progress = (float) this.age / (float) Math.max(1, this.lifetime);
        if (progress < 0.18F) {
            this.alpha = progress / 0.18F;
        } else {
            this.alpha = Math.max(0.0F, 1.0F - (progress - 0.18F) / 0.82F);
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
            BuffBarParticle p = new BuffBarParticle(level, x, y, z, vx, vy, vz);
            p.pickSprite(this.sprites);
            return p;
        }
    }
}
