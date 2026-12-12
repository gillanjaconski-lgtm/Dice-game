package com.besson.dice_game.net;

import com.besson.dice_game.battle.BattleRules;
import com.besson.dice_game.combat.AttackSnapshot;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import io.netty.handler.codec.EncoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;

/** Shared v51 value codecs. Equipment budgets are checked against actual encoded bytes. */
public final class ArenaCombatCodecs {
    public static final int PACKET_BUDGET = 65536;
    private static final int STACK_BUDGET = 4096;
    private ArenaCombatCodecs() {}
    public static String bounded(String s, int max) { return s == null ? "" : s.substring(0, Math.min(s.length(), max)); }
    public static double finite(double d) { if (!Double.isFinite(d)) throw new DecoderException("Non-finite combat value"); return d; }
    public static void checkBudget(RegistryFriendlyByteBuf b, int start) {
        if (b.writerIndex() - start > PACKET_BUDGET) throw new EncoderException("Arena display packet exceeds 64KiB");
    }
    public static <E extends Enum<E>> E readEnum(RegistryFriendlyByteBuf b, E[] values) {
        int n = b.readVarInt(); if (n < 0 || n >= values.length) throw new DecoderException("Invalid combat enum"); return values[n];
    }
    public static void writeStack(RegistryFriendlyByteBuf b, ItemStack original) {
        ItemStack s = original.isEmpty() ? ItemStack.EMPTY : original.copyWithCount(1);
        RegistryFriendlyByteBuf tmp = new RegistryFriendlyByteBuf(Unpooled.buffer(), b.registryAccess());
        try {
            try { ItemStack.OPTIONAL_STREAM_CODEC.encode(tmp, s); }
            catch (RuntimeException ex) { tmp.clear(); ItemStack.OPTIONAL_STREAM_CODEC.encode(tmp, s.isEmpty() ? ItemStack.EMPTY : new ItemStack(s.getItem())); }
            if (tmp.readableBytes() > STACK_BUDGET) {
                com.besson.dice_game.DiceGameMod.LOGGER.warn("Arena oversized equipment components omitted: {}", s.getItem());
                tmp.clear(); ItemStack.OPTIONAL_STREAM_CODEC.encode(tmp, s.isEmpty() ? ItemStack.EMPTY : new ItemStack(s.getItem()));
            }
            b.writeVarInt(tmp.readableBytes()); b.writeBytes(tmp);
        } finally { tmp.release(); }
    }
    public static ItemStack readStack(RegistryFriendlyByteBuf b) {
        int n = b.readVarInt(); if (n < 1 || n > STACK_BUDGET || n > b.readableBytes()) throw new DecoderException("Invalid equipment size");
        RegistryFriendlyByteBuf tmp = new RegistryFriendlyByteBuf(b.readBytes(n), b.registryAccess());
        try { ItemStack s = ItemStack.OPTIONAL_STREAM_CODEC.decode(tmp); if (tmp.isReadable()) throw new DecoderException("Trailing equipment bytes"); return s.isEmpty() ? s : s.copyWithCount(1); }
        finally { tmp.release(); }
    }
    private static void writeProfile(RegistryFriendlyByteBuf b, GameProfile p) {
        b.writeUUID(p.getId()); b.writeUtf(p.getName(),16);
        var properties=p.getProperties().get("textures"); b.writeVarInt(properties.size());
        for(var property:properties) {
            b.writeUtf(property.value(),8192); b.writeBoolean(property.signature()!=null);
            if(property.signature()!=null) b.writeUtf(property.signature(),8192);
        }
    }
    private static GameProfile readProfile(RegistryFriendlyByteBuf b) {
        GameProfile p=new GameProfile(b.readUUID(),b.readUtf(16));
        int count=b.readVarInt(),bytes=0;
        if(count<0 || count>2) throw new DecoderException("Too many profile textures");
        for(int i=0;i<count;i++) {
            String value=b.readUtf(8192), signature=b.readBoolean()?b.readUtf(8192):null;
            bytes+=value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length
                    +(signature==null?0:signature.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
            if(bytes>8192) throw new DecoderException("Oversized profile textures");
            p.getProperties().put("textures",new com.mojang.authlib.properties.Property("textures",value,signature));
        }
        return p;
    }
    public static void writeActor(RegistryFriendlyByteBuf b, ArenaActorSnapshot a) {
        b.writeUUID(a.uuid()); b.writeUtf(a.entityTypeId(), 256); b.writeUtf(a.displayName(), 256);
        GameProfile p = a.playerProfile(); b.writeBoolean(p != null);
        if (p != null) writeProfile(b, p);
        writeStack(b,a.mainHand()); writeStack(b,a.offHand()); writeStack(b,a.head());
        writeStack(b,a.chest()); writeStack(b,a.legs()); writeStack(b,a.feet()); b.writeVarInt(a.mainArm().ordinal());
    }
    public static ArenaActorSnapshot readActor(RegistryFriendlyByteBuf b) {
        return new ArenaActorSnapshot(b.readUUID(),b.readUtf(256),b.readUtf(256),b.readBoolean()?readProfile(b):null,
                readStack(b),readStack(b),readStack(b),readStack(b),readStack(b),readStack(b),readEnum(b,HumanoidArm.values()));
    }
    public static void writeAttack(RegistryFriendlyByteBuf b, AttackSnapshot a) {
        b.writeUUID(a.actorId()); b.writeBoolean(a.ranged()); b.writeUtf(a.animId(),128); b.writeVarInt(a.selectedHand().ordinal());
        writeStack(b,a.selectedWeapon()); writeStack(b,a.mainHand()); writeStack(b,a.offHand());
        b.writeVarInt(a.throwStage()); b.writeVarInt(a.hitOffsetTicks()); b.writeVarInt(a.totalTicks());
    }
    public static AttackSnapshot readAttack(RegistryFriendlyByteBuf b) {
        return new AttackSnapshot(b.readUUID(),b.readBoolean(),b.readUtf(128),readEnum(b,InteractionHand.values()),
                readStack(b),readStack(b),readStack(b),b.readVarInt(),b.readVarInt(),b.readVarInt());
    }
    public static void writeDefense(RegistryFriendlyByteBuf b, BattleRules.DefenseBreakdown d) {
        b.writeVarInt(d.baseSnapshot()); b.writeVarInt(d.roleExtra()); b.writeVarInt(d.card()); b.writeVarInt(d.dice());
        b.writeVarInt(d.outcome().ordinal()); b.writeBoolean(d.containmentBreak());
    }
    public static BattleRules.DefenseBreakdown readDefense(RegistryFriendlyByteBuf b) {
        return new BattleRules.DefenseBreakdown(b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),
                readEnum(b,BattleRules.DefenseOutcome.values()),b.readBoolean());
    }
    public static void writeNormal(RegistryFriendlyByteBuf b, BattleRules.NormalModifiers n) {
        b.writeVarInt(n.flatReduce()); b.writeDouble(finite(n.takenPercent())); b.writeDouble(finite(n.independentMultiplier()));
    }
    public static BattleRules.NormalModifiers readNormal(RegistryFriendlyByteBuf b) {
        return new BattleRules.NormalModifiers(b.readVarInt(),finite(b.readDouble()),finite(b.readDouble()));
    }
    public static void writeDamage(RegistryFriendlyByteBuf b, BattleRules.DamageResult d) {
        b.writeVarInt(d.rawBaseAttack()); b.writeVarInt(d.baseAttack()); b.writeVarInt(d.preTotalAttack());
        b.writeVarInt(d.attackTotal()); b.writeVarInt(d.effectiveDefense()); b.writeVarInt(d.panelDamage());
        b.writeVarInt(d.afterFlat()); b.writeVarInt(d.formulaDamage()); writeNormal(b,d.normal()); b.writeBoolean(d.immune());
    }
    public static BattleRules.DamageResult readDamage(RegistryFriendlyByteBuf b) {
        return new BattleRules.DamageResult(b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),
                b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),readNormal(b),b.readBoolean());
    }
}
