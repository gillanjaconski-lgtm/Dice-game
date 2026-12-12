package com.besson.dice_game.chip;

import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;
import com.besson.dice_game.combat.duel.DuelTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

/**
 * 「幻想鞘翅」能不能滑翔的唯一判定口。
 *
 * <p>原版 {@code Player#tryToStartFallFlying} / {@code LivingEntity#updateFallFlying}
 * 只认胸甲槽里的鞘翅，我们把这两处的判定接到这里（见 {@code mixin} 包），
 * 于是「装配筹码 = 有鞘翅」，不占胸甲槽。</p>
 */
public final class ChipGlide {

    /** 筹码 id */
    public static final String CHIP = "block_elytra";

    /** 方块值扣光后的恢复冷却（gameTime 到期，200 tick = 10 秒） */
    public static final String CD_KEY = "block_elytra_recover";

    private ChipGlide() {
    }

    /**
     * 当前是否允许滑翔。
     *
     * <p>服务端权威（读装配列表与方块值）；客户端按同步来的副本做本地预测，
     * 两边判定不一致时以服务端为准。</p>
     */
    public static boolean allowed(Player player) {
        if (player == null || player.isSpectator()) {
            return false;
        }
        return player.level().isClientSide() ? Client.allowed(player) : Server.allowed(player);
    }

    /** 服务端：装配 + 非决斗 + 不在恢复冷却 + 方块值 ≥ 1 */
    private static final class Server {

        static boolean allowed(Player player) {
            if (!(player instanceof ServerPlayer sp)) {
                return false;
            }
            if (!ChipLoadout.equippedIds(sp).contains(CHIP)) {
                return false;
            }
            if (DuelTag.isDueling(sp)) {
                return false;
            }
            if (!ChipCooldowns.ready(sp, CD_KEY)) {
                return false;
            }
            return LayerStore.canAfford(sp, LayerKind.BLOCK, 1);
        }
    }

    /** 客户端：只读同步副本，避免在客户端碰服务端数据 */
    private static final class Client {

        static boolean allowed(Player player) {
            return com.besson.dice_game.client.chip.ChipClientState.equipped.contains(CHIP)
                    && com.besson.dice_game.client.chip.LayerClientState.canAffordBlock(1);
        }
    }
}
