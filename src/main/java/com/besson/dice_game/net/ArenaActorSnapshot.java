package com.besson.dice_game.net;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/** Immutable render-only identity; never retains an entity's mutable equipment. */
public record ArenaActorSnapshot(UUID uuid, String entityTypeId, String displayName,
        @Nullable GameProfile playerProfile, ItemStack mainHand, ItemStack offHand,
        ItemStack head, ItemStack chest, ItemStack legs, ItemStack feet, HumanoidArm mainArm) {
    public ArenaActorSnapshot {
        java.util.Objects.requireNonNull(uuid);
        entityTypeId = ArenaCombatCodecs.bounded(entityTypeId, 256);
        displayName = ArenaCombatCodecs.bounded(displayName, 256);
        playerProfile = copyProfile(playerProfile);
        mainHand = copy(mainHand); offHand = copy(offHand); head = copy(head);
        chest = copy(chest); legs = copy(legs); feet = copy(feet);
        java.util.Objects.requireNonNull(mainArm);
    }
    private static ItemStack copy(ItemStack s) { return s == null || s.isEmpty() ? ItemStack.EMPTY : s.copyWithCount(1); }
    static GameProfile copyProfile(GameProfile p) {
        if (p == null) return null;
        GameProfile copy = new GameProfile(p.getId(), ArenaCombatCodecs.bounded(p.getName(), 16));
        int bytes = 0, count = 0;
        for (Property v : p.getProperties().get("textures")) {
            int n = v.value().getBytes(java.nio.charset.StandardCharsets.UTF_8).length
                    + (v.signature() == null ? 0 : v.signature().getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
            if (++count > 2 || bytes + n > 8192) {
                com.besson.dice_game.DiceGameMod.LOGGER.warn("Arena profile textures omitted: {}", p.getId());
                break;
            }
            bytes += n;
            copy.getProperties().put("textures", new Property("textures", v.value(), v.signature()));
        }
        return copy;
    }
    public static ArenaActorSnapshot capture(LivingEntity e) {
        return new ArenaActorSnapshot(e.getUUID(), BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString(),
                e.getDisplayName().getString(), e instanceof ServerPlayer p ? p.getGameProfile() : null,
                e.getMainHandItem(), e.getOffhandItem(), e.getItemBySlot(EquipmentSlot.HEAD),
                e.getItemBySlot(EquipmentSlot.CHEST), e.getItemBySlot(EquipmentSlot.LEGS),
                e.getItemBySlot(EquipmentSlot.FEET), e.getMainArm());
    }
    @Override public GameProfile playerProfile() { return copyProfile(playerProfile); }
    @Override public ItemStack mainHand() { return copy(mainHand); }
    @Override public ItemStack offHand() { return copy(offHand); }
    @Override public ItemStack head() { return copy(head); }
    @Override public ItemStack chest() { return copy(chest); }
    @Override public ItemStack legs() { return copy(legs); }
    @Override public ItemStack feet() { return copy(feet); }
}
