package com.besson.dice_game.client;

import java.util.EnumMap;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

/**
 * 星斗场的「声音接口」。
 *
 * <p>所有演出音效都通过 {@link Sfx} 事件名来播放，<b>不直接引用任何具体音效</b>，
 * 这样以后把原作的 1300 条 Wwise 事件换成真正的 ogg 时，只改 {@link #bind} 即可，
 * 演出代码一行都不用动。</p>
 *
 * <h3>接入真实音频的三步</h3>
 * <ol>
 *   <li>ogg 文件放到 {@code assets/dice_game/sounds/arena/xxx.ogg}</li>
 *   <li>{@code assets/dice_game/sounds.json} 里登记：
 *       <pre>
 * { "arena.dice_roll": { "sounds": [ { "name": "dice_game:arena/dice_roll" } ] } }
 *       </pre></li>
 *   <li>模组里 {@code DeferredRegister<SoundEvent>} 注册同名事件，
 *       然后在客户端初始化时调用
 *       {@code ArenaSound.bind(Sfx.DICE_ROLL, MY_DICE_ROLL.get())}</li>
 * </ol>
 *
 * <p>未绑定时使用原版音效兜底，保证任何时候都有声音。</p>
 */
public final class ArenaSound {

    private ArenaSound() {
    }

    /** 演出事件 → 音效。新增事件只加枚举，不改播放代码。 */
    public enum Sfx {
        DICE_ROLL,      // 骰子滚动（连续）
        DICE_LOCK,      // 骰子定格
        DICE_MAX,       // 掷出最大点（6）
        CARD_SELECT,    // 手牌点选
        CARD_PLAY,      // 打出卡牌
        HIT_LIGHT,      // 轻击
        HIT_HEAVY,      // 重击
        OVERKILL,       // 过量击杀
        VICTORY,        // 胜利
        DEFEAT,         // 失败
        UI_CONFIRM,     // 确认（READY）
        COIN,           // 星币
        RELIC_TRIGGER,  // 筹码触发
        HP_LOSS,        // 掉血
        INTRO,          // 进入星斗场
        READY,          // 准备完毕，开始骰点
        KNOCKBACK,      // 击飞
        LAND_SHAKE,     // 击飞落地震动
        RESULT,         // 战斗结果提醒
        BGM,            // 星斗场背景音乐（循环）
        DODGE           // 闪避成功
    }

    /** 一条音效的播放参数 */
    public record Voice(SoundEvent sound, float pitch, float volume) {
    }

    private static final Map<Sfx, Voice> VOICES = new EnumMap<>(Sfx.class);
    private static final Map<Sfx, Boolean> BOUND = new EnumMap<>(Sfx.class);

    static {
        // ---- 原版兜底（真实音频接上后会被 bind 覆盖） ----
        put(Sfx.DICE_ROLL, SoundEvents.UI_BUTTON_CLICK.value(), 1.2f, 0.30f);
        put(Sfx.DICE_LOCK, SoundEvents.NOTE_BLOCK_HAT.value(), 1.6f, 0.0f);
        put(Sfx.DICE_MAX, SoundEvents.PLAYER_LEVELUP, 1.3f, 1.60f);
        put(Sfx.CARD_SELECT, SoundEvents.UI_BUTTON_CLICK.value(), 1.5f, 0.35f);
        put(Sfx.CARD_PLAY, SoundEvents.BOOK_PAGE_TURN, 1.1f, 0.60f);
        put(Sfx.HIT_LIGHT, SoundEvents.PLAYER_ATTACK_STRONG, 1.0f, 1.20f);
        put(Sfx.HIT_HEAVY, SoundEvents.PLAYER_ATTACK_CRIT, 1.0f, 1.35f);
        put(Sfx.OVERKILL, SoundEvents.ANVIL_LAND, 1.4f, 0.40f);
        put(Sfx.VICTORY, SoundEvents.PLAYER_LEVELUP, 1.5f, 0.80f);
        put(Sfx.DEFEAT, SoundEvents.WITHER_DEATH, 0.9f, 0.50f);
        put(Sfx.UI_CONFIRM, SoundEvents.NOTE_BLOCK_HAT.value(), 1.2f, 0.0f);
        put(Sfx.COIN, SoundEvents.ITEM_PICKUP, 1.4f, 0.50f);
        put(Sfx.RELIC_TRIGGER, SoundEvents.AMETHYST_BLOCK_CHIME, 1.2f, 0.55f);
        put(Sfx.HP_LOSS, SoundEvents.PLAYER_HURT, 1.0f, 0.60f);
        // ★ 击飞落地：MC 原版「从高处落地」的摔落音效（entity.player.big_fall）
        put(Sfx.LAND_SHAKE, SoundEvents.PLAYER_BIG_FALL, 1.0f, 1.0f);
    }

