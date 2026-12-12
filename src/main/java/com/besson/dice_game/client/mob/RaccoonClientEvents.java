package com.besson.dice_game.client.mob;

import com.besson.dice_game.DiceGameMod;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

@SuppressWarnings("removal")
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class RaccoonClientEvents {

    private RaccoonClientEvents() {
    }

    @SubscribeEvent
    public static void registerLayers(EntityRenderersEvent.RegisterLayerDefinitions event) {
        event.registerLayerDefinition(RaccoonThiefRenderer.LAYER, RaccoonThiefModel::createBodyLayer);
        event.registerLayerDefinition(com.besson.dice_game.client.entity.StarBikeModel.LAYER,
                com.besson.dice_game.client.entity.StarBikeModel::createBodyLayer);
        // role_27 魔物触手召唤物：触手模型
        event.registerLayerDefinition(TentacleRenderer.LAYER, TentacleModel::createBodyLayer);
    }

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(DiceGameMod.RACCOON_THIEF.get(), RaccoonThiefRenderer::new);
        // role_27 魔物触手召唤物：触手渲染器（贴图占位，复用 raccoon_thief.png）
        event.registerEntityRenderer(DiceGameMod.TENTACLE.get(), TentacleRenderer::new);
        // role_17 青春少女坐骑：引用原版矿车模型 + 贴图（只引用不复制）
        event.registerEntityRenderer(DiceGameMod.YOUTH_MOUNT.get(),
                com.besson.dice_game.client.entity.YouthMountRenderer::new);
    }
}
