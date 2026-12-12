package com.besson.dice_game.client.chip;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.affix.AffixRegistry;
import com.besson.dice_game.chip.ChipItem;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.registries.DeferredItem;

/**
 * 46 枚非方块筹码统一 BEWLR 渲染器（零复制调用原版物品 / 3D 方块 / 动态指南针时钟 / 盾牌箱子 / 局部附魔光）。
 *
 * <p>核心设计要点：</p>
 * <ul>
 *   <li>外层模型通过 {@link ChipBakedModel} 覆写 {@code isCustomRenderer() = true}，保留筹码底盘原有的
 *       {@code display} 变换与 {@code gui_light: "front"}；</li>
 *   <li>底盘直接调用未包装的 1.0 厚度 3D 轮廓 {@link BakedModel} 并使用非附魔光 buffer，确保底盘永不发光；</li>
 *   <li>内层物品固定在筹码本地 {@code [0,1]³} 空间以 {@link ItemDisplayContext#GUI} 绘制，杜绝双重相机变换；</li>
 *   <li>2D 物品双面凸出（{@code scaleZ = 1.08F}）；3D 方块 / 箱子 / 盾牌采用正反双面压扁浮雕
 *       （{@code z = 0.5 ± 0.105F, scaleZ = 0.12F}），既彻底避免底盘斜切穿模，又保证掉落物与 270° 刷出旋转时背面清晰可见；</li>
 *   <li>GUI 场景下绘制 3D 方块/箱子前 {@code endBatch()} 切换 {@link Lighting#setupFor3DItems()}，
 *       画完再 {@code endBatch()} 切回 {@link Lighting#setupForFlatItems()}。</li>
 * </ul>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ChipItemRenderer extends BlockEntityWithoutLevelRenderer {

    /** 2D 物品 Z 轴微拉厚：覆盖 7.46..8.54，避开底盘 7.5..8.5 共面闪烁 */
    private static final float ITEM_2D_SCALE_Z = 1.08F;

    /** 3D 浮雕 Z 压缩倍率（最大立方体半深 0.539 × 0.12 = 0.0647） */
    private static final float RELIEF_3D_SCALE_Z = 0.12F;

    /** 3D 浮雕正反面距筹码中心的 Z 偏移（0.03125 底盘半厚 + 0.065 浮雕半深 + 0.00875 余量） */
    private static final float RELIEF_3D_Z_OFFSET = 0.105F;

    /** 村庄英雄平面 quad 正反面 Z 坐标 */
    private static final float QUAD_FRONT_Z = 8.54F / 16.0F;
    private static final float QUAD_BACK_Z = 7.46F / 16.0F;

    private static final ThreadLocal<Boolean> IN_RENDER = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static final Map<String, BakedModel> BASE_MODEL_CACHE = new ConcurrentHashMap<>();
    private static final Map<ModelResourceLocation, BakedModel> STANDALONE_CACHE = new ConcurrentHashMap<>();

    private static volatile ChipItemRenderer instance;

    private final Minecraft minecraft;

    private ChipItemRenderer(Minecraft minecraft) {
        super(minecraft.getBlockEntityRenderDispatcher(), minecraft.getEntityModels());
        this.minecraft = minecraft;
    }

    private static ChipItemRenderer getOrCreate() {
        ChipItemRenderer current = instance;
        if (current == null) {
            current = new ChipItemRenderer(Minecraft.getInstance());
            instance = current;
        }
        return current;
    }

    // ==================================================================
    // NeoForge 客户端事件注册
    // ==================================================================

    @SubscribeEvent
    public static void onRegisterAdditionalModels(ModelEvent.RegisterAdditional event) {
        event.register(ChipVisualSpecs.MODEL_BOW_PULLING_2);
        event.register(ChipVisualSpecs.MODEL_DROPPER_VERTICAL);
        event.register(ChipVisualSpecs.MODEL_WUXING_FIRE);
        event.register(ChipVisualSpecs.MODEL_WUXING_WATER);
        event.register(ChipVisualSpecs.MODEL_WUXING_METAL);
        event.register(ChipVisualSpecs.MODEL_WUXING_WOOD);
        event.register(ChipVisualSpecs.MODEL_WUXING_EARTH);
    }

    @SubscribeEvent
    public static void onModifyBakingResult(ModelEvent.ModifyBakingResult event) {
        Map<ModelResourceLocation, BakedModel> models = event.getModels();
        for (String chipId : ChipVisualSpecs.allIds()) {
            ModelResourceLocation key = ModelResourceLocation.inventory(
                    ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "chip_" + chipId));
            models.computeIfPresent(key, (k, original) -> new ChipBakedModel(original));
        }
    }

    @SubscribeEvent
    public static void onRegisterClientExtensions(RegisterClientExtensionsEvent event) {
        IClientItemExtensions ext = new IClientItemExtensions() {
            @Override
            public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                return ChipItemRenderer.getOrCreate();
            }
        };
        for (Map.Entry<String, DeferredItem<Item>> entry : DiceGameMod.CHIPS.entrySet()) {
            if (ChipVisualSpecs.hasSpec(entry.getKey())) {
                event.registerItem(ext, entry.getValue().get());
            }
        }
    }

    @SubscribeEvent
    public static void onRegisterClientReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) ChipItemRenderer::clearCaches);
    }

    private static void clearCaches(ResourceManager manager) {
        BASE_MODEL_CACHE.clear();
        STANDALONE_CACHE.clear();
        ChipVisualSpecs.clearStackCaches();
        instance = null;
    }

    @Override
    public void onResourceManagerReload(ResourceManager resourceManager) {
        clearCaches(resourceManager);
    }

    // ==================================================================
    // 主渲染入口
    // ==================================================================

    @Override
    public void renderByItem(ItemStack stack, ItemDisplayContext context, PoseStack pose,
                             MultiBufferSource buffers, int light, int overlay) {
        if (!(stack.getItem() instanceof ChipItem chipItem)) {
            return;
        }
        if (Boolean.TRUE.equals(IN_RENDER.get())) {
            return;
        }
        String chipId = chipItem.def().id();
        ChipVisualSpecs.Spec spec = ChipVisualSpecs.get(chipId);
        if (spec == null) {
            return;
        }

        IN_RENDER.set(Boolean.TRUE);
        try {
            ItemRenderer itemRenderer = minecraft.getItemRenderer();
            String wuxingElement = AffixRegistry.wuxingElementOf(stack);
            ModelResourceLocation wuxingModelLoc = ChipVisualSpecs.wuxingBaseModel(wuxingElement);

            // 自定义图标筹码（方块系 7 枚 + Create 联动 2 枚）：
            //   未附加五行词条时直接渲染原静态 3D 模型（外观零变动）；
            //   附加五行词条后切换为动态五行底盘模型并叠加各自自定义图标双面 quad。
            if (spec.kind() == ChipVisualSpecs.Kind.CUSTOM_ICON) {
                if (wuxingModelLoc == null) {
                    BakedModel baseModel = resolveBaseModel(chipId);
                    if (baseModel != null) {
                        renderBaseModel(itemRenderer, baseModel, stack, pose, buffers, light, overlay);
                    }
                    return;
                }
                BakedModel wuxingBase = resolveStandalone(wuxingModelLoc);
                if (wuxingBase != null) {
                    renderBaseModel(itemRenderer, wuxingBase, stack, pose, buffers, light, overlay);
                }
                renderCustomIcon(spec, pose, buffers, light, overlay);
                return;
            }

            // 1) 先画 1.0 厚度 3D 轮廓筹码底盘（附加对应五行词条时自动切换为 40×40 动态五行底盘；永远不走附魔光 buffer）
            BakedModel baseModel = wuxingModelLoc != null
                    ? resolveStandalone(wuxingModelLoc)
                    : resolveBaseModel(chipId);
            if (baseModel != null) {
                renderBaseModel(itemRenderer, baseModel, stack, pose, buffers, light, overlay);
            }

            // 2) 再画贴合外缘的内层原版图标 / 3D 方块 / 动态物品
            switch (spec.kind()) {
                case ITEM_2D -> renderItem2D(itemRenderer, spec, stack, pose, buffers, light, overlay);
                case STANDALONE_2D -> renderStandalone2D(itemRenderer, spec, pose, buffers, light, overlay);
                case HERO_EFFECT -> renderHeroEffect(spec, pose, buffers, light, overlay);
                case BLOCK_3D, STANDALONE_BLOCK_3D, SHIELD_3D ->
                        renderRelief3D(itemRenderer, spec, context, pose, buffers, light, overlay);
                case THREE_DIRT ->
                        renderThreeDirt(itemRenderer, spec, context, pose, buffers, light, overlay);
                case CUSTOM_ICON -> {
                }
            }
        } finally {
            IN_RENDER.set(Boolean.FALSE);
        }
    }

    private BakedModel resolveBaseModel(String chipId) {
        return BASE_MODEL_CACHE.computeIfAbsent(chipId, id -> {
            ModelResourceLocation key = ModelResourceLocation.inventory(
                    ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "chip_" + id));
            BakedModel baked = minecraft.getModelManager().getModel(key);
            return baked instanceof ChipBakedModel wrapper ? wrapper.original() : baked;
        });
    }

    private BakedModel resolveStandalone(ModelResourceLocation loc) {
        return STANDALONE_CACHE.computeIfAbsent(loc, key -> minecraft.getModelManager().getModel(key));
    }

    private static void renderBaseModel(ItemRenderer itemRenderer, BakedModel baseModel, ItemStack stack,
                                        PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        for (BakedModel pass : baseModel.getRenderPasses(stack, true)) {
            for (RenderType rt : pass.getRenderTypes(stack, true)) {
                VertexConsumer vc = buffers.getBuffer(rt);
                itemRenderer.renderModelLists(pass, stack, light, overlay, pose, vc);
            }
        }
    }

    // ==================================================================
    // 2D 原版物品（含动态指南针/时钟、药水箭、可控附魔光）
    // ==================================================================

    private void renderItem2D(ItemRenderer itemRenderer, ChipVisualSpecs.Spec spec, ItemStack chipStack,
                              PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        ItemStack inner = spec.stack();
        if (inner.isEmpty()) {
            return;
        }
        BakedModel model;
        if (spec.dynamic()) {
            var entityRep = chipStack.getEntityRepresentation();
            inner.setEntityRepresentation(entityRep);
            try {
                LivingEntity holder = entityRep != null ? null : minecraft.player;
                model = itemRenderer.getModel(inner, minecraft.level, holder, 0);
            } finally {
                inner.setEntityRepresentation(null);
            }
        } else {
            model = itemRenderer.getModel(inner, minecraft.level, null, 0);
        }

        pose.pushPose();
        pose.translate(0.5F, 0.5F + spec.yOffset(), 0.5F);
        pose.last().pose().scale(spec.scaleXY(), spec.scaleXY(), ITEM_2D_SCALE_Z);
        itemRenderer.render(inner, ItemDisplayContext.GUI, false, pose, buffers, light, overlay, model);
        pose.popPose();
    }

    private void renderStandalone2D(ItemRenderer itemRenderer, ChipVisualSpecs.Spec spec,
                                    PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        ModelResourceLocation loc = spec.standaloneModel();
        if (loc == null) {
            return;
        }
        ItemStack inner = spec.stack();
        BakedModel model = resolveStandalone(loc);
        pose.pushPose();
        pose.translate(0.5F, 0.5F + spec.yOffset(), 0.5F);
        pose.last().pose().scale(spec.scaleXY(), spec.scaleXY(), ITEM_2D_SCALE_Z);
        itemRenderer.render(inner, ItemDisplayContext.GUI, false, pose, buffers, light, overlay, model);
        pose.popPose();
    }

    // ==================================================================
    // 原版状态效果「村庄英雄」（零复制读取 MobEffectTextureManager）
    // ==================================================================

    private void renderHeroEffect(ChipVisualSpecs.Spec spec, PoseStack pose,
                                  MultiBufferSource buffers, int light, int overlay) {
        TextureAtlasSprite sprite = minecraft.getMobEffectTextures().get(MobEffects.HERO_OF_THE_VILLAGE);
        renderSpriteDoubleSided(sprite, spec.scaleXY(), pose, buffers, light, overlay);
    }

    private void renderCustomIcon(ChipVisualSpecs.Spec spec, PoseStack pose,
                                  MultiBufferSource buffers, int light, int overlay) {
        ResourceLocation iconLoc = spec.customIconSprite();
        if (iconLoc == null) {
            return;
        }
        TextureAtlasSprite sprite = minecraft.getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(iconLoc);
        renderSpriteDoubleSided(sprite, spec.scaleXY(), pose, buffers, light, overlay);
    }

    private static void renderSpriteDoubleSided(TextureAtlasSprite sprite, float scaleXY, PoseStack pose,
                                                MultiBufferSource buffers, int light, int overlay) {
        VertexConsumer vc = buffers.getBuffer(RenderType.entityCutoutNoCull(sprite.atlasLocation()));
        PoseStack.Pose last = pose.last();

        float half = scaleXY * 0.5F;
        float x0 = 0.5F - half;
        float x1 = 0.5F + half;
        float y0 = 0.5F - half;
        float y1 = 0.5F + half;
        float u0 = sprite.getU0();
        float u1 = sprite.getU1();
        float v0 = sprite.getV0();
        float v1 = sprite.getV1();

        // 正面（+Z）
        vc.addVertex(last, x0, y0, QUAD_FRONT_Z).setColor(255, 255, 255, 255).setUv(u0, v1)
                .setOverlay(overlay).setLight(light).setNormal(last, 0.0F, 0.0F, 1.0F);
        vc.addVertex(last, x1, y0, QUAD_FRONT_Z).setColor(255, 255, 255, 255).setUv(u1, v1)
                .setOverlay(overlay).setLight(light).setNormal(last, 0.0F, 0.0F, 1.0F);
        vc.addVertex(last, x1, y1, QUAD_FRONT_Z).setColor(255, 255, 255, 255).setUv(u1, v0)
                .setOverlay(overlay).setLight(light).setNormal(last, 0.0F, 0.0F, 1.0F);
        vc.addVertex(last, x0, y1, QUAD_FRONT_Z).setColor(255, 255, 255, 255).setUv(u0, v0)
                .setOverlay(overlay).setLight(light).setNormal(last, 0.0F, 0.0F, 1.0F);

        // 背面（-Z，水平镜像保证从背面正向观看）
        vc.addVertex(last, x1, y0, QUAD_BACK_Z).setColor(255, 255, 255, 255).setUv(u0, v1)
                .setOverlay(overlay).setLight(light).setNormal(last, 0.0F, 0.0F, -1.0F);
        vc.addVertex(last, x0, y0, QUAD_BACK_Z).setColor(255, 255, 255, 255).setUv(u1, v1)
                .setOverlay(overlay).setLight(light).setNormal(last, 0.0F, 0.0F, -1.0F);
        vc.addVertex(last, x0, y1, QUAD_BACK_Z).setColor(255, 255, 255, 255).setUv(u1, v0)
                .setOverlay(overlay).setLight(light).setNormal(last, 0.0F, 0.0F, -1.0F);
        vc.addVertex(last, x1, y1, QUAD_BACK_Z).setColor(255, 255, 255, 255).setUv(u0, v0)
                .setOverlay(overlay).setLight(light).setNormal(last, 0.0F, 0.0F, -1.0F);
    }

    // ==================================================================
    // 3D 方块物品 / 箱子 / 盾牌（正反双面压扁浮雕 + GUI 3D 光照）
    // ==================================================================

    private void renderRelief3D(ItemRenderer itemRenderer, ChipVisualSpecs.Spec spec,
                                ItemDisplayContext context, PoseStack pose,
                                MultiBufferSource buffers, int light, int overlay) {
        ItemStack inner = spec.stack();
        if (inner.isEmpty()) {
            return;
        }
        BakedModel model = spec.kind() == ChipVisualSpecs.Kind.STANDALONE_BLOCK_3D && spec.standaloneModel() != null
                ? resolveStandalone(spec.standaloneModel())
                : itemRenderer.getModel(inner, minecraft.level, null, 0);

        boolean switchLight = spec.uses3DLight()
                && context == ItemDisplayContext.GUI
                && buffers instanceof MultiBufferSource.BufferSource;
        MultiBufferSource.BufferSource batch = switchLight ? (MultiBufferSource.BufferSource) buffers : null;

        if (switchLight) {
            batch.endBatch();
            Lighting.setupFor3DItems();
        }
        try {
            // 正面浮雕（z = 0.5 + 0.105，完全在底盘正面外侧）
            renderRelief3DSide(itemRenderer, inner, model, spec, false, pose, buffers, light, overlay);
            // 背面浮雕（z = 0.5 - 0.105，旋转 180° 朝向 -Z，支持掉落物与 270° 刷出旋转背面可见）
            renderRelief3DSide(itemRenderer, inner, model, spec, true, pose, buffers, light, overlay);
            if (switchLight) {
                batch.endBatch();
            }
        } finally {
            if (switchLight) {
                Lighting.setupForFlatItems();
            }
        }
    }

    private static void renderRelief3DSide(ItemRenderer itemRenderer, ItemStack inner, BakedModel model,
                                           ChipVisualSpecs.Spec spec, boolean backFace,
                                           PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        pose.pushPose();
        float zCenter = backFace ? (0.5F - RELIEF_3D_Z_OFFSET) : (0.5F + RELIEF_3D_Z_OFFSET);
        pose.translate(0.5F, 0.5F + spec.yOffset(), zCenter);
        if (backFace) {
            pose.mulPose(Axis.YP.rotationDegrees(180.0F));
        }
        // 仅压扁顶点位置的 Z 轴厚度，保持 normal 矩阵均匀正交，保留原版 3D 方块三面立体明暗光照
        pose.last().pose().scale(spec.scaleXY(), spec.scaleXY(), RELIEF_3D_SCALE_Z);
        itemRenderer.render(inner, ItemDisplayContext.GUI, false, pose, buffers, light, overlay, model);
        pose.popPose();
    }

    // ==================================================================
    // 三高方块（三个竖向堆叠的原版泥土方块，零复制复用 Items.DIRT）
    // ==================================================================

    private void renderThreeDirt(ItemRenderer itemRenderer, ChipVisualSpecs.Spec spec,
                                 ItemDisplayContext context, PoseStack pose,
                                 MultiBufferSource buffers, int light, int overlay) {
        ItemStack dirtStack = spec.stack();
        BakedModel dirtModel = itemRenderer.getModel(dirtStack, minecraft.level, null, 0);

        boolean switchLight = context == ItemDisplayContext.GUI
                && buffers instanceof MultiBufferSource.BufferSource;
        MultiBufferSource.BufferSource batch = switchLight ? (MultiBufferSource.BufferSource) buffers : null;

        if (switchLight) {
            batch.endBatch();
            Lighting.setupFor3DItems();
        }
        try {
            renderThreeDirtSide(itemRenderer, dirtStack, dirtModel, spec.scaleXY(), false, pose, buffers, light, overlay);
            renderThreeDirtSide(itemRenderer, dirtStack, dirtModel, spec.scaleXY(), true, pose, buffers, light, overlay);
            if (switchLight) {
                batch.endBatch();
            }
        } finally {
            if (switchLight) {
                Lighting.setupForFlatItems();
            }
        }
    }

    private static void renderThreeDirtSide(ItemRenderer itemRenderer, ItemStack dirtStack, BakedModel dirtModel,
                                            float unitScale, boolean backFace,
                                            PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        pose.pushPose();
        float zCenter = backFace ? (0.5F - RELIEF_3D_Z_OFFSET) : (0.5F + RELIEF_3D_Z_OFFSET);
        pose.translate(0.5F, 0.5F, zCenter);
        if (backFace) {
            pose.mulPose(Axis.YP.rotationDegrees(180.0F));
        }
        // 仅压扁顶点 Z 厚度，保持 normal 矩阵正交，保留三块堆叠泥土的标准 3D 明暗
        pose.last().pose().scale(1.0F, 1.0F, RELIEF_3D_SCALE_Z);
        // 与原版 block/block.json 的 gui 等轴测视角严格一致
        pose.mulPose(Axis.XP.rotationDegrees(30.0F));
        pose.mulPose(Axis.YP.rotationDegrees(225.0F));
        pose.scale(unitScale, unitScale, unitScale);

        for (int dy = -1; dy <= 1; dy++) {
            pose.pushPose();
            pose.translate(-0.5F, dy - 0.5F, -0.5F);
            for (BakedModel pass : dirtModel.getRenderPasses(dirtStack, true)) {
                for (RenderType rt : pass.getRenderTypes(dirtStack, true)) {
                    VertexConsumer vc = buffers.getBuffer(rt);
                    itemRenderer.renderModelLists(pass, dirtStack, light, overlay, pose, vc);
                }
            }
            pose.popPose();
        }
        pose.popPose();
    }

    // ==================================================================
    // 烘焙模型包装器（保留底盘 display 变换与 gui_light，路由至 BEWLR）
    // ==================================================================

    private static final class ChipBakedModel extends BakedModelWrapper<BakedModel> {
        private ChipBakedModel(BakedModel originalModel) {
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
}
