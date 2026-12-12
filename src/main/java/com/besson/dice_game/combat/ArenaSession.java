package com.besson.dice_game.combat;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import com.besson.dice_game.DiceGameMod;

/**
 * 星斗场「下线 / 上线」收尾。
 *
 * <p>伤害已经由服务端在会话结束时结算（{@code ArenaBattles.end → settle}），
 * 这里只做两件与数值无关的事：</p>
 * <ol>
 *   <li>下线：清掉该玩家的清仇恨 / 免伤窗口，并把药水时长快照写进持久化数据</li>
 *   <li>上线：把药水时长改回进场记录值，并撤销残留保护</li>
 * </ol>
 *
 * <p><b>历史包袱（已删除）</b>：旧版本在这里用「下线时把待结算伤害写进 NBT、上线后补扣」
 * 来兜底。那段逻辑只在单机成立——它读的是客户端界面里塞进来的 lambda；
 * 专用服务器上 {@code active} 永远是 false，整条链路不执行。
 * 而服务端现在会在 {@code PLAYER_LEFT} 时正常结算，保留它会导致单机双重扣血。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ArenaSession {

    private ArenaSession() {
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        ArenaFreeze.clearCalming(player.getUUID());
        ArenaEffects.saveTo(player);   // 药水记录一并保存，上线后恢复
        DiceGameMod.LOGGER.info("[星斗场] {} 下线，药水时长快照已保存",
                player.getName().getString());
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer sp)) {
            return;
        }
        ArenaEffects.loadFrom(sp);     // 先把药水时长改回进场记录值
        // ★ 2026-12：正在星斗场里的玩家绝不能被这条「上线兜底」摘掉冻结 / 免伤 ——
        //   否则触发反击（延长战斗）期间免疫会提前消失。只有确实没有会话时才清残留。
        if (ArenaBattles.get(sp) == null) {
            ArenaFreeze.clearProtection(sp.getUUID());
        }
    }
}
