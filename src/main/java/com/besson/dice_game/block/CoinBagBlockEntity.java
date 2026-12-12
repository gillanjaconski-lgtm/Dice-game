package com.besson.dice_game.block;

import java.util.UUID;

import javax.annotation.Nullable;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 小钱袋方块实体：持久化归属玩家 UUID、等级（1~3）与升级经验。
 *
 * <p>生命周期通过 {@link #onLoad()} / {@link #setRemoved()} / {@link #onChunkUnloaded()}
 * 自动向 {@link CoinBagEvents} 的按维度坐标注册表登记与注销，避免每 tick 扫描区块。</p>
 *
 * <ul>
 *   <li>Lv.1：每次骰点产 1 金币，升至 Lv.2 需 10 经验；</li>
 *   <li>Lv.2：每次骰点产 2 金币，升至 Lv.3 需 25 经验；</li>
 *   <li>Lv.3（满级）：每次骰点产 3 金币，经验封顶。</li>
 * </ul>
 */
public class CoinBagBlockEntity extends BlockEntity {

    public static final int MIN_LEVEL = 1;
    public static final int MAX_LEVEL = 3;
    public static final int EXP_TO_LV2 = 10;
    public static final int EXP_TO_LV3 = 25;

    /** 方块实体与物品 CustomData 共享的持久化键名 */
    public static final String KEY_OWNER = "coin_bag_owner";
    public static final String KEY_LEVEL = "coin_bag_level";
    public static final String KEY_EXP = "coin_bag_exp";

    @Nullable
    private UUID ownerUuid;
    private int bagLevel = MIN_LEVEL;
    private int exp = 0;

    public CoinBagBlockEntity(BlockPos pos, BlockState state) {
        super(DiceGameMod.COIN_BAG_BE.get(), pos, state);
    }

    @Nullable
    public UUID getOwnerUuid() {
        return ownerUuid;
    }

    public void setOwnerUuid(@Nullable UUID ownerUuid) {
        this.ownerUuid = ownerUuid;
        setChanged();
    }

    public int getBagLevel() {
        return bagLevel;
    }

    public int getExp() {
        return exp;
    }

    /** 当前等级每次骰点产出的金币数（Lv.1/2/3 -> 1/2/3）。 */
    public int coinsPerRoll() {
        return Math.max(MIN_LEVEL, Math.min(MAX_LEVEL, bagLevel));
    }

    /** 升至下一级所需经验（已满级返回 0）。 */
    public int requiredExpForNextLevel() {
        return requiredExpForNextLevel(bagLevel);
    }

    /** 指定等级升至下一级所需经验（已满级返回 0）。 */
    public static int requiredExpForNextLevel(int level) {
        return switch (level) {
            case 1 -> EXP_TO_LV2;
            case 2 -> EXP_TO_LV3;
            default -> 0;
        };
    }

    /** 从物品 NBT 或外部恢复等级与经验，并自动夹紧到合法区间。 */
    public void restoreProgress(int savedLevel, int savedExp) {
        int clampedLevel = Math.max(MIN_LEVEL, Math.min(MAX_LEVEL, savedLevel));
        int nextReq = requiredExpForNextLevel(clampedLevel);
        int clampedExp = nextReq <= 0 ? 0 : Math.max(0, Math.min(nextReq - 1, savedExp));
        this.bagLevel = clampedLevel;
        this.exp = clampedExp;
        setChanged();
    }

    /**
     * 玩家完成一次骰点时增加 1 点经验；满级后经验封顶不再增长。
     *
     * @return 本次经验增加后是否触发升级
     */
    public boolean gainDiceRollExp() {
        if (bagLevel >= MAX_LEVEL) {
            if (exp != 0) {
                exp = 0;
                setChanged();
            }
            return false;
        }
        exp++;
        int needed = requiredExpForNextLevel();
        boolean leveledUp = false;
        if (needed > 0 && exp >= needed) {
            bagLevel = Math.min(MAX_LEVEL, bagLevel + 1);
            exp = bagLevel >= MAX_LEVEL ? 0 : Math.max(0, exp - needed);
            leveledUp = true;
        }
        setChanged();
        return leveledUp;
    }

    /** 将当前等级与经验写入小钱袋物品栈的 {@link DataComponents#CUSTOM_DATA}，供挖掉带回。 */
    public void writeProgressToItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        CustomData existing = stack.get(DataComponents.CUSTOM_DATA);
        CompoundTag tag = existing != null ? existing.copyTag() : new CompoundTag();
        tag.putInt(KEY_LEVEL, bagLevel);
        tag.putInt(KEY_EXP, exp);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel serverLevel) {
            CoinBagEvents.register(serverLevel, worldPosition);
        }
    }

    @Override
    public void setRemoved() {
        if (level instanceof ServerLevel serverLevel) {
            CoinBagEvents.unregister(serverLevel, worldPosition);
        }
        super.setRemoved();
    }

    @Override
    public void onChunkUnloaded() {
        if (level instanceof ServerLevel serverLevel) {
            CoinBagEvents.unregister(serverLevel, worldPosition);
        }
        super.onChunkUnloaded();
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (ownerUuid != null) {
            tag.putUUID(KEY_OWNER, ownerUuid);
        }
        tag.putInt(KEY_LEVEL, bagLevel);
        tag.putInt(KEY_EXP, exp);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        ownerUuid = tag.hasUUID(KEY_OWNER) ? tag.getUUID(KEY_OWNER) : null;
        int loadedLevel = tag.contains(KEY_LEVEL) ? tag.getInt(KEY_LEVEL) : MIN_LEVEL;
        int loadedExp = tag.contains(KEY_EXP) ? tag.getInt(KEY_EXP) : 0;
        bagLevel = Math.max(MIN_LEVEL, Math.min(MAX_LEVEL, loadedLevel));
        int nextReq = requiredExpForNextLevel(bagLevel);
        exp = nextReq <= 0 ? 0 : Math.max(0, Math.min(nextReq - 1, loadedExp));
    }
}
