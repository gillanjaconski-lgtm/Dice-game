package com.besson.dice_game.client.tile;

import java.util.ArrayList;
import java.util.List;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.client.UiSound;
import com.besson.dice_game.client.dice.DiceRollAnimation;
import com.besson.dice_game.tile.TileEffect;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

/**
 * 骰点 / 岔路 触发地块的展示。
 *
 * <p>骰点：所有图标同时在屏幕中央显示 1 秒。<br>
 * 岔路：按顺序逐个显示，每个图标下方显示地块名称。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class TileResultOverlay {

    /** 骰点：同时显示的时长（与骰点大图一致） */
    private static final float SHOW_TIME = 1.00f;
    /** 岔路：每个地块的展示时长 */
    private static final float STEP_TIME = 0.50f;

    private static final int ICON = 64;
    private static final int GAP = 8;
    private static final int TEX_ICON = 128;

    private static final List<TileEffect> EFFECTS = new ArrayList<>();
    private static long startNanos;
    private static boolean showing;
    private static boolean pending;
    /** 顺序模式（岔路选择后） */
    private static boolean sequential;
    private static boolean soundPlayed;
    private static boolean acked;
    /** 顺序模式下当前已播放音效的步骤（避免每帧重复播放） */
    private static int lastSoundStep = -1;

    private TileResultOverlay() {
    }

    /** 当前这一步的步号（回执时原样带回，服务端据此判断是不是这一步） */
    private static long stepId;

    /** 退出世界 / 切服时重置地块结算横幅展示状态，防止残留或误发旧步号回执。 */
    public static void clear() {
        EFFECTS.clear();
        startNanos = 0L;
        showing = false;
        pending = false;
        sequential = false;
        soundPlayed = false;
        acked = false;
        lastSoundStep = -1;
        stepId = 0L;
    }

    /**
     * 收到地块结算结果，开始播放。
     *
     * <p><b>P0-1 协议变更（2026-11-17）</b>：{@code effects} 现在是<b>稳定 id</b> 串
     * （如 {@code "shop,lightning"}），不再是枚举 {@code ordinal} 串（{@code "2,6"}）。
     * 反解走 {@link TileEffect#byId(String)}，枚举声明顺序从此与协议无关。</p>
     *
     * <p>为兼容热更新期间的旧服务端，纯数字段按旧协议 {@code ordinal} 反解。
     * id 都是小写字母 + 下划线，不含数字段，两种格式不会歧义。</p>
     */
    public static void show(String text, String effects, boolean seq, long id) {
        stepId = id;
        EFFECTS.clear();
        if (effects != null && !effects.isEmpty()) {
            for (String raw : effects.split(",")) {
                String token = raw.trim();
                if (token.isEmpty()) {
                    continue;
                }
                TileEffect effect = TileEffect.byId(token);
                if (effect == null && isAllDigits(token)) {
                    effect = legacyByOrdinal(token);
                }
                if (effect != null) {
                    EFFECTS.add(effect);
                }
            }
        }
        sequential = seq;
        if (EFFECTS.isEmpty()) {
            pending = false;
            showing = false;
            return;
        }
        pending = true;
        showing = false;
        soundPlayed = false;
        acked = false;
        lastSoundStep = -1;
    }

    /** 旧协议（ordinal）兼容反解。新协议不走这里。 */
    private static TileEffect legacyByOrdinal(String digits) {
        try {
            int v = Integer.parseInt(digits);
            TileEffect[] all = TileEffect.all();
            return v >= 0 && v < all.length ? all[v] : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean isAllDigits(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        if (!pending && !showing) {
            return;
        }

        if (pending) {
            // 骰点模式下等动画播完；岔路模式立即显示
            if (!sequential && DiceRollAnimation.isActive() && !DiceRollAnimation.inResultPhase()) {
                return;
            }
            pending = false;
            showing = true;
            startNanos = System.nanoTime();
        }

        float t = (System.nanoTime() - startNanos) / 1_000_000_000f;
        GuiGraphics g = event.getGuiGraphics();
        Minecraft mc = Minecraft.getInstance();
        int w = mc.getWindow().getGuiScaledWidth();
        int h = mc.getWindow().getGuiScaledHeight();

        if (sequential) {
            int idx = (int) (t / STEP_TIME);
            if (idx >= EFFECTS.size()) {
                // 动画播完，且没有界面挡着，才通知服务端结算下一个
                if (mc.screen == null) {
                    com.besson.dice_game.net.ClientNet.send(
                            new com.besson.dice_game.tile.TileStepAckPayload(stepId));
                    showing = false;
                }
                return;
            }
            TileEffect e = EFFECTS.get(idx);
            if (idx != lastSoundStep) {
                lastSoundStep = idx;
                playTileSound(e);
            }
            int x = w / 2 - ICON / 2;
            int y = h / 2 - ICON / 2;
            drawIcon(g, e, x, y);
            g.drawCenteredString(mc.font, Component.literal(e.label()), w / 2,
                    y + ICON + 6, 0xFFFFFFFF);
            return;
        }

        if (!acked && t >= 0.5f) {
            acked = true;
            com.besson.dice_game.net.ClientNet.send(
                    new com.besson.dice_game.tile.TileStepAckPayload(stepId));
        }
        if (t >= SHOW_TIME) {
            showing = false;
            return;
        }
        int n = EFFECTS.size();
        int total = n * ICON + (n - 1) * GAP;
        int x0 = (w - total) / 2;
        int y0 = h / 2 - ICON / 2;
        for (int i = 0; i < n; i++) {
            drawIcon(g, EFFECTS.get(i), x0 + i * (ICON + GAP), y0);
        }
        if (!soundPlayed) {
            soundPlayed = true;
            // 只播第一个地块的音效（保留原有语义）。现在音效分两类，
            // 不能简化成单次播放：雷电格 / 星币格仍是各自的独立音效。
            for (TileEffect e : EFFECTS) {
                playTileSound(e);
                break;
            }
        }
    }

    /**
     * 地块结算音效。
     *
     * <p><b>2026-11-16 用户裁定：</b>抽奖 / 治疗 / 怪物 / 突击四种统一改用「事件出现」音效
     * （{@code ui_event_in}，素材 {@code 事件弹出弹入音效-事件出现.wav}）；
     * <b>雷电格与星币格保持独立</b>，各用各的素材，不并入统一音效。</p>
     */
    private static void playTileSound(TileEffect e) {
        switch (e) {
            // 这四个统一用「事件出现」音效
            case LOTTERY, HEAL, MONSTER, ASSAULT -> UiSound.play(DiceGameMod.SND_UI_EVENT_IN);
            // 雷电格改为与坏事件一致的原版远古守卫者诅咒音效；星币格保持独立
            case LIGHTNING -> UiSound.play(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.ELDER_GUARDIAN_CURSE));
            case COIN -> UiSound.play(DiceGameMod.SND_TILE_COIN);
            default -> {
            }
        }
    }

    private static void drawIcon(GuiGraphics g, TileEffect e, int x, int y) {
        // P0-1：贴图路径改由 TileEffect.iconPath() 统一给出（内部就是稳定 id），
        // 不再在这里拼 name().toLowerCase()，避免「id 与贴图名」两处来源漂移。
        ResourceLocation tex = ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,
                "textures/" + e.iconPath());
        var pose = g.pose();
        pose.pushPose();
        pose.translate(x, y, 0f);
        pose.scale(ICON / (float) TEX_ICON, ICON / (float) TEX_ICON, 1f);
        g.blit(tex, 0, 0, 0f, 0f, TEX_ICON, TEX_ICON, TEX_ICON, TEX_ICON);
        pose.popPose();
    }
}
