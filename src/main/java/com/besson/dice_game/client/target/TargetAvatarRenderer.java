package com.besson.dice_game.client.target;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import javax.annotation.Nullable;

import com.besson.dice_game.client.render.ScreenChromeRenderer;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SpawnEggItem;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * 平面选择器多级生物头像渲染器（彻底修复 #19 生物图标错切/花图/黑底问题）。
 *
 * <h3>三级渲染策略（绝不盲切未知贴图）</h3>
 * <ol>
 *   <li><b>L1 玩家实体</b>：统一走原版 {@link PlayerFaceRenderer#draw(GuiGraphics, PlayerSkin, int, int, int)}
 *       （含正脸 + 帽层 + 混合通道），离线/无 {@code PlayerInfo} 时回退 {@link DefaultPlayerSkin#get(UUID)}；</li>
 *   <li><b>L2 60+ 常见原版生物精确脸部 UV 映射</b>：按 MC 1.21.1 官方贴图逻辑尺寸 {@code (texW, texH)}
 *       与实测验证的脸部矩形 {@code (u, v, uW, vH)} 归一化裁切，自动兼容变种贴图与 2x/4x 高清材质包；</li>
 *   <li><b>L3 未知生物 / 第三方模组生物（含本模组小浣熊）</b>：安全 scissor 裁剪下的实时 3D 实体缩略预览 →
 *       按框等比缩放的 {@link SpawnEggItem} 图标 → 中性维度色首字徽标。</li>
 * </ol>
 */
@OnlyIn(Dist.CLIENT)
public final class TargetAvatarRenderer {

    private record FaceSpec(int u, int v, int uW, int vH, int texW, int texH) {
    }

    /** 原版生物（minecraft:* 路径）精确脸部 UV 映射表（已对照 1.21.1 官方贴图实测校验）。 */
    private static final Map<String, FaceSpec> VANILLA_FACES = new HashMap<>(80);

    static {
        // ---- 标准人形 64×64 (8,8,8,8) ----
        FaceSpec human64 = new FaceSpec(8, 8, 8, 8, 64, 64);
        put(human64, "zombie", "husk", "drowned", "giant", "snow_golem", "wither");

        // ---- 标准人形 64×32 (8,8,8,8) ----
        FaceSpec human32 = new FaceSpec(8, 8, 8, 8, 64, 32);
        put(human32, "skeleton", "stray", "wither_skeleton", "bogged", "creeper",
                "enderman", "blaze", "slime", "magma_cube");

        // ---- 村民 / 灾厄村民系 (8,8,8,10) ----
        FaceSpec villager64 = new FaceSpec(8, 8, 8, 10, 64, 64);
        put(villager64, "villager", "wandering_trader", "zombie_villager",
                "vindicator", "pillager", "evoker", "illusioner");
        put(new FaceSpec(8, 8, 8, 10, 64, 128), "witch");

        // ---- 猪灵系 64×64 (8,8,10,8) ----
        FaceSpec piglin = new FaceSpec(8, 8, 10, 8, 64, 64);
        put(piglin, "piglin", "piglin_brute", "zombified_piglin");

        // ---- 蜘蛛系 64×32 (40,12,8,8) ----
        FaceSpec spider = new FaceSpec(40, 12, 8, 8, 64, 32);
        put(spider, "spider", "cave_spider");

        // ---- 常见动物与中立生物 ----
        put(new FaceSpec(8, 8, 8, 8, 64, 32), "pig");
        put(new FaceSpec(6, 6, 8, 8, 64, 32), "cow", "mooshroom");
        put(new FaceSpec(8, 8, 6, 6, 64, 32), "sheep");
        put(new FaceSpec(3, 3, 4, 6, 64, 32), "chicken");
        put(new FaceSpec(4, 4, 6, 6, 64, 32), "wolf");
        put(new FaceSpec(5, 5, 5, 4, 64, 32), "cat", "ocelot");
        put(new FaceSpec(7, 11, 8, 6, 48, 32), "fox");
        put(new FaceSpec(7, 20, 7, 5, 64, 64), "horse", "donkey", "mule", "skeleton_horse", "zombie_horse");
        put(new FaceSpec(8, 8, 8, 10, 128, 128), "iron_golem");
        put(new FaceSpec(10, 10, 7, 7, 64, 64), "bee");
        put(new FaceSpec(5, 6, 8, 5, 64, 64), "axolotl");
        put(new FaceSpec(32, 22, 7, 3, 48, 48), "frog");
        put(new FaceSpec(44, 56, 5, 7, 64, 64), "goat");
        put(new FaceSpec(9, 15, 13, 10, 64, 64), "panda");
        put(new FaceSpec(7, 7, 7, 7, 128, 64), "polar_bear");
        put(new FaceSpec(6, 6, 8, 7, 64, 64), "dolphin");
        put(new FaceSpec(37, 5, 5, 4, 64, 32), "rabbit");
        put(new FaceSpec(9, 6, 6, 5, 128, 64), "turtle");
        put(new FaceSpec(6, 20, 8, 6, 128, 64), "llama", "trader_llama");
        put(new FaceSpec(67, 31, 7, 8, 128, 128), "camel");
        put(new FaceSpec(45, 17, 3, 5, 64, 64), "armadillo");
        put(new FaceSpec(12, 12, 12, 16, 64, 32), "squid", "glow_squid");
        put(new FaceSpec(5, 5, 2, 3, 32, 32), "parrot");
        put(new FaceSpec(16, 16, 16, 14, 64, 128), "strider");

        // ---- 特色敌对与 Boss 生物 ----
        put(new FaceSpec(16, 16, 16, 16, 64, 32), "ghast");
        put(new FaceSpec(16, 16, 12, 12, 64, 64), "guardian", "elder_guardian");
        put(new FaceSpec(10, 42, 16, 16, 128, 128), "warden");
        put(new FaceSpec(6, 58, 6, 6, 64, 64), "shulker");
        put(new FaceSpec(5, 5, 5, 5, 32, 32), "vex", "allay");
        put(new FaceSpec(5, 5, 7, 3, 64, 64), "phantom");
        put(new FaceSpec(16, 16, 16, 20, 128, 128), "ravager");
        put(new FaceSpec(80, 19, 14, 6, 128, 64), "hoglin", "zoglin");
        put(new FaceSpec(128, 46, 16, 16, 256, 256), "ender_dragon");
        put(new FaceSpec(8, 8, 8, 8, 32, 32), "breeze");
        put(new FaceSpec(2, 2, 3, 2, 64, 32), "silverfish");
        put(new FaceSpec(2, 2, 4, 3, 64, 32), "endermite");
    }

    private static void put(FaceSpec spec, String... paths) {
        for (String p : paths) {
            VANILLA_FACES.put(p, spec);
        }
    }

    /** 贴图真实纵横比缓存（仅用于防材质包改换纵横比错切，绝不把高清倍图当 1x 误裁）。 */
    private static final Map<ResourceLocation, Float> ASPECT_CACHE = new HashMap<>();

    private TargetAvatarRenderer() {
    }

    /** 响应 F3+T / 资源包切换重载：清空实体贴图纵横比缓存。 */
    public static void clearCache() {
        ASPECT_CACHE.clear();
    }

    /**
     * L1 玩家正脸头像绘制（带帽层与混合通道，离线自动回退默认玩家皮肤）。
     */
    public static void drawPlayerHead(GuiGraphics g, @Nullable AbstractClientPlayer livePlayer,
                                      @Nullable UUID uuid, int x0, int y0, int size) {
        PlayerSkin skin = resolvePlayerSkin(livePlayer, uuid);
        RenderSystem.enableBlend();
        try {
            PlayerFaceRenderer.draw(g, skin, x0, y0, size);
        } finally {
            RenderSystem.disableBlend();
        }
    }

    private static PlayerSkin resolvePlayerSkin(@Nullable AbstractClientPlayer livePlayer, @Nullable UUID uuid) {
        if (livePlayer != null) {
            PlayerSkin skin = livePlayer.getSkin();
            if (skin != null && skin.texture() != null) {
                return skin;
            }
        }
        Minecraft mc = Minecraft.getInstance();
        if (uuid != null && mc.getConnection() != null) {
            PlayerInfo info = mc.getConnection().getPlayerInfo(uuid);
            if (info != null) {
                PlayerSkin skin = info.getSkin();
                if (skin != null && skin.texture() != null) {
                    return skin;
                }
            }
        }
        return DefaultPlayerSkin.get(uuid != null ? uuid : new UUID(0L, 0L));
    }

    /**
     * 绘制平面雷达点位头像（严格遵循 L1 玩家 → L2 原版精确 UV → L3 实时 3D 预览 / 刷怪蛋 / 首字兜底）。
     */
    public static void drawAvatar(GuiGraphics g, Font font,
                                  @Nullable Entity liveEntity, @Nullable LivingEntity proxyEntity,
                                  @Nullable String entityTypeId, @Nullable UUID uuid,
                                  String displayName, String dimKey,
                                  int x0, int y0, int size) {
        // L1：玩家实体
        if (liveEntity instanceof AbstractClientPlayer acp) {
            drawPlayerHead(g, acp, uuid, x0, y0, size);
            return;
        }
        if ("minecraft:player".equals(entityTypeId)) {
            drawPlayerHead(g, null, uuid, x0, y0, size);
            return;
        }

        Entity renderEnt = liveEntity != null ? liveEntity : proxyEntity;
        ResourceLocation typeKey = resolveTypeKey(renderEnt, entityTypeId);

        // L2：已核实的常见原版生物精确脸部 UV
        if (renderEnt != null && typeKey != null && "minecraft".equals(typeKey.getNamespace())) {
            FaceSpec spec = VANILLA_FACES.get(typeKey.getPath());
            if (spec != null && drawVanillaFace(g, renderEnt, spec, x0, y0, size)) {
                return;
            }
        }

        // L3a：未知生物 / 第三方模组生物（含本模组小浣熊、蝙蝠、嗅探兽等）优先使用安全裁剪的 3D 实时缩略渲染
        if (renderEnt instanceof LivingEntity living && drawMini3dEntity(g, living, x0, y0, size)) {
            return;
        }

        // L3b：刷怪蛋图标（精确等比缩放到头像框尺寸，绝不溢出）
        if (drawScaledSpawnEgg(g, renderEnt, typeKey, x0, y0, size)) {
            return;
        }

        // L3c：中性维度色首字徽标
        int col = ScreenChromeRenderer.dimensionColor(dimKey);
        g.fill(x0, y0, x0 + size, y0 + size, col);
        String ch = (displayName == null || displayName.isEmpty()) ? "?" : displayName.substring(0, 1);
        ScreenChromeRenderer.drawScaledCentered(g, font, ch,
                x0 + size * 0.5f, y0 + size * 0.5f, 0.95f, 0xFF10131C, false);
    }

    private static boolean drawVanillaFace(GuiGraphics g, Entity ent, FaceSpec spec, int x0, int y0, int size) {
        ResourceLocation tex = entityTexture(ent);
        if (tex == null) {
            return false;
        }
        // 若资源包将贴图改成了不兼容的纵横比（如 64×32 误当 64×64），放弃 2D 裁切转 L3 防错切
        float expectedAspect = (float) spec.texW / (float) spec.texH;
        float actualAspect = textureAspect(tex, expectedAspect);
        if (Math.abs(actualAspect - expectedAspect) > 0.15f) {
            return false;
        }
        // 深色底板防止末影人眼孔或半透明史莱姆外层露出杂乱背景
        g.fill(x0, y0, x0 + size, y0 + size, 0xFF141820);
        RenderSystem.enableBlend();
        try {
            // 传入逻辑尺寸 (spec.texW, spec.texH)：GuiGraphics.blit 按归一化比例采样，原生支持 2x/4x/8x 高清材质包
            g.blit(tex, x0, y0, size, size,
                    (float) spec.u, (float) spec.v, spec.uW, spec.vH,
                    spec.texW, spec.texH);
            return true;
        } catch (Throwable ignored) {
            return false;
        } finally {
            RenderSystem.disableBlend();
        }
    }

    private static boolean drawMini3dEntity(GuiGraphics g, LivingEntity living, int x0, int y0, int size) {
        g.fill(x0, y0, x0 + size, y0 + size, 0xCC141820);
        float entH = Math.max(0.55f, living.getBbHeight());
        float entW = Math.max(0.45f, living.getBbWidth());
        float fit = Math.max(entH, entW * 1.1f);
        int scale = Mth.clamp(Math.round((size * 0.78f) / fit), 4, Math.max(6, size));
        try {
            InventoryScreen.renderEntityInInventoryFollowsAngle(
                    g, x0, y0, x0 + size, y0 + size,
                    scale, 0.05f, -0.35f, 0.05f, living);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean drawScaledSpawnEgg(GuiGraphics g, @Nullable Entity ent,
                                              @Nullable ResourceLocation typeKey,
                                              int x0, int y0, int size) {
        EntityType<?> type = ent != null ? ent.getType()
                : (typeKey != null && BuiltInRegistries.ENTITY_TYPE.containsKey(typeKey)
                        ? BuiltInRegistries.ENTITY_TYPE.get(typeKey) : null);
        if (type == null) {
            return false;
        }
        SpawnEggItem egg = SpawnEggItem.byId(type);
        if (egg == null) {
            return false;
        }
        g.fill(x0, y0, x0 + size, y0 + size, 0xCC141820);
        float s = size / 16.0f;
        PoseStack pose = g.pose();
        pose.pushPose();
        try {
            pose.translate(x0, y0, 0f);
            pose.scale(s, s, 1f);
            g.renderItem(new ItemStack(egg), 0, 0);
        } finally {
            pose.popPose();
        }
        return true;
    }

    @Nullable
    private static ResourceLocation resolveTypeKey(@Nullable Entity ent, @Nullable String entityTypeId) {
        if (ent != null) {
            return BuiltInRegistries.ENTITY_TYPE.getKey(ent.getType());
        }
        if (entityTypeId != null && !entityTypeId.isEmpty()) {
            return ResourceLocation.tryParse(entityTypeId);
        }
        return null;
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    @Nullable
    private static ResourceLocation entityTexture(Entity e) {
        try {
            EntityRenderer renderer = Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(e);
            if (renderer == null) {
                return null;
            }
            return renderer.getTextureLocation(e);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static float textureAspect(ResourceLocation tex, float fallback) {
        Float cached = ASPECT_CACHE.get(tex);
        if (cached != null) {
            return cached;
        }
        float aspect = fallback;
        try (java.io.InputStream in = Minecraft.getInstance().getResourceManager().open(tex)) {
            byte[] head = in.readNBytes(24);
            if (head.length >= 24) {
                int w = ((head[16] & 0xFF) << 24) | ((head[17] & 0xFF) << 16)
                        | ((head[18] & 0xFF) << 8) | (head[19] & 0xFF);
                int h = ((head[20] & 0xFF) << 24) | ((head[21] & 0xFF) << 16)
                        | ((head[22] & 0xFF) << 8) | (head[23] & 0xFF);
                if (w > 0 && h > 0) {
                    aspect = (float) w / (float) h;
                }
            }
        } catch (Exception ignored) {
            // 动态贴图或资源包不可读时沿用标准纵横比
        }
        ASPECT_CACHE.put(tex, aspect);
        return aspect;
    }
}
