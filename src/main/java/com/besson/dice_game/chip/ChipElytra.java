package com.besson.dice_game.chip;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;
import com.besson.dice_game.combat.duel.DuelTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.EquipmentSlot;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * 筹码「幻想鞘翅」：装配即可滑翔，飞行中按方块值付账。
 *
 * <p>滑翔许可本身在 {@link ChipGlide} + {@code mixin} 包里改的原版判定上，
 * 这里只做两件事：①开始滑翔的校验；②飞行中每 20 tick 扣 1 点方块值，
 * 扣光就把滑翔关掉并进入 10 秒恢复冷却。**不占用胸甲槽。**</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ChipElytra {

    public static final String CHIP = ChipGlide.CHIP;

    /** 每 20 tick 扣 1 点方块值 */
    private static final int DRAIN_TICKS = 20;

    /** 扣光后 10 秒不能再起滑翔 */
    private static final int CD_TICKS = 200;

    private ChipElytra() {
    }

    /** 客户端按跳跃后请求起滑翔；服务端复核 */
    public static boolean begin(ServerPlayer player) {
        if (player == null || player.isRemoved()) {
            return false;
        }
        if (!ChipLoadout.equippedIds(player).contains(CHIP)) {
            return false;
        }
        if (DuelTag.isDueling(player)) {
            return false;
        }
        if (!ChipCooldowns.ready(player, ChipGlide.CD_KEY)) {
            return false;
        }
        if (player.onGround() || player.isFallFlying() || player.isInWater() || player.isInLava()
                || player.onClimbable() || player.isPassenger() || player.isSpectator()
                || player.getAbilities().flying
                || player.hasEffect(MobEffects.LEVITATION)) {
            return false;
        }
        if (!LayerStore.canAfford(player, LayerKind.BLOCK, 1)) {
            return false;
        }
        player.startFallFlying();
        player.resetFallDistance();
        return true;
    }

    /** 飞行中扣方块值；扣光自动收翅 */
    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!player.isFallFlying()) {
            return;
        }
        if (!ChipLoadout.equippedIds(player).contains(CHIP)) {
            return;
        }
        // 胸甲槽里有真鞘翅就不扣（那是原版在飞，不是筹码在飞）
        ItemStack chest = player.getItemBySlot(EquipmentSlot.CHEST);
        if (chest.canElytraFly(player)) {
            return;
        }
        if (player.tickCount % DRAIN_TICKS != 0) {
            return;
        }
        int spent = LayerStore.spend(player, LayerKind.BLOCK, 1);
        if (spent <= 0) {
            player.stopFallFlying();
            ChipCooldowns.start(player, ChipGlide.CD_KEY, CD_TICKS);
        }
    }
}
