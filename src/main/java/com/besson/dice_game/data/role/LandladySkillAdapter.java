package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.shop.ShopManager;

import net.minecraft.server.level.ServerPlayer;

/**
 * role_01 老板娘：主动 = 立刻打开一次商店。
 *
 * <p><b>文案</b>（{@code 用户素材文件\星光竞技场材质记录\角色卡\角色升级文案.txt:50}）：
 * 「主动：立刻打开一次商店.」</p>
 *
 * <p><b>返回值口径</b>：恒返回 {@code true}。{@code false} 在 {@link RoleSkills#use} 里只有一个含义——
 * 「本卡主动技能尚未实装」，会额外弹一条「尚未实装」提示并且<b>不扣冷却</b>。
 * 老板娘每次按下都能真的开出商店（{@link ShopManager#open} 无条件建会话），
 * 所以属于「已实装且一定生效」，必须返回 {@code true} 才会进冷却。</p>
 *
 * <p><b>冷却</b>：90 秒（文案 {@code 角色升级文案.txt:47}
 * 「技能卡主动技能默认冷却120s，枪匠、老板娘冷却90s」→ {@code Skills.role_01.cooldown = 90}），
 * 单位是秒，这里 ×20 转 tick。</p>
 *
 * <p><b>与枪匠/小狐狸的差异</b>：那两个走 {@code TargetSessions} 选目标，所以要等玩家确认后
 * 才在回调里写冷却；老板娘没有目标、没有确认步骤，当场就能落地，所以冷却紧跟 {@code open} 之后。</p>
 */
public final class LandladySkillAdapter implements RoleSkill {

    /** 老板娘在 {@code RoleCards.NAMES} 里的编号（1 起算），与 {@code Skills} 的配置键同源 */
    private static final int ROLE_LANDLADY = 1;

    @Override
    public boolean onActive(ServerPlayer player) {
        // 立刻打开一次商店（服务端权威，界面由 ShopOpenPayload 下发）
        ShopManager.open(player);
        // 筹码「特斯拉线圈」「技术涌流」等按「真的放出技能」触发（S2_SKILL_CAST）。
        // 老板娘没有目标，target 传 null，与 FoxSkillAdapter 的写法一致。
        ChipEngine.dispatchSkillCast(player, null);
        // 商店已经开出来了，确定生效 → 写冷却
        int cd = Math.max(1, Skills.cooldownOf(ROLE_LANDLADY));
        RoleSkills.startCooldown(player, cd * 20, cd * 20);
        DiceGameMod.LOGGER.info("[技能] 老板娘 {} 主动：立刻打开一次商店（冷却 {}s）",
                player.getName().getString(), cd);
        return true;
    }
}
