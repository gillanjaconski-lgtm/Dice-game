package com.besson.dice_game.chip;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * 「强化熔炉」筹码的加速状态（世界存档）。
 *
 * <p>存「哪些坐标的熔炉正在被加速、叠到几层、什么时候到期」，key 形如
 * {@code "minecraft:overworld|100,64,-200"}。
 * 用 {@link SavedData} 而不是给原版 {@code AbstractFurnaceBlockEntity} 塞自定义 NBT：
 * 后者需要 Mixin，侵入性强；这里零侵入。</p>
 *
 * <p>P 批次改造：值从「有无标记」升级为 {@link BoostInfo}（层数 + 到期时刻），
 * 于是同一次存档既能表达「2/4/8/16 倍」的叠加，也能表达「30 秒后自动失效」。</p>
 */
public class FurnaceBoostData extends SavedData {

    private static final String NAME = "dice_game_furnace_boost";

    /**
     * 单个熔炉的强化状态。
     *
     * @param stacks   叠加层数（1~4，倍率 = 2^stacks）
     * @param expireAt 效果到期时间（epoch millis）
     */
    public record BoostInfo(int stacks, long expireAt) {
    }

    private final Map<String, BoostInfo> boosted = new HashMap<>();

    public static FurnaceBoostData get(ServerLevel level) {
        return level.getServer().overworld()
                .getDataStorage()
                .computeIfAbsent(new Factory<>(FurnaceBoostData::new, FurnaceBoostData::load), NAME);
    }

    public static String key(ServerLevel level, BlockPos pos) {
        return level.dimension().location() + "|" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    public BoostInfo get(String key) {
        return boosted.get(key);
    }

    public void put(String key, BoostInfo info) {
        boosted.put(key, info);
        setDirty();
    }

    public void remove(String key) {
        if (boosted.remove(key) != null) {
            setDirty();
        }
    }

    public Map<String, BoostInfo> all() {
        return boosted;
    }

    // ------------------------------------------------------------------
    // 落盘
    //
    // key 形如 "minecraft:overworld|100,64,-200"，含 '|' 与 ','。
    // 已实测 CompoundTag 的 key 只受「不能含 '\0'」约束，'|' ',' 完全合法，
    // 且 NbtIo 压缩写盘 + 读回的往返（round-trip）也能原样取回 —— 故不做编码。
    // ------------------------------------------------------------------

    private static FurnaceBoostData load(CompoundTag tag, HolderLookup.Provider registries) {
        FurnaceBoostData data = new FurnaceBoostData();
        // O3 的旧存档这里是 ListTag（纯字符串集合）。类型不匹配时 getCompound 返回空
        // CompoundTag，旧标记被静默丢弃 —— 强化状态本来就是瞬时的，可接受。
        CompoundTag map = tag.getCompound("boosted");
        for (String key : map.getAllKeys()) {
            CompoundTag e = map.getCompound(key);
            data.boosted.put(key, new BoostInfo(e.getInt("stacks"), e.getLong("expireAt")));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        CompoundTag map = new CompoundTag();
        for (Map.Entry<String, BoostInfo> en : boosted.entrySet()) {
            CompoundTag e = new CompoundTag();
            e.putInt("stacks", en.getValue().stacks());
            e.putLong("expireAt", en.getValue().expireAt());
            map.put(en.getKey(), e);
        }
        tag.put("boosted", map);
        return tag;
    }
}
