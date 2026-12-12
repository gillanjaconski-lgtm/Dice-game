package com.besson.dice_game.chip;

import java.util.Map;

import com.besson.dice_game.seal.SealDef;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;

/**
 * 筹码印记：存在<b>玩家身上</b>，按<b>语义名</b>分键（<b>不</b>按筹码 id）。
 *
 * <h2>2026-11-17 用户裁定：「这样，印记改为跟随玩家。」</h2>
 *
 * <p>改动前的键是筹码 id（{@code "tech_surge"}），语义是「跟随筹码」：卸下再装回同一个
 * 筹码保留，换成另一个筹码读不到。用户把口径改成「跟随玩家」后，键变成<b>语义名</b>
 * （{@code "reset"}），含义有三层：</p>
 *
 * <ul>
 *   <li>印记是<b>玩家自己的资源</b>，与筹码解耦：卸下筹码 → 印记保留；重新装上 → 还在；</li>
 *   <li>同一语义的印记<b>跨筹码共享一个池子</b>。将来若有别的筹码也产生「重置」印记，
 *       它们累加在同一个 {@link #KEY_RESET} 键上，不会各算各的；</li>
 *   <li>反过来，<b>消耗条件不再绑定筹码</b>——「重置」印记即使卸下潮涌引擎也能生效
 *       （用户 2026-11-17：「重置印记即使卸下潮涌引擎也能生效，这是允许的」）。</li>
 * </ul>
 *
 * <p>⚠ 语义变化的关键点：<b>旧键 {@code "tech_surge"} 里的值不会被自动迁移</b>。
 * 旧存档里攒下的印记在新版本读不到（键名不同），等价于「升级后印记归零」。
 * 不做搬迁的理由：旧值挂在筹码 id 上，而新语义下「这层印记是谁给的」已经不存在，
 * 硬搬等于凭空给玩家一层「重置」——与用户「印记是玩家资源」的口径不一致。
 * 印记上限只有 1 层、且是「开一次技能就补满」的东西，丢失代价可以忽略。</p>
 *
 * <h2>为什么不用 {@code RoleSeals}</h2>
 *
 * <p>{@link com.besson.dice_game.data.RoleSeals} 的存储载体是
 * <b>技能卡的 {@code ROLE_SEALS} DataComponent</b>（{@code RoleSeals#set} 内部
 * {@code RoleEquip.set(player, updated)} 写回卡物品），语义是「印记跟随技能卡」。</p>
 *
 * <p>而筹码的「装配」只是把筹码 <b>id 字符串</b>存进玩家身上的 NBT 列表
 * （{@link ChipLoadout#equippedIds} → {@code dice_game_chip_loadout} 的 StringList），
 * <b>不持有 ItemStack</b>：{@code ChipItem} 是 {@code stacksTo(1)}，装配时物品已被
 * {@code takeFromInventory} 从背包扣掉，卸下时才由 {@code unequip} 重新发一个
 * {@code ChipItem.of(def)} 新实例。</p>
 *
 * <p>结论：筹码<b>根本没有一张「卡」可以挂印记</b> —— 卸下时那个 ItemStack 是当场新建的，
 * 装配期间压根不存在。所以筹码印记只能存在<b>玩家</b>身上。这一点在改成「跟随玩家」后
 * 更加顺理成章：既然语义就是「玩家资源」，那就该存在玩家身上。</p>
 *
 * <h2>存储格式</h2>
 *
 * <pre>
 * player.persistentData["dice_game_chip_seals"] : CompoundTag
 *   └─ "reset" : int   ← 「重置」印记层数（写 0 = 删键）
 * </pre>
 *
 * <p>为什么用<b>一个</b>根 CompoundTag 而不是「每印记一个平铺键」
 * （{@code dice_game_chip_seal_reset}）：{@link #clearAll} 需要能一次清干净，
 * 平铺键做不到（只能按前缀遍历），而且印记一多，玩家 NBT 顶层会被塞满。</p>
 *
 * <h2>上限</h2>
 *
 * <p>各印记的语义上限不同（「重置」= 1，将来「龙鳞」= 4），所以 {@link #add} 的
 * {@code cap} 由<b>调用方</b>传；{@link #set}/{@link #add} 只做
 * 「非负 + 不超过 {@link #MAX_LAYERS}」的物理保护（防脏数据），不做语义上限。
 * 语义上限的正规来源是 {@link SealDef#cap()}。</p>
 *
 * <h2>死亡规则</h2>
 *
 * <p>死亡<b>默认不清零</b>：{@link com.besson.dice_game.data.PlayerDataKeep}
 * 在 {@code PlayerEvent.Clone} 里把整棵 {@code persistentData} 合并到新实体，
 * 本类的根标签因此原样跟过去。用户 2026-11-17：「重置印记死亡不清零」——
 * 与这条默认行为一致，<b>不需要任何额外代码</b>。</p>
 *
 * <p>将来若有「死亡清零」的印记，在重生事件里调 {@link #clearOnDeath(ServerPlayer)}，
 * 它只清 {@link SealDef#clearOnDeath()} 为真的那些键，不会误伤「重置」。</p>
 */
