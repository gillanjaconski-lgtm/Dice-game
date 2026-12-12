package com.besson.dice_game.client.render;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.client.dice.DiceRollAnimation;
import com.besson.dice_game.client.skill.SkillHud;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.FastColor;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.data.ModelData;

import java.util.ArrayList;
import java.util.List;

@EventBusSubscriber(modid = DiceGameMod.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class CardModelRendering {
    private static final CardExtension ATTACK_EXTREME = new CardExtension("attack_extreme", "golden_sword");
    private static final CardExtension TOME = new CardExtension("tome", "paper");
    private static HeadDiceRenderer headDiceRenderer;

    private CardModelRendering() {
    }

    @SubscribeEvent
    public static void onModifyBakingResult(ModelEvent.ModifyBakingResult event) {
        event.getModels().computeIfPresent(ATTACK_EXTREME.modelKey, (key, model) -> new CardModel(model));
        event.getModels().computeIfPresent(TOME.modelKey, (key, model) -> new CardModel(model));
    }

    @SubscribeEvent
    public static void onRegisterClientExtensions(RegisterClientExtensionsEvent event) {
        event.registerItem(ATTACK_EXTREME, DiceGameMod.cardItem("attack_extreme").get());
        event.registerItem(TOME, DiceGameMod.cardItem("tome").get());
        event.registerItem(new IClientItemExtensions() {
            @Override
            public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                if (headDiceRenderer == null) {
                    Minecraft minecraft = Minecraft.getInstance();
                    headDiceRenderer = new HeadDiceRenderer(minecraft.getBlockEntityRenderDispatcher(),
                            minecraft.getEntityModels());
                }
                return headDiceRenderer;
            }
        }, DiceGameMod.HEAD_DICE.get());
    }

    @SubscribeEvent
    public static void onRegisterItemColors(RegisterColorHandlersEvent.Item event) {
        event.register((stack, tintIndex) -> (tintIndex == 0 || tintIndex == 1)
                ? FastColor.ARGB32.opaque(((SpawnEggItem) Items.SKELETON_SPAWN_EGG).getColor(tintIndex)) : -1,
                DiceGameMod.RACCOON_EGG.get());
        for (String cardId : new String[] { "splash_strength", "charge" }) {
            var card = DiceGameMod.cardItem(cardId);
            if (card != null) {
                event.register((stack, tintIndex) -> tintIndex == 0
                        ? FastColor.ARGB32.opaque(MobEffects.DAMAGE_BOOST.value().getColor()) : -1,
                        card.get());
            }
        }
    }

    @SubscribeEvent
    public static void onRegisterClientReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) manager -> {
            ATTACK_EXTREME.cachedModel = null;
            TOME.cachedModel = null;
            headDiceRenderer = null;
            DiceRollAnimation.clearHeadModelCache();
            SkillHud.clearRoleIconCache();
        });
    }

    private static final class CardModel extends BakedModelWrapper<BakedModel> {
        private CardModel(BakedModel originalModel) {
            super(originalModel);
        }

        @Override
        public boolean isCustomRenderer() {
            return true;
        }

        @Override
        public BakedModel applyTransform(ItemDisplayContext context, PoseStack pose, boolean leftHand) {
            originalModel.applyTransform(context, pose, leftHand);
            return this;
        }

        private BakedModel original() {
            return originalModel;
        }
    }

    private static final class CardExtension implements IClientItemExtensions {
        private final ModelResourceLocation modelKey;
        private final ResourceLocation iconSprite;
        private BakedModel cachedModel;
        private CardRenderer renderer;

        private CardExtension(String item, String icon) {
            modelKey = new ModelResourceLocation(ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, item), "inventory");
            iconSprite = ResourceLocation.withDefaultNamespace("item/" + icon);
        }

        @Override
        public BlockEntityWithoutLevelRenderer getCustomRenderer() {
            if (renderer == null) {
                renderer = new CardRenderer(Minecraft.getInstance(), this);
            }
            return renderer;
        }

        private BakedModel getModel(Minecraft minecraft) {
            if (cachedModel == null) {
                BakedModel model = minecraft.getModelManager().getModel(modelKey);
                cachedModel = model instanceof CardModel wrapper ? wrapper.original() : model;
            }
            return cachedModel;
        }
    }

    private static final class CardRenderer extends BlockEntityWithoutLevelRenderer {
        private final Minecraft minecraft;
        private final CardExtension card;
        private final RandomSource random = RandomSource.create();

        private CardRenderer(Minecraft minecraft, CardExtension card) {
            super(minecraft.getBlockEntityRenderDispatcher(), minecraft.getEntityModels());
            this.minecraft = minecraft;
            this.card = card;
        }

        @Override
        public void renderByItem(ItemStack stack, ItemDisplayContext context, PoseStack pose,
                                 MultiBufferSource buffers, int light, int overlay) {
            // ItemRenderer 已应用 display 变换与 -0.5 平移。这两张卡和原版非方块物品一样走 direct consumer。
            ItemRenderer itemRenderer = minecraft.getItemRenderer();
            for (BakedModel pass : card.getModel(minecraft).getRenderPasses(stack, true)) {
                for (RenderType type : pass.getRenderTypes(stack, true)) {
                    VertexConsumer normal = buffers.getBuffer(type);
                    VertexConsumer foil = ItemRenderer.getFoilBufferDirect(buffers, type, true, true);
                    for (Direction side : Direction.values()) {
                        random.setSeed(42L);
                        renderQuads(itemRenderer, pass.getQuads(null, side, random, ModelData.EMPTY, type),
                                pose, stack, normal, foil, light, overlay);
                    }
                    random.setSeed(42L);
                    renderQuads(itemRenderer, pass.getQuads(null, null, random, ModelData.EMPTY, type),
                            pose, stack, normal, foil, light, overlay);
                }
            }
        }

        private void renderQuads(ItemRenderer itemRenderer, List<BakedQuad> quads, PoseStack pose, ItemStack stack,
                                 VertexConsumer normal, VertexConsumer foil, int light, int overlay) {
            if (quads.isEmpty()) {
                return;
            }
            List<BakedQuad> baseQuads = new ArrayList<>(quads.size());
            List<BakedQuad> iconQuads = new ArrayList<>(quads.size());
            for (BakedQuad quad : quads) {
                if (card.iconSprite.equals(quad.getSprite().contents().name())) {
                    iconQuads.add(quad);
                } else {
                    baseQuads.add(quad);
                }
            }
            itemRenderer.renderQuadList(pose, normal, baseQuads, stack, light, overlay);
            itemRenderer.renderQuadList(pose, foil, iconQuads, stack, light, overlay);
        }
    }
}
