package com.besson.dice_game.mobeffect;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.util.GameClock;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 「可叠加、每份独立计时」的效果（狂暴 / 王之力 / 浑身是劲）。
 *
 * <p>原版一个实体对同一种 {@code MobEffect} 只有一条 {@code MobEffectInstance}，重复施加只会刷新时长或抬等级，
 * 名字也只能变成「狂暴 Ⅱ」。用户要求「每次单独作为效果，名字是 狂暴1 / 狂暴2」，所以每个槽位都注册成
 * <b>独立的效果条目</b>（{@code rage_1 … rage_9}、{@code kings_power_1 …}、{@code vigor_1 …}），
 * HUD 上各占一行、各自倒计时。</p>
 *
 * <ul>
 *   <li>每份挂一个独立 id 的 {@link AttributeModifier}（方案 B），加成精确到份；</li>
 *   <li>每份记自己的到期时间（毫秒）存玩家 {@code persistentData}，跨维度 / 重连不丢；</li>
 *   <li>到期由 {@code SessionSweeper} 的 20 tick 清扫顺带处理，<b>不新增 tick</b>；</li>
 *   <li>显示效果只负责「名字 + 图标 + 那一条的倒计时」，不带任何属性修饰符。</li>
 * </ul>
 *
 * <p>「浑身是劲」需要<b>两条</b>属性（移速 + 攻击力），所以每份的修饰符从一个变成一组：
 * {@code vigor_7} 挂攻击、{@code vigor_7_1} 挂移速。属性配方集中在 {@link #attrs(String)}，
 * 加新 buff 只需要在那里加一个 {@code case} + 在 {@code DiceGameMod} 加一组槽位。</p>
 */
public final class BuffStacks {

    /** 每种 buff 最多叠几份（也是槽位数量）：§68 用户定为 9 */
    public static final int MAX = 9;

    public static final String KEY_RAGE = "rage";
    public static final String KEY_KINGS = "kings_power";
    public static final String KEY_VIGOR = "vigor";
    public static final String KEY_INSPIRE = "inspire";

    /** 王之力：每份攻击 +5 */
    public static final double KINGS_ATTACK = 5.0;
    /** 狂暴：每份攻击 +3、受伤 +1 */
    public static final double RAGE_ATTACK = 3.0;
    /** 浑身是劲：每份攻击 +2、移速 +0.01（C4 用户口径） */
    public static final double VIGOR_ATTACK = 2.0;
    public static final double VIGOR_SPEED = 0.01;
    /** 鼓舞：每份攻击 +2（120s） */
    public static final double INSPIRE_ATTACK = 2.0;

    // ★ 2026-11-18：时长口径由毫秒改为游戏 tick（1 tick = 50ms 名义换算）。
    //   原因：本模组时钟用于「冷却倒计时」，必须跟 getGameTime() 走，否则 /tick sprint
    //   或服务器掉帧时 buff 到期速度会和游戏世界脱节。90s = 1800 tick、60s = 1200 tick。
    public static final long KINGS_TICKS = 1800L;   // §69：用户改为 90 秒
    public static final long RAGE_TICKS = 1200L;    // 60 秒
    /** 雪糕给的「浑身是劲」：90 秒（C4） */
    public static final long VIGOR_TICKS = 1800L;
    /** 喷溅型力量药水给的「鼓舞」：120 秒 */
    public static final long INSPIRE_TICKS = 2400L;

    /** 全部「可叠加」buff 的 key：清扫 / 对账 / 死亡清理统一遍历这一份 */
    private static final List<String> KEYS = List.of(KEY_RAGE, KEY_KINGS, KEY_VIGOR, KEY_INSPIRE);

    private static final String PREFIX = "dice_game_stacks_";
    private static final AtomicLong SEQ = new AtomicLong();

    private BuffStacks() {
    }

    /** 一种属性配方：挂在哪个属性上、每份加多少 */
    public record Attr(Holder<Attribute> attribute, double amount) {
    }

    /** 一份：到期时间 + 它自己的修饰符 id（可能多条）+ 占用哪个效果槽位（1 基） */
    private record Entry(long until, List<String> ids, int slot) {
    }

    /**
     * 某种 buff 的属性配方。
     *
     * <p>顺序有意义：第 i 条对应修饰符 id {@code <key>_<seq>} （i=0）或 {@code <key>_<seq>_<i>}（i&gt;0），
     * 摘除时按同一顺序还原，不依赖 NBT 里存了哪个属性。</p>
     */
    private static List<Attr> attrs(String key) {
        return switch (key) {
            case KEY_RAGE -> List.of(new Attr(Attributes.ATTACK_DAMAGE, RAGE_ATTACK));
            case KEY_KINGS -> List.of(new Attr(Attributes.ATTACK_DAMAGE, KINGS_ATTACK));
            case KEY_VIGOR -> List.of(new Attr(Attributes.ATTACK_DAMAGE, VIGOR_ATTACK),
                    new Attr(Attributes.MOVEMENT_SPEED, VIGOR_SPEED));
            case KEY_INSPIRE -> List.of(new Attr(Attributes.ATTACK_DAMAGE, INSPIRE_ATTACK));
            default -> List.of();
        };
    }

    /** 第 {@code index} 条修饰符的 id（不含命名空间） */
    private static String modifierId(String key, long seq, int index) {
        return index == 0 ? key + "_" + seq : key + "_" + seq + "_" + index;
    }

    // ------------------------------------------------------------------ 查询

    /** 当前有几份（自动忽略已过期的；统一使用 GameClock.now() 消除跨维时钟偏差） */
    public static int count(Player player, String key) {
        if (player == null || player.level().isClientSide()) {
            return 0;
        }
        long now = GameClock.now();
        int n = 0;
        for (Entry e : read(player, key)) {
            if (e.until() > now) {
                n++;
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ 增加

    /**
     * 加一份：挑一个没被占用的槽位，给它自己的效果 + 自己的属性修饰符。
     *
     * @return 是否加上（9 个槽位都占着、或拿不到属性实例时返回 false）
     */
    public static boolean add(ServerPlayer player, String key, long durationTicks) {
        List<Attr> spec = attrs(key);
        if (spec.isEmpty()) {
            return false;
        }
        com.besson.dice_game.util.SessionSweeper.arm();
        sweep(player);
        List<Entry> entries = read(player, key);
        int slot = freeSlot(entries);
        if (slot == 0) {
            return false;
        }
        // 先确认每条属性都拿得到实例，避免只挂上一半（比如攻击加了、移速没加）
        for (Attr a : spec) {
            if (player.getAttribute(a.attribute()) == null) {
                return false;
            }
        }
        long seq = SEQ.incrementAndGet();
        List<String> ids = new ArrayList<>(spec.size());
        for (int i = 0; i < spec.size(); i++) {
            Attr a = spec.get(i);
            String id = modifierId(key, seq, i);
            player.getAttribute(a.attribute()).addTransientModifier(new AttributeModifier(
                    ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, id),
                    a.amount(), AttributeModifier.Operation.ADD_VALUE));
            ids.add(id);
        }
        entries.add(new Entry(GameClock.now() + durationTicks, List.copyOf(ids), slot));
        write(player, key, entries);
        // 这一份自己的效果：HUD 上单独一行，名字是「狂暴 N」
        // 狂暴 / 王之力 / 浑身是劲 / 鼓舞均已具备自定义粒子，关闭原版药水粒子（保留 HUD 图标）
        int ticks = (int) Math.max(1L, durationTicks);
        boolean visible = false;
        player.addEffect(new MobEffectInstance(slotEffect(key, slot), ticks, 0, false, visible, true));
        return true;
    }

    // ------------------------------------------------------------------ 到期

    /** 清掉该玩家所有已过期的那几份（修饰符 + 那一条效果一起摘） */
    public static void sweep(ServerPlayer player) {
        sweep(player, GameClock.now());
    }

    /**
     * ★ 2026-11-18 优化：批量清扫时由调用方提供整轮共用的 {@code now}，
     * 避免「每个玩家各读一次游戏时钟」。
     *
     * <p>时钟口径由本类决定（{@code getGameTime()}），调用方不需要知道该传哪个钟 ——
     * 既省了重复读取，也没有把「传错口径」的风险交出去。</p>
     */
    public static void sweep(ServerPlayer player, long now) {
        for (String key : KEYS) {
            List<Entry> entries = read(player, key);
            if (entries.isEmpty()) {
                continue;
            }
            List<Entry> alive = new ArrayList<>(entries.size());
            boolean removed = false;
            for (Entry e : entries) {
                if (e.until() > now) {
                    alive.add(e);
                } else {
                    strip(player, key, e);
                    player.removeEffect(slotEffect(key, e.slot()));
                    removed = true;
                }
            }
            if (removed) {
                write(player, key, alive);
            }
        }
    }

    /**
     * 把「摆在玩家身上、但没有活着的记录支撑」的属性修饰符清掉。
     *
     * <p>疾病场景：某一份因为游戏重启 / 异常退出 / 旧版数据没被
     * {@link #sweep} 拿到，效果图标没了但 +5 攻击还挂着（实测出现过「空手 6 点伤害」）。
     * 这里反过来以「NBT 里还活着的 id」为准，多出来的一律摘掉。</p>
     */
    public static void reconcile(ServerPlayer player) {
        long now = GameClock.now();
        java.util.Set<String> alive = new java.util.HashSet<>();
        for (String key : KEYS) {
            for (Entry e : read(player, key)) {
                if (e.until() > now) {
                    alive.addAll(e.ids());
                }
            }
        }
        int removed = 0;
        for (String key : KEYS) {
            for (Attr a : attrs(key)) {
                AttributeInstance instance = player.getAttribute(a.attribute());
                if (instance == null) {
                    continue;
                }
                java.util.List<AttributeModifier> orphans = new ArrayList<>();
                for (AttributeModifier mod : instance.getModifiers()) {
                    ResourceLocation rl = mod.id();
                    if (!rl.getNamespace().equals(DiceGameMod.MOD_ID)) {
                        continue;
                    }
                    if (!rl.getPath().startsWith(key + "_")) {
                        continue;
                    }
                    if (!alive.contains(rl.getPath())) {
                        orphans.add(mod);
                    }
                }
                for (AttributeModifier mod : orphans) {
                    instance.removeModifier(mod.id());
                }
                removed += orphans.size();
            }
        }
        if (removed > 0) {
            DiceGameMod.LOGGER.warn("[叠加 buff] 清理了 {} 个失效修饰符：{}", removed, player.getName().getString());
        }
    }

    /**
     * 清扫全服在线玩家（由 SessionSweeper 每 20 tick 调一次）。
     *
     * <p>★ 2026-11-18 优化：整轮只取一次游戏时钟，再逐个玩家复用。</p>
     */
    public static void sweepAll(MinecraftServer server) {
        if (server == null) {
            return;
        }
        long now = GameClock.now();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            sweep(player, now);
        }
    }

    /**
     * 全服还有没有活着的叠加记录（给清扫器的空闲自停闸门判断「还有活要扫吗」）。
     *
     * <p>只做 NBT 列表是否为空的存在性判断，不解析内容，代价远小于 {@link #sweep}。</p>
     */
    public static boolean anyActive(MinecraftServer server) {
        if (server == null) {
            return false;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            for (String key : KEYS) {
                if (!read(player, key).isEmpty()) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 玩家死亡 / 退出：修饰符与全部槽位效果一起清干净 */
    public static void clearAll(ServerPlayer player) {
        for (String key : KEYS) {
            for (Entry e : read(player, key)) {
                strip(player, key, e);
            }
            write(player, key, List.of());
            for (int slot = 1; slot <= MAX; slot++) {
                player.removeEffect(slotEffect(key, slot));
            }
        }
    }

    // ------------------------------------------------------------------ 内部

    private static int freeSlot(List<Entry> entries) {
        boolean[] used = new boolean[MAX + 1];
        for (Entry e : entries) {
            if (e.slot() >= 1 && e.slot() <= MAX) {
                used[e.slot()] = true;
            }
        }
        for (int i = 1; i <= MAX; i++) {
            if (!used[i]) {
                return i;
            }
        }
        return 0;
    }

    /** 槽位 → 注册好的那个独立效果 */
    private static Holder<MobEffect> slotEffect(String key, int slot) {
        int index = Math.max(1, Math.min(MAX, slot)) - 1;
        return switch (key) {
            case KEY_RAGE -> DiceGameMod.RAGE_SLOTS.get(index);
            case KEY_KINGS -> DiceGameMod.KINGS_SLOTS.get(index);
            case KEY_VIGOR -> DiceGameMod.VIGOR_SLOTS.get(index);
            case KEY_INSPIRE -> DiceGameMod.INSPIRE_SLOTS.get(index);
            default -> DiceGameMod.RAGE_SLOTS.get(index);
        };
    }

    /** 摘掉一份的修饰符（按属性配方的顺序还原 id） */
    private static void strip(ServerPlayer player, String key, Entry entry) {
        List<Attr> spec = attrs(key);
        List<String> ids = entry.ids();
        for (int i = 0; i < ids.size() && i < spec.size(); i++) {
            AttributeInstance instance = player.getAttribute(spec.get(i).attribute());
            if (instance != null) {
                instance.removeModifier(ResourceLocation.fromNamespaceAndPath(
                        DiceGameMod.MOD_ID, ids.get(i)));
            }
        }
    }

    private static List<Entry> read(Player player, String key) {
        String raw = player.getPersistentData().getString(PREFIX + key);
        if (raw.isEmpty()) {
            return new ArrayList<>();
        }
        List<Entry> out = new ArrayList<>();
        for (String part : raw.split(";")) {
            String[] bits = part.split("\\|");
            if (bits.length < 3) {
                continue;
            }
            try {
                // 一份可能挂多条修饰符（浑身是劲 = 攻击 + 移速），用逗号串起来存
                out.add(new Entry(Long.parseLong(bits[0]), List.of(bits[1].split(",")),
                        Integer.parseInt(bits[2])));
            } catch (NumberFormatException ignored) {
                // 坏数据直接丢弃
            }
        }
        return out;
    }

    private static void write(Player player, String key, List<Entry> entries) {
        if (entries.isEmpty()) {
            player.getPersistentData().remove(PREFIX + key);
            return;
        }
        StringBuilder sb = new StringBuilder(entries.size() * 28);
        for (Entry e : entries) {
            if (!sb.isEmpty()) {
                sb.append(';');
            }
            sb.append(e.until()).append('|').append(String.join(",", e.ids())).append('|').append(e.slot());
        }
        player.getPersistentData().putString(PREFIX + key, sb.toString());
    }
}