public final class ChipSeals {

    /** 玩家 {@code persistentData} 里存放全部筹码印记的根键 */
    private static final String ROOT = "dice_game_chip_seals";

    /**
     * 单个印记层数的物理上限（防脏数据/溢出，<b>不是</b>语义上限）。
     *
     * <p>与 {@code RoleSeals.MAX_LAYERS} <b>同值同口径</b>（2026-11-19 用户要求「永久成长类不设上限」，
     * 两边一起从 {@code 9999} 提到 {@link Integer#MAX_VALUE}{@code - 1}，保留 1 级余量防 {@code +delta} 溢出）。
     * 语义上限（如「重置」=1 / 「护盾」=1）由调用方传 {@code cap} 兜底，这里只是「存档被改坏时不要把 int 撑爆」的硬闸。</p>
     */
    public static final int MAX_LAYERS = Integer.MAX_VALUE - 1;

    /**
     * 「重置」印记的<b>语义名</b>键（<b>不是</b>筹码 id）。
     *
     * <p>值 {@code "reset"} 与 {@link SealDef#RESET} 的 {@code key} 必须一致——
     * 前者是存储键，后者是定义表里的图标 / 上限 / 死亡规则，两者靠这个字符串对齐。
     * 改动任一处都要同步另一处（{@link SealDef#byKey} 是唯一的关联点）。</p>
     */
    public static final String KEY_RESET = "reset";

    private ChipSeals() {
    }

    // ------------------------------------------------------------------
    // 基础读写
    // ------------------------------------------------------------------

    /** 读取某个<b>语义</b>印记的层数；没有这个键 → 0。 */
    public static int get(ServerPlayer player, String sealKey) {
        if (player == null || sealKey == null || sealKey.isEmpty()) {
            return 0;
        }
        CompoundTag data = player.getPersistentData();
        if (!data.contains(ROOT, Tag.TAG_COMPOUND)) {
            return 0;
        }
        int value = data.getCompound(ROOT).getInt(sealKey);
        return Math.max(0, Math.min(MAX_LAYERS, value));
    }

    /**
     * 设置某个<b>语义</b>印记的层数。
     *
     * <p>写 0 = <b>删掉这个键</b>（保持 NBT 干净）；根标签因此变空时把根键一起删掉，
     * 于是「一个印记都没有」和「从没有过印记」在存档里是同一个状态。</p>
     *
     * <p>值没变时直接返回，不重建 NBT —— 与 {@code RoleSeals#set} 同一考虑：
     * 避免每次 set 都产生一次「脏标记 + 可能的同步」。</p>
     */
    public static void set(ServerPlayer player, String sealKey, int layers) {
        if (player == null || sealKey == null || sealKey.isEmpty()) {
            return;
        }
        int clamped = Math.max(0, Math.min(MAX_LAYERS, layers));
        CompoundTag data = player.getPersistentData();
        CompoundTag seals = data.contains(ROOT, Tag.TAG_COMPOUND)
                ? data.getCompound(ROOT)
                : new CompoundTag();
        if (seals.getInt(sealKey) == clamped) {
            return;   // 值没变，不写
        }
        if (clamped == 0) {
            seals.remove(sealKey);
        } else {
            seals.putInt(sealKey, clamped);
        }
        if (seals.isEmpty()) {
            data.remove(ROOT);
        } else {
            data.put(ROOT, seals);
        }
    }

