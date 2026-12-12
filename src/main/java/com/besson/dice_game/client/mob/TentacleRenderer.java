package com.besson.dice_game.client.mob;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.mob.TentacleEntity;

import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.resources.ResourceLocation;

/**
 * 触手（role_27 召唤物）渲染器。
 *
 * <p>主体贴图 {@code textures/entity/tentacle.png}（128×128，盒式 UV）。</p>
 */
public class TentacleRenderer extends MobRenderer<TentacleEntity, TentacleModel> {

    public static final ModelLayerLocation LAYER = new ModelLayerLocation(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "tentacle"), "main");

    /** 触手贴图（128×128，盒式 UV）。 */
    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "textures/entity/tentacle.png");

    public TentacleRenderer(EntityRendererProvider.Context context) {
        super(context, new TentacleModel(context.bakeLayer(LAYER)), 0.4F);
    }

    @Override
    public ResourceLocation getTextureLocation(TentacleEntity entity) {
        return TEXTURE;
    }
}
