package com.besson.dice_game.client.mob;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.mob.RaccoonThiefEntity;

import com.besson.dice_game.Config;
import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.resources.ResourceLocation;

public class RaccoonThiefRenderer extends MobRenderer<RaccoonThiefEntity, RaccoonThiefModel> {

    public static final ModelLayerLocation LAYER = new ModelLayerLocation(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "raccoon_thief"), "main");

    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "textures/entity/raccoon_thief.png");

    public RaccoonThiefRenderer(EntityRendererProvider.Context context) {
        super(context, new RaccoonThiefModel(context.bakeLayer(LAYER)), 0.35F);
    }

    @Override
    public ResourceLocation getTextureLocation(RaccoonThiefEntity entity) {
        return TEXTURE;
    }

    @Override
    public void render(RaccoonThiefEntity entity, float entityYaw, float partialTicks,
                       PoseStack poseStack, MultiBufferSource buffer, int packedLight) {
        poseStack.pushPose();
        if (Config.b(Config.RACCOON_GEO_FLIP_X, false)) {
            poseStack.scale(-1.0F, 1.0F, 1.0F);
        }
        if (Config.b(Config.RACCOON_GEO_FLIP_Z, false)) {
            poseStack.scale(1.0F, 1.0F, -1.0F);
        }
        if (Config.b(Config.RACCOON_GEO_FLIP_Y, false)) {
            poseStack.translate(0.0D, -1.5D, 0.0D);
            poseStack.scale(1.0F, -1.0F, 1.0F);
        }
        super.render(entity, entityYaw, partialTicks, poseStack, buffer, packedLight);
        poseStack.popPose();
    }
}
