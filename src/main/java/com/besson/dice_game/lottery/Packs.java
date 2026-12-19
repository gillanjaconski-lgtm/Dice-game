package com.besson.dice_game.lottery;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.DoubleSupplier;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.CardDef;
import com.besson.dice_game.card.CardDefs;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/**
 * 卡包内容生成（§126 抽奖格）。
 *
 * <p>规则（用户裁定 m11613 / m11617）：</p>
 * <ul>
 *   <li>每张内容 95% 是随机效果牌、5% 是随机「技能卡」（原「角色卡」）；</li>
 *   <li>同一玩家累计 <b>39 张</b>都没出技能卡时，<b>第 40 张必定</b>是技能卡（保底）；</li>
 *   <li>保底计数每人独立，开出技能卡后清零。</li>
 *   <li><b>没有十连保底</b>：一次买 10 张只是把 10 张逐张按上面的概率 / 保底滚，
 *       十连里可能一张技能卡都没有（保底只在「连续 39 张没出」时生效）。</li>
 *   <li><b>首 10 抽保底（每玩家只生效一次）</b>：前 9 抽都没出技能卡时，第 10 抽必定是技能卡；
 *       前 9 抽里已经出过技能卡，就视为「不再需要保底」，此后不再干预。</li>
 *   <li><b>首张技能卡换自选卡（每玩家只生效一次）</b>：玩家从抽奖格拿到的第一张技能卡
 *       换成「自选卡」（{@code select:0}），右键打开界面自选一张技能卡。</li>
 * </ul>
 *
 * <p>内容在<b>购买时</b>就滚定并写进物品 NBT，界面上不显示任何信息，右键才解锁。</p>
 */
public final class Packs {

    /** 卡包内容（StringList，元素为 {@code card:<id>} 或 {@code role:<index>}） */
    public static final String KEY_CONTENTS = "dice_game_pack";
    /** 每玩家保底计数（已连续多少张没出技能卡） */
    private static final String KEY_PITY = "dice_game_skill_pity";
    /** 每玩家抽奖格计数（累计已经抽过多少张） */
    private static final String KEY_DRAWS = "dice_game_lottery_draws";
    /** 每玩家「首 10 抽保底」是否已经生效 / 已不再需要（每玩家只生效一次） */
    private static final String KEY_FIRST_PITY_DONE = "dice_game_lottery_pity_done";
    /** 每玩家「首张技能卡换成自选卡」是否已经用过（每玩家只生效一次） */
    private static final String KEY_SELECT_CARD_DONE = "dice_game_lottery_select_card_done";


    /** 单张出技能卡的概率 */
    public static final double SKILL_CHANCE = 0.05D;
    /** 第几张必出技能卡 */
    public static final int PITY = 40;
    /** 保底口径：连续 {@code PITY - 1} 张没出技能卡，下一张（第 {@code PITY} 张）必定是技能卡 */

    /** 首轮保底：前 9 张都没出技能卡 → 第 10 张必定是技能卡（每玩家只生效一次） */
    public static final int FIRST_PITY = 10;
    /** 卡包内容里的「自选卡」条目（{@code select:<占位>}） */
    public static final String ENTRY_SELECT = "select:0";

    private static final Random RNG = new Random();

    private Packs() {
    }

    enum Prize { CARD, SELECT, ROLE }

    record Draw(Prize prize, DrawState state) {}

    /** 只推进单张的计数与标记。保底时不取概率随机数，保持后续抽卡的取样顺序。 */
    record DrawState(int pity, int draws, boolean firstPityDone, boolean selectDone) {
        Draw draw(DoubleSupplier roll) {
            int nextDraw = draws + 1;
            boolean skill = (!firstPityDone && nextDraw >= FIRST_PITY)
                    || pity >= PITY - 1 || roll.getAsDouble() < SKILL_CHANCE;
            if (skill) {
                return new Draw(selectDone ? Prize.ROLE : Prize.SELECT, new DrawState(0, nextDraw, true, true));
            }
            return new Draw(Prize.CARD, new DrawState(pity + 1, nextDraw, firstPityDone, selectDone));
        }
    }

    /**
     * 滚一个卡包（{@code count} 张内容），并把物品 NBT 写好。
     *
     * <p>除了原有的「连续 39 张没出 → 第 40 张必出」保底外，另有两条<b>每玩家只生效一次</b>的规则：</p>
     * <ul>
     *   <li><b>首 10 抽保底</b>：前 9 抽都没出技能卡时，第 10 抽必定是技能卡；
     *       前 9 抽里已经出过技能卡，就视为「不再需要保底」，此后不再干预。</li>
     *   <li><b>首张技能卡换自选卡</b>：玩家从抽奖格拿到的第一张技能卡换成「自选卡」。</li>
     * </ul>
     *
     * <p>计数与标记都写在玩家 NBT（{@code getPersistentData}）上，与原有保底计数同一口径：
     * 随玩家存档持久化，不随单局 / 会话重置。</p>
     */
    public static void fill(ServerPlayer player, ItemStack pack, int count) {
        CompoundTag tag = tagOf(pack);
        ListTag list = new ListTag();
        DrawState state = new DrawState(pity(player), draws(player), firstPityDone(player), selectCardDone(player));
        for (int i = 0; i < count; i++) {
            Draw result = state.draw(RNG::nextDouble);
            state = result.state();
            switch (result.prize()) {
                case CARD -> list.add(StringTag.valueOf("card:" + randomCardId()));
                case SELECT -> list.add(StringTag.valueOf(ENTRY_SELECT));
                case ROLE -> {
                    int totalRoles = roleCount();
                    if (totalRoles > 0) {
                        list.add(StringTag.valueOf("role:" + (1 + RNG.nextInt(totalRoles))));
                    }
                }
            }
        }
        setPity(player, state.pity());
        setDraws(player, state.draws());
        setFirstPityDone(player, state.firstPityDone());
        setSelectCardDone(player, state.selectDone());
        tag.put(KEY_CONTENTS, list);
        pack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
    }