    private static void put(Sfx key, SoundEvent sound, float pitch, float volume) {
        VOICES.put(key, new Voice(sound, pitch, volume));
        BOUND.put(key, Boolean.FALSE);
    }

    /**
     * 绑定真实音频（供后续接入 ogg 使用）。
     *
     * @param key   事件
     * @param sound 注册好的 SoundEvent
     */
    public static void bind(Sfx key, SoundEvent sound) {
        Voice old = VOICES.get(key);
        float pitch = old != null ? old.pitch() : 1f;
        float volume = old != null ? old.volume() : 1f;
        VOICES.put(key, new Voice(sound, pitch, volume));
        BOUND.put(key, Boolean.TRUE);
    }

    /** 绑定并自定义音高/音量 */
    public static void bind(Sfx key, SoundEvent sound, float pitch, float volume) {
        VOICES.put(key, new Voice(sound, pitch, volume));
        BOUND.put(key, Boolean.TRUE);
    }

    /** 该事件最终实际音量（已乘总倍率），用于排查 */
    public static float effectiveVolume(Sfx key) {
        Voice v = VOICES.get(key);
        return v == null ? -1f : v.volume() * MASTER_VOLUME;
    }

    /** 该事件是否已绑定真实音频 */
    public static boolean isBound(Sfx key) {
        return Boolean.TRUE.equals(BOUND.get(key));
    }

    /** 用默认参数播放 */
    public static void play(Sfx key) {
        Voice v = VOICES.get(key);
        if (v != null) {
            play(v, v.pitch(), v.volume());
            if (key == Sfx.HIT_LIGHT || key == Sfx.HIT_HEAVY) {
                playVanilla(SoundEvents.PLAYER_HURT, 1.0f, key == Sfx.HIT_HEAVY ? 1.15f : 1.00f);
            }
        }
    }

    /** 指定音高播放（例如骰子滚动时音高递增） */
    public static void play(Sfx key, float pitch) {
        Voice v = VOICES.get(key);
        if (v != null) {
            play(v, pitch, v.volume());
            if (key == Sfx.HIT_LIGHT || key == Sfx.HIT_HEAVY) {
                playVanilla(SoundEvents.PLAYER_HURT, 1.0f, key == Sfx.HIT_HEAVY ? 1.15f : 1.00f);
            }
        }
    }
    // ------------------------------------------------------------------
    // 真实音频
    // ------------------------------------------------------------------

    private static boolean boundReal;

    /** 绑定模组自带的 10 个星斗场音效（注册完成后调用一次） */
    public static void bindReal() {
        if (boundReal) {
            return;
        }
        boundReal = true;
        try {
            var m = com.besson.dice_game.DiceGameMod.class;
            bindH(m, "SND_INTRO", Sfx.INTRO, 1f, 1.0f);
            bindH(m, "SND_READY", Sfx.READY, 1f, 1.0f);
            bindH(m, "SND_DICE_ROLL", Sfx.DICE_ROLL, 1f, 1.0f);
            // 星斗场骰出 6 点：MC 原版紫水晶块破坏音效，最高音调（2.0f）
            // ★ 2026-12：用户要求骰 6 音效更响。原 1.4f × 总线 0.5 = 实际 0.70，偏弱；
            //   提到 2.4f × 总线 0.5 = 实际 1.20（只改这一条，不动 MASTER_VOLUME 总线）
            bind(Sfx.DICE_MAX, SoundEvents.AMETHYST_BLOCK_BREAK, 2.0f, 2.4f);
            bindH(m, "SND_KNOCKBACK", Sfx.KNOCKBACK, 1f, 1.0f);
            // ★ 击飞落地不再用自备的 arena/land_shake.ogg，改成 MC 原版从高处落地的摔落音效
            bind(Sfx.LAND_SHAKE, SoundEvents.PLAYER_BIG_FALL, 1.0f, 1.0f);
            bindH(m, "SND_CARD_USE", Sfx.CARD_PLAY, 1f, 1.0f);
            bindH(m, "SND_RESULT", Sfx.RESULT, 1f, 1.0f);
            bindH(m, "SND_VICTORY", Sfx.VICTORY, 1f, 1.0f);
            bindH(m, "SND_DODGE", Sfx.DODGE, 1f, 1.0f);
            // 轻击 / 重击：直接调用 MC 原版普通攻击与暴击音效（不复制原版音频资源）
            bind(Sfx.HIT_LIGHT, SoundEvents.PLAYER_ATTACK_STRONG, 1.0f, 1.20f);
            bind(Sfx.HIT_HEAVY, SoundEvents.PLAYER_ATTACK_CRIT, 1.0f, 1.35f);
            com.besson.dice_game.DiceGameMod.LOGGER.info("[星斗场] 音效已绑定");
        } catch (Throwable t) {
            com.besson.dice_game.DiceGameMod.LOGGER.warn("[星斗场] 音效绑定失败", t);
        }
    }