    /**
     * 累加（带上限）。返回累加后的层数。
     *
     * <p>{@code cap} 由调用方给（「重置」= {@link SealDef#RESET} 的 {@code cap} = 1）；
     * {@code delta} 可为负。结果钳在 {@code [0, min(cap, MAX_LAYERS)]}。</p>
     */
    public static int add(ServerPlayer player, String sealKey, int delta, int cap) {
        int limit = Math.max(0, Math.min(MAX_LAYERS, cap));
        int now = Math.max(0, Math.min(limit, get(player, sealKey) + delta));
        set(player, sealKey, now);
        return now;
    }

    /** 按定义表累加（上限取 {@link SealDef#cap()}），省得调用方再传一次 cap。 */
    public static int add(ServerPlayer player, SealDef def, int delta) {
        return def == null ? 0 : add(player, def.key(), delta, def.cap());
    }

    /** 清除某个印记（写 0 = 删键）。 */
    public static void clear(ServerPlayer player, String sealKey) {
        set(player, sealKey, 0);
    }

    /** 清除该玩家身上<b>全部</b>印记（整棵根标签删掉）。 */
    public static void clearAll(ServerPlayer player) {
        if (player == null) {
            return;
        }
        player.getPersistentData().remove(ROOT);
    }

    // ------------------------------------------------------------------
    // 同步 / 死亡
    // ------------------------------------------------------------------

    /**
     * 该玩家身上全部印记的快照（<b>语义名 → 层数</b>），只含层数 &gt; 0 的键。
     *
     * <p>给 {@code ChipLayerSync} 推包用。返回不可变 Map，调用方随便遍历。</p>
     */
    public static Map<String, Integer> snapshot(ServerPlayer player) {
        if (player == null) {
            return Map.of();
        }
        CompoundTag data = player.getPersistentData();
        if (!data.contains(ROOT, Tag.TAG_COMPOUND)) {
            return Map.of();
        }
        CompoundTag seals = data.getCompound(ROOT);
        Map<String, Integer> out = new java.util.LinkedHashMap<>();
        for (String key : seals.getAllKeys()) {
            int value = Math.max(0, Math.min(MAX_LAYERS, seals.getInt(key)));
            if (value > 0) {
                out.put(key, value);
            }
        }
        return Map.copyOf(out);
    }

    /**
     * 按定义表清掉「死亡应清零」的印记（{@link SealDef#clearOnDeath()} 为真）。
     *
     * <p><b>调用点</b>：{@code ShieldSealHandler#onDeath}（{@code LivingDeathEvent}，LOWEST，
     * 在取消类监听之后）。死亡后 {@link com.besson.dice_game.data.PlayerDataKeep} 会把整棵
     * {@code persistentData} 合并到新实体，所以必须在死亡当场清，否则护盾会跟到重生后的玩家身上。</p>
     *
     * <p><b>只清「层数存在本类」的印记</b>（{@link SealDef.SealStore#CHIP}）：技能卡印记（{@code ROLE}）
     * 在 {@code RoleSeals} 上，对它调本类的 clear 只会往玩家 NBT 里写一个无意义的 0，真正的层数还在卡上
     * —— 所以必须按 store 分流，不能一律 clear。</p>
     *
     * <p><b>附属键 {@code shield_boost}</b>：它<b>不在</b> {@link SealDef#ALL} 里（只是护盾的内部标志位），
     * 遍历 {@code ALL} 清不到它。若只清 {@code shield} 而留下 {@code shield_boost = 1}，那玩家重生后
     * 再被别人上护盾时会「沿用」旧的潜能标记，与「死亡清零」的口径不符。所以在清护盾时把它的附属键一起清。</p>
     *
     * @return 清掉的键数
     */
    public static int clearOnDeath(ServerPlayer player) {
        if (player == null) {
            return 0;
        }
        int cleared = 0;
        for (SealDef def : SealDef.ALL) {
            if (def.store() != SealDef.SealStore.CHIP) {
                continue;
            }
            if (def.clearOnDeath() && get(player, def.key()) > 0) {
                clear(player, def.key());
                cleared++;
            }
        }
        // 护盾的潜能附属键（不在 ALL 里）随护盾一起清，避免重生后残留旧标记。
        if (SealDef.SHIELD.clearOnDeath() && get(player, "shield_boost") > 0) {
            clear(player, "shield_boost");
            cleared++;
        }
        return cleared;
    }
}
