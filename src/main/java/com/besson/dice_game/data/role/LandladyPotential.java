package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.data.RoleSeals;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.shop.ShopManager;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * role_01 老板娘 · <b>潜能突破</b>的两条印记机制（2026-11-17 实装）。
 *
 * <h2>文案</h2>
 *
 * <p>{@code 用户素材文件\星光竞技场材质记录\角色卡\角色升级文案.txt:52-53}：</p>
 *
 * <blockquote>
 * 潜能突破：被动效果的「每张牌有 30% 概率初始价格变为 3」变为「每张牌有 40% 概率减少 4 金币」；<br>
 * <b>自身进入商店时 1 张卡牌必定免费</b>；<b>转账金额每累计 50 获得 1 层印记「人身保险」</b>。<br>
 * 「人身保险」：<b>上限1，死亡时消耗1层，此次死亡免除金币惩罚</b>。
 * </blockquote>
 *
 * <h2>印记存哪儿</h2>
 *
 * <p>两条都用 {@link RoleSeals} 存在<b>老板娘那张技能卡</b>的
 * {@link DiceGameMod#ROLE_SEALS} 组件上（用户确认：转账累计进度也跟随技能卡）。
 * 所以：</p>
 *
 * <ul>
 *   <li>卡被取下 → {@link RoleSeals#get} 读不到，累计进度与保险层数都「冻结」在卡上；</li>
 *   <li>卡装回来 → 原样继续，进度不丢；</li>
 *   <li>卡换给别人 → 进度与层数跟着卡走（这是用户要的口径）。</li>
 * </ul>
 *
 * <h2>为什么「累计满 50」之后累计器直接清零</h2>
 *
 * <p><b>用户确认（2026-11-17）</b>：</p>
 *
 * <blockquote>
 * 达到上限的印记不会再继续累计，如老板娘印记达到上限后再转账不会重新累计进度，而是<b>保持 0</b>。<br>
 * 符合意图，每次用掉保险后，都要重新攒 50。
 * </blockquote>
 *
 * <p>完整状态机：</p>
 *
 * <pre>
 * 保险=0，累计=0
 *   ↓ 转账累加
 * 保险=0，累计=0..49
 *   ↓ 累计满 50
 * 保险=1（上限），累计 → 0        ← 给层后立即清零
 *   ↓ 继续转账
 * 保险=1，累计=0（保持 0，不累计）  ← 已达上限，不再攒
 *   ↓ 死亡消耗
 * 保险=0，累计=0                  ← 从 0 重新开始
 * </pre>
 *
 * <p>所以累计器<b>不是</b>「余数池」：满 50 给层后归 0，而不是留下 {@code accum - 50}。
 * 因为保险上限是 1，若留余数，保险被消耗后余数会立刻再折一层，等于白送——
 * 与「每次用掉保险后都要重新攒 50」直接冲突。</p>
 */
public final class LandladyPotential {

    /** 老板娘在 {@code RoleCards.NAMES} 里的编号（1 起算） */
    private static final int ROLE_LANDLADY = 1;

    /** 每累计这么多转账金额，得 1 层「人身保险」（用户裁定：累计 20） */
    public static final int ACCUM_PER_LAYER = 20;

    /** 「人身保险」层数上限（文案：上限 1） */
    public static final int LIFE_INSURANCE_CAP = 1;

    private LandladyPotential() {
    }

    /**
     * 这个玩家是不是「已潜能突破的老板娘」——两条潜能印记的<b>唯一</b>前置条件。
     *
     * <p>两个条件都读技能卡上的数据：{@code roleIndex} 读附件里那张卡的编号，
     * {@code potential} 读卡上 {@code RoleCardData.potential}。所以换卡 / 换人时判定跟着卡走。</p>
     */
    public static boolean active(ServerPlayer player) {
        return player != null
                && RoleState.roleIndex(player) == ROLE_LANDLADY
                && RoleState.potential(player);
    }

    // ------------------------------------------------------------------
    // 潜能③：转账金额每累计 50 得 1 层「人身保险」
    // ------------------------------------------------------------------

    /**
     * 转账成功之后调用（由 {@link ShopManager#transfer} 在扣款入账之后接线）。
     *
     * <p><b>只认付款方</b>：文案说的是「转账金额」，主语是老板娘自己的转账动作；
     * 收到别人转账不累计（否则「被转账」也能刷保险，与文案无关）。</p>
     *
     * <p>行为（用户 2026-11-17 确认）：保险已满时累计器<b>保持 0</b>、不再累计；
     * 累计满 50 给层后累计器<b>清零</b>（不存余数）。详见类注释的状态机。</p>
     *
     * @param player 付款方
     * @param amount 实际转账金额（不含手续费，与文案「转账金额」同口径）
     */
    public static void onTransfer(ServerPlayer player, int amount) {
        if (player == null || amount <= 0 || !active(player)) {
            return;
        }
        // ① 已达上限 → 累计器保持 0，不再累计（用户：「达到上限的印记不会再继续累计」）
        if (RoleSeals.get(player, RoleSeals.KEY_LIFE_INSURANCE) >= LIFE_INSURANCE_CAP) {
            RoleSeals.set(player, RoleSeals.KEY_TRANSFER_ACCUM, 0);
            return;
        }
        // ② 未满 → 正常累加
        int accum = RoleSeals.get(player, RoleSeals.KEY_TRANSFER_ACCUM) + amount;
        // ③ 满 50 → 给 1 层，累计器清零（不是存余数）
        if (accum >= ACCUM_PER_LAYER) {
            RoleSeals.add(player, RoleSeals.KEY_LIFE_INSURANCE, 1, LIFE_INSURANCE_CAP);
            RoleSeals.set(player, RoleSeals.KEY_TRANSFER_ACCUM, 0);
            DiceGameMod.LOGGER.info("[老板娘] {} 转账累计满 {}，获得「人身保险」（累计器清零）",
                    player.getName().getString(), ACCUM_PER_LAYER);
            return;
        }
        // ④ 未满 50 → 存累计值
        RoleSeals.set(player, RoleSeals.KEY_TRANSFER_ACCUM, accum);
    }

    /** 当前累计进度（0..19）。 */
    public static int accum(ServerPlayer player) {
        return RoleSeals.get(player, RoleSeals.KEY_TRANSFER_ACCUM);
    }

    /** 当前「人身保险」层数（0..1）。 */
    public static int lifeInsurance(ServerPlayer player) {
        return RoleSeals.get(player, RoleSeals.KEY_LIFE_INSURANCE);
    }

    // ------------------------------------------------------------------
    // 潜能④：死亡时消耗 1 层「人身保险」，此次死亡免除金币惩罚
    // ------------------------------------------------------------------

    /**
     * 死亡时尝试用掉 1 层「人身保险」。
     *
     * <p><b>用户确认：「击杀者不拿被免的损失」</b>——所以本方法返回 {@code true} 时，
     * 调用方必须<b>整段跳过</b> {@link com.besson.dice_game.data.CoinDeathPenalty} 的扣钱
     * 与「转给凶手」两步。金币既不扣、也不转移，等于这次死亡对星币没有任何影响。</p>
     *
     * <p>⚠ 只应在「确实要扣钱」时才调用（{@code loss > 0}）。否则钱本来就一分不扣，
     * 白白吃掉一层保险——见 {@code CoinDeathPenalty.onDeath} 里的调用位置。</p>
     *
     * @return 是否用掉了一层（= 本次死亡免罚）
     */
    public static boolean tryConsumeLifeInsurance(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        // 印记存在卡上：卡没装备就读不到 → 天然只在「装备着那张突破过的老板娘卡」时生效，
        // 不需要额外判 roleIndex / potential（层数本身就是潜能的产物）。
        if (RoleSeals.get(player, RoleSeals.KEY_LIFE_INSURANCE) <= 0) {
            return false;
        }
        RoleSeals.clear(player, RoleSeals.KEY_LIFE_INSURANCE);
        // 用户状态机：「保险被消耗 → 累计器 = 0 → 从 0 重新攒 50」。
        // 正常情况下累计器在「满 50 给层」时就已经清零了，这里再显式清一次是兜底：
        // 万一有人手工塞过累计值（调试 / 旧存档残留），消耗保险后也必须从 0 开始。
        RoleSeals.set(player, RoleSeals.KEY_TRANSFER_ACCUM, 0);
        DiceGameMod.LOGGER.info("[老板娘] {} 死亡消耗「人身保险」，免除金币惩罚（累计器归 0，需重新攒 {}）",
                player.getName().getString(), ACCUM_PER_LAYER);
        return true;
    }
}
