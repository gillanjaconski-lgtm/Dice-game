package com.besson.dice_game.chip;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingHealEvent;

/**
 * 守护协议：把「超出生命上限的治疗量」转成疗愈层数。
 *
 * <p>规则（用户 m04904 定稿）：每转化一次，自身层数 -1；没有层数就不转化。</p>
 *
 * <p>与 {@link ChipTransfer} 共用同一个 NBT 键 {@code dice_game_guard_protocol}，
 * 由握手协议在「转账 / 治疗其他玩家」时累加。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class GuardProtocol {

    /** 与 ChipTransfer.KEY_PROTOCOL 相同的键（那边是 private，这里独立写一份） */
    public static final String KEY = "dice_game_guard_protocol";

    private GuardProtocol() {
    }

    public static int layers(ServerPlayer player) {
        return player == null ? 0 : player.getPersistentData().getInt(KEY);
    }

    public static void add(ServerPlayer player, int delta) {
        if (player == null || delta == 0) {
            return;
        }
        int now = Math.max(0, layers(player) + delta);
        player.getPersistentData().putInt(KEY, now);
    }

    @SubscribeEvent
    public static void onHeal(LivingHealEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        float amount = event.getAmount();
        if (amount <= 0.0F) {
            return;
        }
        int proto = layers(player);
        if (proto <= 0) {
            return;
        }
        float missing = player.getMaxHealth() - player.getHealth();
        if (missing < 0.0F) {
            missing = 0.0F;
        }
        float overflow = amount - missing;
        if (overflow < 1.0F) {
            return;
        }
        // 只吃掉「回不满」的那部分，剩余转层
        event.setAmount(missing);
        int gain = (int) Math.floor(overflow);
        if (gain <= 0) {
            return;
        }
        LayerStore.add(player, LayerKind.HEAL, gain);
        add(player, -1);
        ChipStackSync.push(player);
        // 不给字幕/音效（用户规则：筹码效果无提示）
    }
}
