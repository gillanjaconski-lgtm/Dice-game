package com.besson.dice_game.combat;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

/** Immutable rule and presentation decision for one attack; never keeps live equipment references. */
public record AttackSnapshot(UUID actorId, boolean ranged, String animId,
        InteractionHand selectedHand, ItemStack selectedWeapon,
        ItemStack mainHand, ItemStack offHand, int throwStage,
        int hitOffsetTicks, int totalTicks) {
    public AttackSnapshot {
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(selectedHand, "selectedHand");
        animId = animId == null ? "" : animId;
        selectedWeapon = copy(selectedWeapon);
        mainHand = copy(mainHand);
        offHand = copy(offHand);
        if (throwStage < 0 || throwStage > 2 || hitOffsetTicks < 1 || totalTicks < hitOffsetTicks) {
            throw new IllegalArgumentException("Invalid attack timing/stage");
        }
    }
    private static ItemStack copy(ItemStack value) {
        return value == null || value.isEmpty() ? ItemStack.EMPTY : value.copy();
    }
    @Override public ItemStack selectedWeapon() { return copy(selectedWeapon); }
    @Override public ItemStack mainHand() { return copy(mainHand); }
    @Override public ItemStack offHand() { return copy(offHand); }
}
