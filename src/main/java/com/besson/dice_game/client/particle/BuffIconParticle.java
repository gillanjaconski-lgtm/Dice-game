package com.besson.dice_game.client.particle;

import javax.annotation.Nullable;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;

/**
 * 效果牌图标上浮粒子（用于王之力、狂暴等直接复用效果牌图标精灵的 Buff 特效）。
 *
 * <p>直接从 {@link InventoryMenu#BLOCK_ATLAS} 取对应效果牌的物品图标精灵，零额外贴图复制；
 * 运动轨迹与 {@link BuffBarParticle} 一致：环身缓慢上浮、微弱水平扰动、先快淡入后平滑淡出。</p>
 */
public class BuffIconParticle extends TextureSheetParticle {

    /** 王之力卡牌图标精灵路径 */
    public static final String SPRITE_KINGS_POWER = "item/card/icon/kings_power";
    /** 狂暴卡牌图标精灵路径 */
    public static final String SPRITE_RAGE = "item/card/icon/rage";
    /** 喷溅型力量药水（鼓舞）图标精灵路径 */
    public static final String SPRITE_INSPIRE = "item/card/icon/splash_strength";

    protected BuffIconParticle(ClientLevel level, double x, double y, double z, TextureAtlasSprite sprite) {
        super(level, x, y, z, 0.0, 0.0, 0.0);
        this.xd = (level.random.nextDouble() - 0.5) * 0.006;
        this.yd = 0.042 + level.random.nextDouble() * 0.022;
        this.zd = (level.random.nextDouble() - 0.5) * 0.006;
        this.gravity = 0.0F;
        this.hasPhysics = false;
        this.quadSize = 0.14F + level.random.nextFloat() * 0.04F;
        this.lifetime = 22 + level.random.nextInt(10);
        this.rCol = 1.0F;
        this.gCol = 1.0F;
        this.bCol = 1.0F;
        this.alpha = 0.0F;
        this.setSprite(sprite);
    }

    /**
     * 从方块/物品图集取出指定精灵并创建上浮图标粒子。
     */
    @Nullable
    public static BuffIconParticle create(ClientLevel level, double x, double y, double z, String spritePath) {
        if (level == null || spritePath == null || spritePath.isEmpty()) {
            return null;
        }
        TextureAtlasSprite sprite = Minecraft.getInstance()
                .getTextureAtlas(InventoryMenu.BLOCK_ATLAS)
                .apply(ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, spritePath));
        if (sprite == null) {
            return null;
        }
        return new BuffIconParticle(level, x, y, z, sprite);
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
        return ParticleRenderType.TERRAIN_SHEET;
    }
}
