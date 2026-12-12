package com.besson.dice_game.chip;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.affix.AffixComponent;
import com.besson.dice_game.affix.AffixSnapshot;

import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.item.ItemStack;

/**
 * 筹码装配数据：已装筹码 id 列表 + 购买累积点数。
 *
 * <p>存储：玩家 {@code persistentData} 的两个键
 * {@code dice_game_chip_loadout}（StringList，顺序即槽位顺序）与
 * {@code dice_game_chip_bonus}（int，在筹码商店每买一次 +1，无上限）。
 *
 * <p>槽位：界面一页 7 格，页数不设上限；同一种筹码只能装一枚。
 *
 * <p>点数：初始 6 点 + 星级累计（1 星 +1 / 2 星 +2 / 3 星 +3，共 +6）+ 购买加成。
 */
public final class ChipLoadout {

    public static final String KEY_LOADOUT = "dice_game_chip_loadout";
    /** 与 {@link #KEY_LOADOUT} 按槽位索引一一对应的词条组件列表（CompoundTag List）。 */
    public static final String KEY_AFFIXES = "dice_game_chip_affixes";
    public static final String KEY_BONUS = "dice_game_chip_bonus";

    /** 界面一页显示的槽位数（页数不限，装多少开多少页）。 */
    public static final int PAGE_SLOTS = 7;
    /** 理论槽位上限（= 全部筹码条目数，同种不可重复）。 */
    public static final int MAX_SLOTS = ChipDefs.ALL.size();
    /** 初始点数。 */
    public static final int BASE_POINTS = 6;

    private ChipLoadout() {
    }

    private static CompoundTag data(ServerPlayer player) {
        return player.getPersistentData();
    }

    /** 已装配的筹码定义（按槽位顺序，忽略已失效 id）。 */
    public static List<ChipDef> equipped(ServerPlayer player) {
        List<ChipDef> out = new ArrayList<>();
        for (String id : equippedIds(player)) {
            ChipDef def = ChipDefs.byId(id);
            if (def != null) {
                out.add(def);
            }
        }
        return out;
    }