    private static void bindH(Class<?> mod, String field, Sfx sfx, float pitch, float volume) {
        try {
            Object h = mod.getField(field).get(null);
            SoundEvent ev = (SoundEvent) h.getClass().getMethod("get").invoke(h);
            if (ev != null) {
                bind(sfx, ev, pitch, volume);
            }
        } catch (Exception ignored) {
        }
    }

    private static SimpleSoundInstance bgm;

    /** 当前正在播的 BGM 事件（用于按维度/昼夜换曲） */
    private static SoundEvent bgmEvent;

    /**
     * BGM 走哪个音量分类。
     *
     * <p>必须留在 {@link net.minecraft.sounds.SoundSource#MUSIC}：玩家关掉音乐、改成自己放歌时，
     * 星斗场不该硬塞一段 BGM 进来（用户明确要求）。BGM 的响度靠 {@link #BGM_VOLUME} 调，
     * 不能靠改分类去绕过音乐滑块。</p>
     */
    private static final net.minecraft.sounds.SoundSource BGM_SOURCE = net.minecraft.sounds.SoundSource.MUSIC;

    /** 上次开播的时刻（毫秒），用于给流式音频留启动时间 */
    private static long bgmStartedAt;

    /** 上次尝试开播的时刻（毫秒），避免每帧重试 */
    private static long bgmLastTry;

    private static long bgmLastGuard;

    /** 守卫检查间隔（毫秒）。原来按「每 10 帧」算，实际是每秒 6~20 次，太密 */
    private static final long GUARD_INTERVAL_MS = 500L;

    /** 刚开播这段时间内不判「死了」（流式音频要几帧才进 engine） */
    private static final long START_GRACE_MS = 2500L;

    /** 两次自动重试之间的最小间隔 */
    private static final long RETRY_INTERVAL_MS = 3000L;

