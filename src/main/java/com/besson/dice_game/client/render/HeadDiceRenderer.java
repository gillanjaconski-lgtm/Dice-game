package com.besson.dice_game.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.SkullModel;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.SkullBlockRenderer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.block.SkullBlock;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;

/** 使用原版玩家头模型及其帽层渲染头骰。仅在客户端接线。 */
public final class HeadDiceRenderer extends BlockEntityWithoutLevelRenderer implements IClientItemExtensions {

    private final EntityModelSet modelSet;
    private SkullModel playerHead;

    public HeadDiceRenderer(BlockEntityRenderDispatcher blockEntityRenderDispatcher, EntityModelSet modelSet) {
        super(blockEntityRenderDispatcher, modelSet);
        this.modelSet = modelSet;
    }

    @Override
    public BlockEntityWithoutLevelRenderer getCustomRenderer() {
        return this;
    }

    @Override
    public void renderByItem(ItemStack stack, ItemDisplayContext context, PoseStack poses,
                             MultiBufferSource buffers, int packedLight, int packedOverlay) {
        if (playerHead == null) {
            // PLAYER_HEAD 烘焙结果含基础头部和皮肤的第二层 hat。
            playerHead = new SkullModel(modelSet.bakeLayer(ModelLayers.PLAYER_HEAD));
        }

        ResolvableProfile profile = stack.get(DataComponents.PROFILE);
        var renderType = SkullBlockRenderer.getRenderType(SkullBlock.Types.PLAYER, profile);
        if (isInHand(context)) {
            poses.pushPose();
            // SkullBlockRenderer 以底部 y=0 绘制 8x8x8 头部（y∈[0, 0.5]），
            // 手持时上移 0.25 格使其体心对齐 (0.5, 0.5, 0.5)，与 dice.json（from [4,4,4] to [12,12,12]）完全重合。
            poses.translate(0.0F, 0.25F, 0.0F);
            SkullBlockRenderer.renderSkull(null, 180.0F, 0.0F, poses, buffers, packedLight, playerHead, renderType);
            poses.popPose();
        } else {
            SkullBlockRenderer.renderSkull(null, 180.0F, 0.0F, poses, buffers, packedLight, playerHead, renderType);
        }
    }

    private static boolean isInHand(ItemDisplayContext context) {
        return context == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND
                || context == ItemDisplayContext.FIRST_PERSON_LEFT_HAND
                || context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                || context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
    }

    @Override
    public void onResourceManagerReload(ResourceManager resourceManager) {
        playerHead = null;
    }
}
