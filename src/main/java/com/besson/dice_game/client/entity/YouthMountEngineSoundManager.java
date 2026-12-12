package com.besson.dice_game.client.entity;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.entity.YouthMountEntity;
import com.mojang.blaze3d.systems.RenderSystem;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * 星光摩托的<b>循环音管理器</b>（2026-11-20）：负责管理「铜引擎声」。
 *
 * <h2>★ 2026-11-20 二次修复「引擎声断断续续」——管理器侧的三个真凶</h2>
 * <p>断续的根因是<b>实例被反复销毁重建</b>，管理器这边有三处会触发它：</p>
 * <ol>
 *   <li><b>{@code WeakHashMap} 的 key 被 GC 回收</b>：key 是 {@link YouthMountEntity}，
 *       弱引用不阻止回收。虽然实体通常有强引用，但一旦某个时刻只剩弱引用（渲染列表是临时的），
 *       key 消失 → 下一 tick 当成「新车」→ <b>重建并从头播</b>。
 *       <br>更糟的是 {@code Entity} 覆写了 {@code equals/hashCode}（按 <b>{@code entity.id}</b>），
 *       一旦 key 被弱引用清除，{@code containsKey} 的语义也会变得难以推理。
 *       <b>改为普通 {@link HashMap} + 显式清理</b>，生命周期完全由我们的清理逻辑掌握。</li>
 *   <li><b>用 {@code snd.isStopped()} 作为移除依据</b>：原版 {@code SoundEngine.tickNonPaused()}
 *       每 tick 对 tickingSounds 调 {@code tick()} 后检查 {@code isStopped()} 再
 *       {@code stop()} 并从 {@code instanceToChannel} 移除通道。循环音在通道被音频线程
 *       重排/回收的瞬间可能短暂处于已停状态，管理器若据此移除，就会立刻重建 → 断续。
 *       <b>现在只按「实体真的没了 / 换 level」清理</b>，实例自身生命周期由它自己的
 *       {@code tick()} 负责（含无乘客宽容期）。</li>
 *   <li><b>只扫 {@code entitiesForRendering()}</b>：那是渲染用的实体列表，理论上含全部实体
 *       （{@code getEntities().getAll()}），但为了让「已有实例」不被误清，补起逻辑仍以
 *       「表里没有才新建」为准 —— 已有实例绝不因扫不到而被动重建。</li>
 * </ol>
 *
 * <h2>死音频自愈（F3+T / 音量归零再拉回 / 远距进入视野）</h2>
 * <p>在非暂停状态下，结合 {@link SoundManager#isActive} 与防抖宽限期（{@link #DEAD_AUDIO_GRACE_TICKS}）
 * 以及最小重建间隔（{@link #REVIVE_COOLDOWN_TICKS}），仅当音量开启且摩托在有效可听范围内、
 * 音频通道连续多 tick 处于非活跃态时，才显式 {@code stop} 旧实例并重建播放，
 * 兼顾「不因首 1~2 tick 误判爆音」与「绝不永久静音」。</p>
 *
 * <p>引擎音由<b>客户端</b>播放，服务端不播引擎音，因此不会双音。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class YouthMountEngineSoundManager {

    /**
     * 铜引擎音默认线性衰减距离为 16 格（volume=0.45 时原版 SoundEngine 截断距离为 16 格）；
     * 取略小于 16 格的 15.5 格作为起播/自愈门槛，避免在临界点反复触发被 SoundEngine 拒绝的空 play。
     */
    private static final double AUDIBLE_RANGE_SQ = 15.5D * 15.5D;

    /** 判定通道已死的连续非活跃 tick 数（防刚 play 的首 1~2 tick 误判导致爆音）。 */
    private static final int DEAD_AUDIO_GRACE_TICKS = 4;

    /** 同一辆摩托两次重建播放之间的最小冷却（tick），防止异常环境下高频重建爆音。 */
    private static final long REVIVE_COOLDOWN_TICKS = 10L;

    private static final class EngineEntry {
        YouthMountEngineSound sound;
        int inactiveTicks;
        long lastPlayTick;

        EngineEntry(YouthMountEngineSound sound, long lastPlayTick) {
            this.sound = sound;
            this.lastPlayTick = lastPlayTick;
        }
    }

    /**
     * 每只车当前的引擎声条目。
     *
     * <p><b>用 {@link HashMap} 而不是 {@code WeakHashMap}</b>：见类 javadoc 第 1 条 ——
     * 条目由 {@link #tickEngines(Minecraft)} 与登出/重载钩子显式清理，不会泄漏。</p>
     */
    private static final Map<YouthMountEntity, EngineEntry> ENGINES = new HashMap<>();

    private static long clientTickCounter = 0L;
    private static WeakReference<Level> lastClientLevelRef = new WeakReference<>(null);

    private YouthMountEngineSoundManager() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            // 退出世界 / 切维度瞬间：把所有循环音停掉并清空拖尾，避免残留幽灵音与鬼影线。
            if (!ENGINES.isEmpty() || lastClientLevelRef.get() != null) {
                stopAll();
                YouthMountRenderer.clearAllTrails();
                lastClientLevelRef = new WeakReference<>(null);
            }
            return;
        }

        if (lastClientLevelRef.get() != mc.level) {
            stopAll();
            YouthMountRenderer.clearAllTrails();
            lastClientLevelRef = new WeakReference<>(mc.level);
        }

        clientTickCounter++;
        tickEngines(mc);
    }

    /** 玩家登出 / 断线：清空循环音表并停止残余音效，同时清理摩托蓝光拖尾。 */
    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        stopAll();
        YouthMountRenderer.clearAllTrails();
        lastClientLevelRef = new WeakReference<>(null);
    }

    /** 资源重载（F3+T）回调：在客户端主线程清空旧循环音条目并停播残余音效，下一 tick 由在范围摩托按需重建。 */
    public static void onResourceReload() {
        if (RenderSystem.isOnRenderThread()) {
            stopAll();
        } else {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null) {
                mc.execute(YouthMountEngineSoundManager::stopAll);
            }
        }
    }

    // ───────────────────────── 引擎声 ─────────────────────────

    private static void tickEngines(Minecraft mc) {
        SoundManager soundManager = mc.getSoundManager();
        boolean paused = mc.isPaused();
        boolean audioEnabled = isEngineAudioEnabled(mc);

        // 1) 清理失效条目 & 对仍在有效可听范围内的死音频执行防抖自愈
        Iterator<Map.Entry<YouthMountEntity, EngineEntry>> it = ENGINES.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<YouthMountEntity, EngineEntry> mapEntry = it.next();
            YouthMountEntity mount = mapEntry.getKey();
            EngineEntry entry = mapEntry.getValue();
            YouthMountEngineSound snd = entry != null ? entry.sound : null;
            if (snd == null) {
                it.remove();
                continue;
            }
            boolean gone = mount.isRemoved() || mount.level() != mc.level;
            if (gone) {
                stopSound(soundManager, snd);
                it.remove();
                continue;
            }
            // 实例已因无乘客宽容期结束而停掉：同步 stop 并移除，允许再次上车时重新起播。
            if (snd.isStopped() && mount.getFirstPassenger() == null) {
                stopSound(soundManager, snd);
                it.remove();
                continue;
            }
            if (paused) {
                continue;
            }

            if (soundManager.isActive(snd)) {
                entry.inactiveTicks = 0;
                continue;
            }

            // 音频当前未激活：累计非活跃 tick（防抖，避开刚 play 后首 1~2 tick 的瞬态）。
            entry.inactiveTicks++;
            boolean inRange = isWithinAudibleRange(mc, mount);

            // 若静音或超出可听范围，待超过防抖阈值或已停后移除死条目，待恢复音量/进入视野时自动重建。
            if (!audioEnabled || !inRange) {
                if (snd.isStopped() || entry.inactiveTicks >= DEAD_AUDIO_GRACE_TICKS) {
                    stopSound(soundManager, snd);
                    it.remove();
                }
                continue;
            }

            // 音量开启且在可听范围内，但通道连续多 tick 处于死状态：按冷却自愈重建。
            if (entry.inactiveTicks >= DEAD_AUDIO_GRACE_TICKS
                    && (clientTickCounter - entry.lastPlayTick) >= REVIVE_COOLDOWN_TICKS) {
                stopSound(soundManager, snd);
                if (mount.getFirstPassenger() == null) {
                    it.remove();
                    continue;
                }
                YouthMountEngineSound revived = new YouthMountEngineSound(mount);
                entry.sound = revived;
                entry.inactiveTicks = 0;
                entry.lastPlayTick = clientTickCounter;
                soundManager.play(revived);
            }
        }

        // 静音或暂停时不新建循环音，避免无意义空 play。
        if (paused || !audioEnabled) {
            return;
        }

        // 2) 补起：有乘客、在有效发声范围内且表里还没有的车。已有活跃实例绝不重建。
        for (net.minecraft.world.entity.Entity e : mc.level.entitiesForRendering()) {
            if (!(e instanceof YouthMountEntity mount)) {
                continue;
            }
            if (mount.isRemoved() || mount.getFirstPassenger() == null) {
                continue;
            }
            if (ENGINES.containsKey(mount)) {
                continue;
            }
            if (!isWithinAudibleRange(mc, mount)) {
                continue;
            }
            YouthMountEngineSound snd = new YouthMountEngineSound(mount);
            ENGINES.put(mount, new EngineEntry(snd, clientTickCounter));
            soundManager.play(snd);
        }
    }

    private static boolean isEngineAudioEnabled(Minecraft mc) {
        return mc.options.getSoundSourceVolume(SoundSource.MASTER) > 0.0F
                && mc.options.getSoundSourceVolume(SoundSource.NEUTRAL) > 0.0F;
    }

    private static boolean isWithinAudibleRange(Minecraft mc, YouthMountEntity mount) {
        Vec3 listenerPos = null;
        if (mc.gameRenderer != null) {
            Camera cam = mc.gameRenderer.getMainCamera();
            if (cam != null && cam.isInitialized()) {
                listenerPos = cam.getPosition();
            }
        }
        if (listenerPos == null && mc.player != null) {
            listenerPos = mc.player.position();
        }
        if (listenerPos == null) {
            return true;
        }
        return mount.position().distanceToSqr(listenerPos) <= AUDIBLE_RANGE_SQ;
    }

    private static void stopSound(SoundManager soundManager, YouthMountEngineSound snd) {
        snd.stopInstance();
        if (soundManager != null) {
            soundManager.stop(snd);
        }
    }

    /** 停掉所有循环音（退世界 / 切维度 / 资源重载用）。 */
    private static void stopAll() {
        Minecraft mc = Minecraft.getInstance();
        SoundManager soundManager = mc != null ? mc.getSoundManager() : null;
        for (EngineEntry entry : ENGINES.values()) {
            if (entry != null && entry.sound != null) {
                stopSound(soundManager, entry.sound);
            }
        }
        ENGINES.clear();
    }
}
