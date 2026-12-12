package com.besson.dice_game.client.tile;

import java.util.Locale;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.event.TileEvents;
import com.besson.dice_game.net.TileEventBannerPayload;
import com.mojang.blaze3d.systems.RenderSystem;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

/**
 * 问号格事件播报。
 *
 * <p>用户 2026-11-12 的要求：屏幕中间出现 → 从很小迅速放大 → 停住 → 静止一会儿 → 缩小消失，
 * 全程在下方显示事件名，同时聊天栏播报「谁触发了什么」。</p>
 *
 * <p>时间轴（秒）：0.00–0.22 弹出放大（0.15 → 1.00），0.22–1.90 静止，1.90–2.25 缩小消失。
 * 用 {@code System.nanoTime()} 自己计时，不依赖任何 Screen（星斗场/商店界面打开时也能播）。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class TileEventBanner {

    private static final float POP = 0.22f;
    private static final float HOLD = 1.90f;
    private static final float GONE = 2.25f;
    private static final float FROM = 0.15f;

    /** 事件底图（64×64）：好事件与中立事件（平等交换）用 bg_good，坏事件用 bg_bad */
    static final ResourceLocation EVENT_BG_GOOD = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "textures/item/event/bg_good.png");
    static final ResourceLocation EVENT_BG_BAD = ResourceLocation.fromNamespaceAndPath(
            DiceGameMod.MOD_ID, "textures/item/event/bg_bad.png");
    static final int EVENT_BG_TEX_SIZE = 64;

    private static String iconId = "";
    private static TileEvents.Type eventType;
    private static String label = "";
    private static String desc = "";
    private static String actor = "";
    private static long startNanos;

    private TileEventBanner() {
    }

    /** 按事件好/中立/坏规则返回底图路径（坏事件用 bg_bad，好事件与中立事件 COMPLEMENT 用 bg_good）。 */
    static ResourceLocation eventBgTexture(TileEvents.Type type) {
        if (type != null && !TileEvents.isGood(type) && type != TileEvents.Type.COMPLEMENT) {
            return EVENT_BG_BAD;
        }
        return EVENT_BG_GOOD;
    }

    /** 返回事件上层透明前景贴图路径。 */
    static ResourceLocation eventFgTexture(TileEvents.Type type) {
        return ResourceLocation.fromNamespaceAndPath(
                DiceGameMod.MOD_ID, "textures/item/event/" + type.name().toLowerCase(Locale.ROOT) + ".png");
    }

    /** 返回事件前景贴图的真实像素边长（32 / 48 / 64），确保各分辨率前景完整采样不裁切。 */
    static int eventFgTexSize(TileEvents.Type type) {
        if (type == null) {
            return 32;
        }
        return switch (type) {
            case CARD_WIPE, RED, SALE, BATTLE_JOY -> 64;
            case RUSH, CROWD, THUNDER, QUAKE, COMPLEMENT, DROP, CHIP_DISCOUNT, COIN_BOMB -> 48;
            case ANGEL, DIVINE, POISON, SECRET_INVEST, RACCOON -> 32;
        };
    }

    /** 由网络包的 iconId（枚举名小写）解析回 {@link TileEvents.Type}；未知 id 返回 null。 */
    static TileEvents.Type resolveType(String id) {
        if (id == null || id.isEmpty()) {
            return null;
        }
        for (TileEvents.Type t : TileEvents.Type.values()) {
            if (t.name().equalsIgnoreCase(id)) {
                return t;
            }
        }
        return null;
    }

    public static void show(TileEventBannerPayload p) {
        iconId = p.iconId() == null ? "" : p.iconId();
        eventType = resolveType(iconId);
        label = p.label() == null ? "" : p.label();
        desc = p.desc() == null ? "" : p.desc();
        actor = p.actor() == null ? "" : p.actor();
        startNanos = System.nanoTime();
        // B1（Bug 1）：聊天栏播报只由服务端 TileEvents.trigger 下发一次。
        // 这里以前又播一遍，导致同一事件在聊天栏出现两条，已删除。
        // 客户端只负责下面的中央横幅渲染。
    }

    /** 当前动画进度：0 = 未激活 */
    private static float progress() {
        if (startNanos == 0L) {
            return 0f;
        }
        float t = (System.nanoTime() - startNanos) / 1_000_000_000f;
        return t >= GONE ? -1f : t;
    }

    @SubscribeEvent
    public static void onRender(RenderGuiEvent.Post event) {
        float t = progress();
        if (t < 0f) {
            startNanos = 0L;
            return;
        }
        if (t == 0f) {
            return;
        }
        GuiGraphics g = event.getGuiGraphics();
        Minecraft mc = Minecraft.getInstance();
        int w = mc.getWindow().getGuiScaledWidth();
        int h = mc.getWindow().getGuiScaledHeight();

        // 缩放曲线：弹出放大 → 静止 → 缩小
        float k;
        if (t < POP) {
            float u = t / POP;
            // 轻微回弹：冲到 1.06 再落回 1.0
            k = FROM + (1f - FROM) * u;
            k = k + 0.06f * (float) Math.sin(u * Math.PI);
        } else if (t < HOLD) {
            k = 1f;
        } else {
            float u = Math.min(1f, (t - HOLD) / (GONE - HOLD));
            k = 1f - u * 0.95f;
        }

        int icon = Math.round(Math.min(w, h) * 0.22f * k);
        int cx = w / 2;
        int cy = (int) (h * 0.42f);
        if (icon > 2) {
            ResourceLocation bgTex = eventBgTexture(eventType);
            ResourceLocation fgTex = eventType != null
                    ? eventFgTexture(eventType)
                    : ResourceLocation.fromNamespaceAndPath(
                            DiceGameMod.MOD_ID, "textures/item/event/" + iconId + ".png");
            int fgSize = eventFgTexSize(eventType);
            g.pose().pushPose();
            g.pose().translate(cx, cy, 0f);
            float rot = t < POP ? (1f - t / POP) * -18f : 0f;
            g.pose().mulPose(com.mojang.math.Axis.ZP.rotationDegrees(rot));
            g.pose().translate(-icon / 2f, -icon / 2f, 0f);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            // 先画底图（64×64），再画透明事件前景（按各自真实像素尺寸 32/48/64）
            g.blit(bgTex, 0, 0, icon, icon, 0f, 0f,
                    EVENT_BG_TEX_SIZE, EVENT_BG_TEX_SIZE, EVENT_BG_TEX_SIZE, EVENT_BG_TEX_SIZE);
            g.blit(fgTex, 0, 0, icon, icon, 0f, 0f, fgSize, fgSize, fgSize, fgSize);
            RenderSystem.disableBlend();
            g.pose().popPose();
        }

        // 下方事件名（静止期才显示，避免和缩放一起抖）
        if (t >= POP * 0.6f && k > 0.35f) {
            int nameY = (int) (h * 0.72f);
            g.drawCenteredString(mc.font, "§e§l" + label, cx, nameY, 0xFFFFE066);
            if (!desc.isEmpty()) {
                g.drawCenteredString(mc.font, "§7" + desc, cx, nameY + 14, 0xFFAAAAAA);
            }
        }
    }
}
