package com.besson.dice_game.client.arena;

import com.besson.dice_game.client.compat.geckolib.ArenaGeckoBridge;
import com.besson.dice_game.net.ArenaActorSnapshot;
import com.mojang.authlib.GameProfile;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/** Display-only player: never registered with ClientLevel and never physically ticked. */
public final class ArenaRenderActor implements AutoCloseable {
    private static long nextSlot = 1024L;
    private final long slot = nextSlot++;
    private final ArenaActorSnapshot snapshot;
    private final RemotePlayer player;
    public ArenaRenderActor(ArenaActorSnapshot snapshot) {
        this.snapshot = snapshot;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) throw new IllegalStateException("No client level");
        GameProfile profile = snapshot.playerProfile();
        if (profile == null) profile = new GameProfile(snapshot.uuid(), "Pursuit");
        // RemotePlayer's PlayerInfo can be absent across dimensions; load this exact profile independently.
        Supplier<PlayerSkin> skins = mc.getSkinManager().lookupInsecure(profile);
        player = new RemotePlayer(mc.level, profile) {
            @Override public PlayerSkin getSkin() { return skins.get(); }
            @Override public HumanoidArm getMainArm() { return snapshot.mainArm(); }
            @Override public Component getName() { return Component.literal(snapshot.displayName()); }
            @Override public Component getDisplayName() { return getName(); }
        };
        player.setUUID(snapshot.uuid());
        player.setCustomName(Component.literal(snapshot.displayName()));
        player.setItemSlot(EquipmentSlot.MAINHAND, snapshot.mainHand());
        player.setItemSlot(EquipmentSlot.OFFHAND, snapshot.offHand());
        player.setItemSlot(EquipmentSlot.HEAD, snapshot.head());
        player.setItemSlot(EquipmentSlot.CHEST, snapshot.chest());
        player.setItemSlot(EquipmentSlot.LEGS, snapshot.legs());
        player.setItemSlot(EquipmentSlot.FEET, snapshot.feet());
    }
    public RemotePlayer player() { return player; }
    public long slot() { return slot; }
    public ArenaActorSnapshot snapshot() { return snapshot; }
    @Override public void close() { ArenaGeckoBridge.releaseSlot(slot); }

    /**
     * Temporarily equips the six slots of {@code snapshot} on {@code entity} for one render pass.
     *
     * <p>Applied only when the snapshot UUID matches the entity, so a counter actor never borrows the
     * original attacker's items. {@link EquipmentScope#close()} restores every slot exactly, also when
     * the render body throws.</p>
     */
    public static EquipmentScope applySnapshotEquipment(@Nullable LivingEntity entity,
                                                        @Nullable ArenaActorSnapshot snapshot) {
        if (entity == null || snapshot == null || !snapshot.uuid().equals(entity.getUUID())) {
            return EquipmentScope.NOOP;
        }
        return new EquipmentScope(entity, snapshot);
    }

    /** Six-slot equipment scope; always close it (try-with-resources) after the render pass. */
    public static final class EquipmentScope implements AutoCloseable {
        private static final EquipmentScope NOOP = new EquipmentScope();
        private final LivingEntity entity;
        private final ItemStack savedMainHand, savedOffHand, savedHead, savedChest, savedLegs, savedFeet;
        private boolean closed;

        private EquipmentScope() {
            this.entity = null;
            this.savedMainHand = ItemStack.EMPTY;
            this.savedOffHand = ItemStack.EMPTY;
            this.savedHead = ItemStack.EMPTY;
            this.savedChest = ItemStack.EMPTY;
            this.savedLegs = ItemStack.EMPTY;
            this.savedFeet = ItemStack.EMPTY;
        }

        private EquipmentScope(LivingEntity entity, ArenaActorSnapshot snapshot) {
            this.entity = entity;
            this.savedMainHand = entity.getMainHandItem();
            this.savedOffHand = entity.getOffhandItem();
            this.savedHead = entity.getItemBySlot(EquipmentSlot.HEAD);
            this.savedChest = entity.getItemBySlot(EquipmentSlot.CHEST);
            this.savedLegs = entity.getItemBySlot(EquipmentSlot.LEGS);
            this.savedFeet = entity.getItemBySlot(EquipmentSlot.FEET);
            boolean applied = false;
            try {
                entity.setItemInHand(InteractionHand.MAIN_HAND, snapshot.mainHand());
                entity.setItemInHand(InteractionHand.OFF_HAND, snapshot.offHand());
                entity.setItemSlot(EquipmentSlot.HEAD, snapshot.head());
                entity.setItemSlot(EquipmentSlot.CHEST, snapshot.chest());
                entity.setItemSlot(EquipmentSlot.LEGS, snapshot.legs());
                entity.setItemSlot(EquipmentSlot.FEET, snapshot.feet());
                applied = true;
            } finally {
                if (!applied) {
                    restore();
                    closed = true;
                }
            }
        }

        private void restore() {
            entity.setItemInHand(InteractionHand.MAIN_HAND, savedMainHand);
            entity.setItemInHand(InteractionHand.OFF_HAND, savedOffHand);
            entity.setItemSlot(EquipmentSlot.HEAD, savedHead);
            entity.setItemSlot(EquipmentSlot.CHEST, savedChest);
            entity.setItemSlot(EquipmentSlot.LEGS, savedLegs);
            entity.setItemSlot(EquipmentSlot.FEET, savedFeet);
        }

        @Override public void close() {
            if (entity == null || closed) {
                return;
            }
            closed = true;
            restore();
        }
    }
}