    public static List<String> equippedIds(ServerPlayer player) {
        ListTag list = data(player).getList(KEY_LOADOUT, Tag.TAG_STRING);
        List<String> out = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            out.add(list.getString(i));
        }
        return out;
    }

    /**
     * 读取玩家当前已装配筹码对应的词条组件列表（与 {@link #equippedIds} 按索引一一对应，供 {@link AffixSnapshot} 汇总）。
     */
    public static List<AffixComponent> equippedComponents(ServerPlayer player) {
        if (player == null) {
            return List.of();
        }
        List<String> ids = equippedIds(player);
        ListTag affixList = data(player).getList(KEY_AFFIXES, Tag.TAG_COMPOUND);
        List<AffixComponent> out = new ArrayList<>(ids.size());
        for (int i = 0; i < ids.size(); i++) {
            AffixComponent comp = i < affixList.size()
                    ? decodeAffix(affixList.getCompound(i))
                    : AffixComponent.EMPTY;
            out.add(comp);
        }
        return out;
    }

    private static CompoundTag encodeAffix(AffixComponent comp) {
        AffixComponent safe = comp == null ? AffixComponent.EMPTY : comp;
        return AffixComponent.CODEC.encodeStart(NbtOps.INSTANCE, safe)
                .result()
                .filter(tag -> tag instanceof CompoundTag)
                .map(tag -> (CompoundTag) tag)
                .orElseGet(CompoundTag::new);
    }

    private static AffixComponent decodeAffix(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) {
            return AffixComponent.EMPTY;
        }
        return AffixComponent.CODEC.parse(NbtOps.INSTANCE, tag)
                .result()
                .orElse(AffixComponent.EMPTY);
    }

    public static void setEquippedIds(ServerPlayer player, List<String> ids) {
        // 保留既有已装筹码的词条映射（如女王临时筹码通过 setEquippedIds 增删自身时，绝不丢失其余筹码词条）
        List<String> prevIds = equippedIds(player);
        List<AffixComponent> prevAffixes = equippedComponents(player);
        Map<String, AffixComponent> preserved = new HashMap<>(prevIds.size());
        for (int i = 0; i < prevIds.size(); i++) {
            preserved.putIfAbsent(prevIds.get(i), i < prevAffixes.size() ? prevAffixes.get(i) : AffixComponent.EMPTY);
        }
        List<String> nextIds = new ArrayList<>(ids.size());
        List<AffixComponent> nextAffixes = new ArrayList<>(ids.size());
        for (String id : ids) {
            if (nextIds.size() >= MAX_SLOTS) {
                break;
            }
            if (ChipDefs.byId(id) != null) {
                nextIds.add(id);
                nextAffixes.add(preserved.getOrDefault(id, AffixComponent.EMPTY));
            }
        }
        saveLoadout(player, nextIds, nextAffixes);
    }

    /**
     * 装配数据的唯一底层写入口：同步落盘筹码 ID 列表与词条组件列表，重算词条快照、筹码常驻属性并同步 HUD/客户端。
     */
    private static void saveLoadout(ServerPlayer player, List<String> ids, List<AffixComponent> affixes) {
        ListTag idList = new ListTag();
        ListTag affixList = new ListTag();
        int count = 0;
        for (int i = 0; i < ids.size(); i++) {
            if (count >= MAX_SLOTS) {
                break;
            }
            String id = ids.get(i);
            if (ChipDefs.byId(id) != null) {
                idList.add(StringTag.valueOf(id));
                AffixComponent comp = i < affixes.size() && affixes.get(i) != null
                        ? affixes.get(i) : AffixComponent.EMPTY;
                affixList.add(encodeAffix(comp));
                count++;
            }
        }
        data(player).put(KEY_LOADOUT, idList);
        data(player).put(KEY_AFFIXES, affixList);
        // 若变更后的已装筹码里已无任何赏金体系筹码，清零会话赏金增量（避免无宿主残留）
        boolean hasBountyChip = false;
        for (int i = 0; i < idList.size(); i++) {
            ChipDef def = ChipDefs.byId(idList.getString(i));
            if (def != null && def.system() == ChipSystem.BOUNTY) {
                hasBountyChip = true;
                break;
            }
        }
        if (!hasBountyChip) {
            com.besson.dice_game.chip.layer.BountySessionStore.setVolatileLayers(player, 0);
        }
        // 先重算词条快照：保证随后的 ChipEngine / ChipLayerSync 读到最新赏金加成与充能上限
        AffixSnapshot.rebuild(player);
        // 装备变化的唯一写入口：常驻属性与占位层数在这里重算（幂等，靠固定 id 摘挂）
        com.besson.dice_game.chip.ability.ChipEngine.onLoadoutChanged(player);
        // 再次校验充能上限（应对装备增减电池/土生金/火克金导致的上限降低），立刻截断超限充能
        com.besson.dice_game.chip.layer.LayerStore.clampChargeToCap(player);
        // 层数上限/基础段随装备变化，重算完推一次给 HUD
        com.besson.dice_game.chip.layer.ChipLayerSync.push(player);
        // 客户端那份 equipped 列表也必须跟着变，否则「已卸下但客户端还认为装着」
        // （工作台会拿旧列表放行、右键拦截也会误触）
        sync(player);
        if (count > 0) {
            java.util.EnumSet<com.besson.dice_game.chip.ChipSystem> systems =
                    java.util.EnumSet.noneOf(com.besson.dice_game.chip.ChipSystem.class);
            for (String id : ids) {
                com.besson.dice_game.chip.ChipDef def = ChipDefs.byId(id);
                if (def != null) {
                    systems.add(def.system());
                }
            }
            systems.remove(com.besson.dice_game.chip.ChipSystem.GENERAL);
            systems.remove(com.besson.dice_game.chip.ChipSystem.NONE);
            if (systems.size() >= 2) {
                com.besson.dice_game.adv.Achievements.award(player, "locked_systems", "two");
            }
        }
        // 成就：首次获得某一体系的筹码（方块值 / 标记 / 能源）。
        // 装备是「获得筹码」的唯一落地入口（购买/装配最终都走 setEquippedIds），
        // award 本身幂等，重复授予不会重复弹窗。
        for (String id : ids) {
            com.besson.dice_game.chip.ChipDef def = ChipDefs.byId(id);
            if (def == null) {
                continue;
            }
            switch (def.system()) {
                case BLOCK -> com.besson.dice_game.adv.Achievements.award(player, "block_value", "block_value");
                case MARK -> com.besson.dice_game.adv.Achievements.award(player, "mark", "mark");
                case TECH -> com.besson.dice_game.adv.Achievements.award(player, "energy", "energy");
                default -> { }
            }
        }
    }

    public static int bonus(ServerPlayer player) {
        return data(player).getInt(KEY_BONUS);
    }

    public static void addBonus(ServerPlayer player, int delta) {
        long baseAndSkill = (long) BASE_POINTS + (long) skillSlotPoints(player);
        long minBonus = -baseAndSkill;
        long maxBonus = (long) Integer.MAX_VALUE - baseAndSkill;
        long next = (long) bonus(player) + (long) delta;
        int clamped = (int) Math.max(minBonus, Math.min(maxBonus, next));
        data(player).putInt(KEY_BONUS, clamped);
        sync(player);
    }

    /** 直接将玩家总筹码槽点数设为指定值（最低 0），通过带符号 bonus 偏移并同步客户端。 */
    public static void setPointsTotal(ServerPlayer player, int targetTotal) {
        long baseAndSkill = (long) BASE_POINTS + (long) skillSlotPoints(player);
        long clamped = Math.max(0L, (long) targetTotal);
        long minBonus = -baseAndSkill;
        long maxBonus = (long) Integer.MAX_VALUE - baseAndSkill;
        int newBonus = (int) Math.max(minBonus, Math.min(maxBonus, clamped - baseAndSkill));
        data(player).putInt(KEY_BONUS, newBonus);
        sync(player);
    }

    /**
     * 筹码点数上限（§126：星级系统已彻底删除；§135：技能卡等级加成并入）。
     *
     * <p>基础点数 + 购买/奖励加成 + 技能卡等级的「筹码槽上限」（最低 0，long 饱和防溢出）。</p>
     */
    public static int pointsTotal(ServerPlayer player) {
        long total = (long) BASE_POINTS + (long) bonus(player) + (long) skillSlotPoints(player);
        return (int) Math.max(0L, Math.min((long) Integer.MAX_VALUE, total));
    }

    /** 技能卡等级带来的筹码槽点数（§135，四定位每级 +1/+2/+3） */
    public static int skillSlotPoints(ServerPlayer player) {
        int role = com.besson.dice_game.data.RoleState.roleIndex(player);
        if (role < 1) {
            return 0;
        }
        com.besson.dice_game.config.Skills.ensureLoaded();
        int level = com.besson.dice_game.data.RoleState.level(player);
        return com.besson.dice_game.config.Skills
                .totals(com.besson.dice_game.config.Skills.kindOf(role), level)
                .slotPoints();
    }

    public static int pointsUsed(ServerPlayer player) {
        int used = 0;
        for (ChipDef def : equipped(player)) {
            used += def.cost();
        }
        return used;
    }

    /** 剩余可用筹码点数（有符号：超容时为负数，如 -3）。 */
    public static int pointsFree(ServerPlayer player) {
        long free = (long) pointsTotal(player) - (long) pointsUsed(player);
        return (int) Math.max((long) Integer.MIN_VALUE, Math.min((long) Integer.MAX_VALUE, free));
    }

    /** 当前是否处于超容状态（已装配总点数 > 当前上限，即剩余点数 < 0）。 */
    public static boolean isOverCapacity(ServerPlayer player) {
        return pointsFree(player) < 0;
    }

    /** 能否再装一个（点数未超容且足够 + 体系名额 + 同种去重）。 */
    public static boolean canEquip(ServerPlayer player, ChipDef def) {
        if (def == null) {
            return false;
        }
        int free = pointsFree(player);
        if (free < 0 || free < def.cost()) {
            return false;
        }
        if (equippedIds(player).contains(def.id())) {
            return false;
        }
        if (!def.system().restricted()) {
            return true;
        }
        Set<ChipSystem> systems = EnumSet.noneOf(ChipSystem.class);
        for (ChipDef d : equipped(player)) {
            if (d.system().restricted()) {
                systems.add(d.system());
            }
        }
        return systems.contains(def.system()) || systems.size() < ChipDefs.MAX_SYSTEMS;
    }

    /** 玩家状态是否允许修改筹码装配（非移除、存活、非旁观、非决斗中）。 */
    private static boolean canModifyLoadout(ServerPlayer player) {
        return player != null && !player.isRemoved() && player.isAlive()
                && !player.isSpectator()
                && !com.besson.dice_game.combat.duel.DuelTag.isDueling(player);
    }

    /**
     * 从背包装一枚筹码（自动放进第一个空位；同 ID 多枚时优先装带词条或已开槽的筹码）。
     *
     * @return 是否成功（背包里没有 / 点数不够 / 体系名额满 / 已装过都会失败）
     */
    public static boolean equipFromInventory(ServerPlayer player, String id) {
        if (!canModifyLoadout(player)) {
            return false;
        }
        ChipDef def = ChipDefs.byId(id);
        if (def == null || !canEquip(player, def)) {
            return false;
        }
        AffixComponent taken = takeFromInventory(player, id);
        if (taken == null) {
            return false;
        }
        List<String> ids = equippedIds(player);
        List<AffixComponent> affixes = equippedComponents(player);
        ids.add(id);
        affixes.add(taken);
        saveLoadout(player, ids, affixes);
        return true;
    }

    /**
     * 从背包指定槽位装配一枚筹码（完整保留该物品栈的词条组件）。
     *
     * @return 是否成功
     */
    public static boolean equipFromSlot(ServerPlayer player, int invSlot) {
        if (!canModifyLoadout(player)) {
            return false;
        }
        var inv = player.getInventory();
        if (invSlot < 0 || invSlot >= inv.getContainerSize()) {
            return false;
        }
        ItemStack stack = inv.getItem(invSlot);
        if (stack.isEmpty() || !(stack.getItem() instanceof ChipItem chip)) {
            return false;
        }
        ChipDef def = chip.def();
        if (def == null || !canEquip(player, def)) {
            return false;
        }
        AffixComponent comp = AffixComponent.of(stack);
        stack.shrink(1);
        if (stack.isEmpty()) {
            inv.setItem(invSlot, ItemStack.EMPTY);
        }
        inv.setChanged();
        List<String> ids = equippedIds(player);
        List<AffixComponent> affixes = equippedComponents(player);
        ids.add(def.id());
        affixes.add(comp);
        saveLoadout(player, ids, affixes);
        return true;
    }

    /**
     * 卸下一枚筹码，放回背包（背包满则掉在脚边，绝不吞物品）。
     *
     * <h2>★ 2026-12-03：背包满时筹码消失的根因与修法</h2>
     *
     * <p>本方法自己<b>没有</b>直接调 {@code inventory.add(stack)} 并把返回值丢掉（那种写法才是
     * 「加不进去就当场蒸发」）。它把筹码交给 {@link com.besson.dice_game.tile.TileEffects#give}，
     * 而那一层的判据才是根因所在，已在本方法这里一起加固：</p>
     *
     * <ul>
     *   <li><b>根因 ①</b>：{@code Inventory.add} 的布尔值 ≠「玩家接不接收」。背包 36 格全满时它返回
     *       {@code false} 且<b>完全不碰</b>传入的栈，只看返回值写分支就很容易把「失败」当成
     *       「已处理」—— 物品蒸发。{@code give} 现在改为只读「add 之后栈里还剩多少」，
     *       剩下的部分一律 {@code drop} 到脚下；</li>
     *   <li><b>根因 ②</b>：{@code Inventory} 的 36 格不含穿戴中的盔甲与副手，玩家体感「有位置」
     *       而 add 判「满了」，于是「明明能接却判失败」的路径必须靠掉落兜底，不能吞；</li>
     *   <li><b>根因 ③</b>：原版 {@code drop} 带 40 tick 拾取延迟，玩家在装配界面里关掉界面就走开，
     *       体感同样是「筹码没了」。{@code give} 现在掉完立刻清延迟。</li>
     * </ul>
     *
     * <p><b>返回值语义不变</b>：{@code true} = 这枚筹码确实从装配列表里卸下来了（不表示物品进了背包）。
     * 物品去向由 {@code give} 保证 —— 背包放得下就进背包，放不下就落在脚下。</p>
     */
    public static boolean unequip(ServerPlayer player, String id) {
        if (!canModifyLoadout(player)) {
            return false;
        }
        // P0 修复：女王主动技能赋予的临时筹码禁止通过通用卸下变成永久 ChipItem
        if (com.besson.dice_game.data.role.QueenTempChip.isTempChip(player, id)) {
            return false;
        }
        List<String> ids = equippedIds(player);
        int idx = ids.indexOf(id);
        if (idx < 0) {
            return false;
        }
        List<AffixComponent> affixes = equippedComponents(player);
        AffixComponent saved = idx < affixes.size() ? affixes.get(idx) : AffixComponent.EMPTY;
        ids.remove(idx);
        if (idx < affixes.size()) {
            affixes.remove(idx);
        }
        saveLoadout(player, ids, affixes);
        ChipDef def = ChipDefs.byId(id);
        if (def == null) {
            return true;   // 定义表里已经没有这个 id（数据包被裁）：装配关系已解除，无权造物品
        }
        ItemStack stack = ChipItem.of(def);
        // 卸下时原样写回词条组件，保证筹码词条 100% 保留不丢失
        AffixComponent.set(stack, saved);
        // K2 + 2026-12-03：统一走 give（copy + 只读剩余量 + 掉脚下 + 清拾取延迟）。
        // give 内部保证「塞不下就一定掉」，所以这里不再判它的返回值，避免把它当成功标志。
        com.besson.dice_game.tile.TileEffects.give(player, stack);
        return true;
    }

    /**
     * 从背包取走 1 枚指定 ID 的筹码并返回其词条组件（找不到返回 {@code null}）。
     * 若背包有多个同 ID 筹码，优先取带词条或已开槽的筹码，否则取首个匹配项。
     */
    private static AffixComponent takeFromInventory(ServerPlayer player, String id) {
        var inv = player.getInventory();
        int fallbackSlot = -1;
        int preferredSlot = -1;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.getItem() instanceof ChipItem chip && chip.def().id().equals(id)) {
                if (fallbackSlot < 0) {
                    fallbackSlot = i;
                }
                AffixComponent comp = AffixComponent.of(stack);
                if (!comp.isEmpty() || comp.maxSlots() > AffixComponent.DEFAULT_MAX_SLOTS) {
                    preferredSlot = i;
                    break;
                }
            }
        }
        int chosen = preferredSlot >= 0 ? preferredSlot : fallbackSlot;
        if (chosen < 0) {
            return null;
        }
        ItemStack stack = inv.getItem(chosen);
        AffixComponent comp = AffixComponent.of(stack);
        stack.shrink(1);
        if (stack.isEmpty()) {
            inv.setItem(chosen, ItemStack.EMPTY);
        }
        inv.setChanged();
        return comp;
    }

    /** 打开装配界面（服务端调用：把状态发给客户端，由客户端自己开屏）。 */
    public static void open(ServerPlayer player) {
        ChipStackSync.push(player);
        ChipCooldowns.pushAll(player);
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(
                player, com.besson.dice_game.net.ChipStatePayload.of(player, true));
    }

    /** 通知客户端刷新（装备 / 卸下 / 升级之后调）。 */
    public static void sync(ServerPlayer player) {
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(
                player, com.besson.dice_game.net.ChipStatePayload.of(player, false));
    }
}