    /**
     * 客户端是否夜晚（§127 修「夜晚 BGM 不生效」）。
     *
     * <p>不能用 {@link net.minecraft.world.level.Level#isDay()}：它读的是 {@code skyDarken}，
     * 而客户端只在 {@code ClientLevel} 构造时算过一次（源码实证：{@code ClientLevel} 里唯一
     * 一处 {@code updateSkyBrightness()} 在构造函数里），之后天色变了也不会刷新 ——
     * 于是「白天进场 → 永远 isDay()==true → 夜晚曲永远选不到」。</p>
     *
     * <p>改用世界时间：13000~23000 之间算夜晚（原版日落 12000、日出 23000 附近）。</p>
     */
    private static boolean isClientNight() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return false;
        }
        long t = mc.level.getDayTime() % 24000L;
        return t >= 13000L && t < 23000L;
    }

    /**
     * 玩家所在位置是否「冷到能下雪」（寒冷群系判定）。
     *
     * <p>用 {@link net.minecraft.world.level.biome.Biome#coldEnoughToSnow(BlockPos)}
     * 而不是 {@code getBaseTemperature() < 0.15}：前者是原版真正用来决定「这里下雪还是下雨」的
     * 判定（1.21.1 实测签名 {@code coldEnoughToSnow(BlockPos)}），语义正好等于「下雪的地方」。
     * 直接比温度会漏掉「基温够低但因高度/季节换算被判定为下雨」的边界情况。</p>
     *
     * <p>取玩家脚下那格：玩家可能站在雪线上下的交界处，脚下才是「他看到的天气」。
     * 玩家为 {@code null}（加载中/界面里）时返回 {@code false}，走兜底曲。</p>
     */
    private static boolean isClientSnowyBiome() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            return false;
        }
        try {
            net.minecraft.core.BlockPos pos = mc.player.blockPosition();
            return mc.level.getBiome(pos).value().coldEnoughToSnow(pos);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 按维度、昼夜与生物群系挑一首 BGM：
     * 末地 → 末地曲；下界 → 下界曲；主世界夜晚 → 夜晚曲；
     * 主世界白天 + 寒冷群系 → 下雪曲；其余（含其他维度、白天非寒冷）→ 通用曲。
     *
     * <p><b>顺序即优先级</b>：夜晚判定必须排在寒冷判定之前 —— 否则「寒冷群系 + 夜晚」
     * 会播下雪曲而不是夜晚曲，与用户「寒冷群系<b>白天</b>播下雪曲」的要求相反。</p>
     *
     * <p>寒冷判定只在主世界生效：下界/末地各自有专属曲目，早在前面就返回了；
     * 其它模组维度（若存在）统一走兜底，避免把「别的维度里恰好冷的群系」误判成下雪场景。</p>
     */
    private static SoundEvent bgmSound() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null) {
            try {
                if (mc.level.dimension() == net.minecraft.world.level.Level.END) {
                    return com.besson.dice_game.DiceGameMod.SND_BGM_END.get();
                }
                if (mc.level.dimension() == net.minecraft.world.level.Level.NETHER) {
                    return com.besson.dice_game.DiceGameMod.SND_BGM_NETHER.get();
                }
                if (mc.level.dimension() == net.minecraft.world.level.Level.OVERWORLD) {
                    // 夜晚优先于寒冷：寒冷群系的夜晚仍用夜晚曲（用户明确「寒冷群系白天」）
                    if (isClientNight()) {
                        return com.besson.dice_game.DiceGameMod.SND_BGM_NIGHT.get();
                    }
                    if (isClientSnowyBiome()) {
                        return com.besson.dice_game.DiceGameMod.SND_BGM_SNOW.get();
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return com.besson.dice_game.DiceGameMod.SND_BGM.get();
    }

    /** 开始循环 BGM */
    /**
     * ★ 2026-12：星斗场是否真的处于激活状态。
     *
     * <p>BGM 泄漏的根因是「开播」与「界面在场」完全解耦：开战包一到就起 BGM，
     * 之后哪怕界面被关掉 / 玩家死亡重生 / 会话早已结束，都没有任何一处会再管它
     * （{@code tickBgmGuard} 只在 {@code ArenaScreen#tick} 里跑，界面没了就没人调）。</p>
     *
     * <p>现在把这条闸门补上：界面实例在场 + 玩家活着 + 还在世界里，三者缺一就不许播 / 立刻停。</p>
     */
    public static boolean arenaActive() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.player == null) {
            return false;
        }
        if (!mc.player.isAlive() || mc.player.isDeadOrDying()) {
            return false;   // 死亡 / 重生中：一律强制停
        }
        return ArenaScreen.active() != null;
    }

    /** 开始循环 BGM（星斗场不在激活状态时一律不播） */
    public static void startBgm() {
        if (!arenaActive()) {
            return;
        }
        if (bgm != null) {
            return;
        }
        long now = System.currentTimeMillis();
        bgmLastTry = now;
        try {
            SoundEvent ev = bgmSound();
            if (ev == null) {
                com.besson.dice_game.DiceGameMod.LOGGER.warn("[星斗场] BGM 事件为空，跳过播放");
                return;
            }
            Minecraft mc = Minecraft.getInstance();
            // 压掉原版背景音乐（只动 MusicManager 自己的那一首，不去批量停 MUSIC 分类）
            try {
                mc.getMusicManager().stopPlaying();
            } catch (Throwable ignored) {
            }
            bgmEvent = ev;
            // BGM 不再乘 MASTER_VOLUME（那是星斗场音效专用的总线），
            // 直接吃音乐滑块×BGM_VOLUME，等于「原版音乐的正常响度」。
            float vol = BGM_VOLUME;
            bgm = new SimpleSoundInstance(ev.getLocation(), BGM_SOURCE,
                    vol, 1f, net.minecraft.util.RandomSource.create(),
                    true, 0, net.minecraft.client.resources.sounds.SoundInstance.Attenuation.NONE, 0, 0, 0, true);
            mc.getSoundManager().play(bgm);
            bgmStartedAt = now;
            com.besson.dice_game.DiceGameMod.LOGGER.info(
                    "[星斗场] BGM 开始 {} 分类={} 音量={}（主音量={} 音乐滑块={}）",
                    ev.getLocation(), BGM_SOURCE, vol,
                    mc.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.MASTER),
                    mc.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.MUSIC));
        } catch (Throwable t) {
            com.besson.dice_game.DiceGameMod.LOGGER.warn("[星斗场] BGM 播放失败", t);
        }
    }

    /**
     * 星斗场期间维持 BGM（由 {@code ArenaScreen#render} 每帧调用，内部按毫秒限流）。
     *
     * <p>§128 起<b>曲目只在进场那一刻判定一次</b>（用户裁定：这样最省开销）。这里只负责
     * 两件事：没播起来就重试、被原版音乐管理器掐掉就重播。不再做「昼夜/维度变了换曲」，
     * 中途跨过日出/日落也不会换歌。</p>
     */
    public static void tickBgmGuard() {
        // ★ 2026-12：星斗场不在激活状态（界面没了 / 玩家死亡重生 / 退出世界）→ 强制停 BGM，
        //   绝不允许 BGM 泄漏到死亡重生之后或下一场战斗里。
        if (!arenaActive()) {
            if (bgm != null) {
                com.besson.dice_game.DiceGameMod.LOGGER.info(
                        "[星斗场] 星斗场已不在激活状态，强制停止 BGM");
            }
            stopBgm();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - bgmLastGuard < GUARD_INTERVAL_MS) {
            return;
        }
        bgmLastGuard = now;
        try {
            Minecraft mc = Minecraft.getInstance();
            // 压制原版背景音乐：每 500ms 拉一次即可（只动 MusicManager 自己那一首，
            // 不碰 MUSIC 分类，所以不会把我们的 BGM 一起掐掉）
            try {
                mc.getMusicManager().stopPlaying();
            } catch (Throwable ignored) {
            }
            if (bgm == null) {
                if (now - bgmLastTry < RETRY_INTERVAL_MS) {
                    return;
                }
                startBgm();
                return;
            }
            // 刚开播先给流式音频一点时间，别急着判死
            if (now - bgmStartedAt < START_GRACE_MS) {
                return;
            }
            if (!mc.getSoundManager().isActive(bgm)) {
                if (now - bgmLastTry < RETRY_INTERVAL_MS) {
                    return;
                }
                com.besson.dice_game.DiceGameMod.LOGGER.info("[星斗场] BGM 失去活动状态，重播");
                bgm = null;
                startBgm();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 停止 BGM */
    public static void stopBgm() {
        if (bgm == null) {
            return;
        }
        Minecraft.getInstance().getSoundManager().stop(bgm);
        com.besson.dice_game.DiceGameMod.LOGGER.info("[星斗场] BGM 停止");
        bgm = null;
        bgmEvent = null;
    }

    /** 当前 BGM 是否仍在响（排查用） */
    public static boolean isBgmActive() {
        return bgm != null && Minecraft.getInstance().getSoundManager().isActive(bgm);
    }

    /** 当前 BGM 的事件 id（排查用），没有则 null */
    public static String bgmName() {
        return bgmEvent == null ? null : bgmEvent.getLocation().toString();
    }

    /** 手动开/关 BGM，返回一句给玩家看的状态说明 */
    public static String debugToggle() {
        if (bgm != null) {
            stopBgm();
            return "BGM 已手动停止";
        }
        startBgm();
        Minecraft mc = Minecraft.getInstance();
        return "BGM 已尝试播放：" + bgmName() + "  实际在响=" + isBgmActive()
                + "  音量=" + BGM_VOLUME
                + "  主音量=" + mc.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.MASTER)
                + "  音乐滑块=" + mc.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.MUSIC);
    }

    private static void play(Voice v, float pitch, float volume) {
        if (v.sound() == null) {
            return;
        }
        playVanilla(v.sound(), pitch, volume);
    }

    private static void playVanilla(SoundEvent sound, float pitch, float volume) {
        if (sound == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.getSoundManager() == null) {
            return;
        }
        // 星斗场音效整体音量倍率（0.5 = 降低一半，1.5 = 提高 50%）
        mc.getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, volume * MASTER_VOLUME));
    }
    /** 星斗场音效总音量倍率 */
    public static float MASTER_VOLUME = 0.5f;

    /** BGM 音量：直接是「原版音乐的响度」= 1.0，再乘玩家的音乐滑块（§124 回调） */
    public static float BGM_VOLUME = 1.0f;
}