    /** 打开卡包：把内容发到背包，返回发放张数 */
    public static int open(ServerPlayer player, ItemStack pack) {
        CompoundTag tag = tagOf(pack);
        if (tag == null || !tag.contains(KEY_CONTENTS, Tag.TAG_LIST)) {
            return 0;
        }
        ListTag list = tag.getList(KEY_CONTENTS, Tag.TAG_STRING);
        List<ItemStack> out = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            String entry = list.getString(i);
            ItemStack stack = resolve(entry);
            if (stack != null && !stack.isEmpty()) {
                out.add(stack);
            }
        }
        for (ItemStack stack : out) {
            com.besson.dice_game.tile.TileEffects.give(player, stack);
        }
        tag.remove(KEY_CONTENTS);
        pack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return out.size();
    }

    /** 卡包里有多少张（给 tooltip 用） */
    public static int size(ItemStack pack) {
        return tagOf(pack).getList(KEY_CONTENTS, Tag.TAG_STRING).size();
    }

    /** 取物品的自定义 NBT（1.21.1 走 CUSTOM_DATA 组件，取不到就给空 tag） */
    private static CompoundTag tagOf(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data == null ? new CompoundTag() : data.copyTag();
    }

    /**
     * 解析一条卡包内容：{@code card:<id>} 或 {@code role:<index>}。
     *
     * <p><b>P1-A</b>：{@code <id>} 现在是完整命名空间串（{@code "dice_game:heal"}），
     * 所以一条内容里会出现<b>两个</b>冒号：{@code "card:dice_game:heal"}。
     * 解析必须只切<b>第一个</b>冒号（{@code indexOf}，不是 {@code split}），
     * 剩下的整段才是 id。</p>
     *
     * <p><b>旧存档兼容</b>：旧卡包里的 {@code card:heal}（裸 path）走
     * {@link DiceGameMod#cardItem(String)}，它会把裸 path 补成
     * {@code dice_game:heal}，所以<b>旧卡包照样能开</b>。</p>
     */
    private static ItemStack resolve(String entry) {
        int colon = entry.indexOf(':');
        if (colon < 0) {
            return ItemStack.EMPTY;
        }
        String kind = entry.substring(0, colon);
        String value = entry.substring(colon + 1);
        if ("select".equals(kind)) {
            // 「自选卡」：抽奖格给玩家的第一张技能卡的替代品（每玩家只生效一次）
            return selectCardStack();
        }
        if ("role".equals(kind)) {
            int index;
            try {
                index = Integer.parseInt(value);
            } catch (NumberFormatException e) {
                return ItemStack.EMPTY;
            }
            return roleStack(index);
        }
        var holder = DiceGameMod.cardItem(value);
        return holder == null ? ItemStack.EMPTY : new ItemStack(holder.value());
    }

    /** 第 {@code index} 张技能卡（1 基） */
    public static ItemStack roleStack(int index) {
        if (index < 1 || index > com.besson.dice_game.data.RoleCards.count()) {
            return ItemStack.EMPTY;
        }
        String id = com.besson.dice_game.data.RoleCards.id(index - 1);
        var holder = DiceGameMod.ROLE_CARDS.get(id);
        if (holder == null) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = new ItemStack(holder.value());
        stack.set(DiceGameMod.ROLE_DATA.get(), com.besson.dice_game.data.RoleCardData.DEFAULT);
        return stack;
    }

    /** 自选卡（玩家在抽奖格拿到的第一张技能卡的替代品） */
    public static ItemStack selectCardStack() {
        return new ItemStack(DiceGameMod.ROLE_SELECT_CARD.get());
    }

    private static int roleCount() {
        return com.besson.dice_game.data.RoleCards.count();
    }

    /** 随机一张效果牌 / 战斗牌的 id */
    private static String randomCardId() {
        List<CardDef> pool = CardDefs.randomPool();
        return pool.get(RNG.nextInt(pool.size())).id();
    }

    public static int pity(ServerPlayer player) {
        return Math.max(0, player.getPersistentData().getInt(KEY_PITY));
    }

    public static void setPity(ServerPlayer player, int value) {
        player.getPersistentData().putInt(KEY_PITY, Math.max(0, Math.min(PITY, value)));
    }

    /** 每玩家抽奖格计数（累计已经抽过多少张） */
    public static int draws(ServerPlayer player) {
        return Math.max(0, player.getPersistentData().getInt(KEY_DRAWS));
    }

    public static void setDraws(ServerPlayer player, int value) {
        player.getPersistentData().putInt(KEY_DRAWS, Math.max(0, value));
    }

    /** 首 10 抽保底是否已经生效 / 已不再需要（每玩家只生效一次） */
    public static boolean firstPityDone(ServerPlayer player) {
        return player.getPersistentData().getBoolean(KEY_FIRST_PITY_DONE);
    }

    public static void setFirstPityDone(ServerPlayer player, boolean value) {
        player.getPersistentData().putBoolean(KEY_FIRST_PITY_DONE, value);
    }

    /** 「首张技能卡换自选卡」是否已经用过（每玩家只生效一次） */
    public static boolean selectCardDone(ServerPlayer player) {
        return player.getPersistentData().getBoolean(KEY_SELECT_CARD_DONE);
    }

    public static void setSelectCardDone(ServerPlayer player, boolean value) {
        player.getPersistentData().putBoolean(KEY_SELECT_CARD_DONE, value);
    }
}
