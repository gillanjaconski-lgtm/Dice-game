package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.chip.ChipSeals;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.combat.TargetRule;
import com.besson.dice_game.combat.TargetScopes;
import com.besson.dice_game.combat.TargetSessions;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.Counters;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.net.NoticePayload;
import com.besson.dice_game.seal.SealDef;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * role_05 仓鼠球（lang 名「仓鼠球」/「Hamster Ball」；文案写作「仓鼠少女」）：三层技能全实装（2026-11-17）。
 *
 * <h2>文案（{@code 角色升级文案.txt:78-82}）</h2>
 *
 * <pre>
 * 仓鼠少女：
 * 主动：选择一位玩家，使其获得一层“护盾”印记和一张随机卡牌。
 * “护盾”：上限1，受到伤害时层数-1，拦截此次伤害。
 * 被动：主动技能选择的目标和自身同时获得1层反击。
 * 潜能突破：“护盾”的效果变为“下次受到伤害时，拦截此次伤害并获得5秒的抗性提升5”。
 * </pre>
 *
 * <p><b>冷却</b>：文案 L47「技能卡主动技能默认冷却120s」，仓鼠球不在例外名单
 * （枪匠 / 老板娘 90s、清扫机器人 150s）→ {@code Skills.cooldownOf(5)} = <b>120s</b>。</p>
 *
 * <h2>主动：选一位玩家，给护盾 + 随机卡牌</h2>
 *
 * <h3>「选一位玩家」的实现方式 —— 复用 {@link TargetSessions}</h3>
 *
 * <p>与小狐狸 {@code FoxSkill#cast} / 枪匠 {@code GunsmithSkillAdapter} 同一套：{@link TargetSessions#request}
 * 把候选快照发到客户端，客户端选完回送会话、快照和目标 UUID，服务端复核后才结算。</p>
 *
 * <p><b>★ 候选与参数（用户 2026-11-17 明确指示）</b>：模组已有三个选择器（视线 / 平面图 / 列表），
 * 用户要求「三个都能生效」，且「列表选择器专门用于玩家之间、能选择无视距离」。实现照办：</p>
 *
 * <ul>
 *   <li><b>候选</b> = 全服在线玩家（<b>含自己</b>）——用 {@code getPlayerList().getPlayers()}；</li>
 *   <li><b>{@code TargetRule.unlimited}</b> —— 显式无限范围，由公共服务实时验证；</li>
 *   <li><b>{@code kind = KIND_PLAYER_SELF}</b> —— 玩家 + 自己（见下「是否含自己」）；</li>
 *   <li><b>{@code source = "role:5"}</b> —— 客户端 {@code TargetConfig} 据此查视图配置，玩家可在设置里
 *       给 {@code role:5} 勾任意视图（三种甚至多选），于是<b>三个选择器自动都生效、无需额外代码</b>；</li>
 *   <li><b>{@code allowCrossDimension = true}</b> —— 配合「不限距离」，跨维度也可选。</li>
 * </ul>
 *
 * <p><b>⚠ 「是否含自己」（用户 2026-11-17 裁定：可选自己）</b>：文案「选择一位玩家」+ 被动「目标<b>和自身</b>
 * 同时获得 1 层反击」。<b>目标可以选择自己</b>，理由是单人游戏里没有别的玩家，若排除自己则技能永远无目标。
 * 所以本实装用 {@code KIND_PLAYER_SELF}（玩家 + 自己），候选列表也保留自己。</p>
 *
 * <p><b>⚠ 目标 = 自己时反击加几层？</b>被动「目标和自身各 1 层反击」字面上是「两个来源各 +1」。
 * 目标与自身重合时，{@code Counters.add(target,1) + Counters.add(owner,1)} 会变成 <b>+2 层</b>。
 * <b>本实装保持字面行为（重合则 +2）</b>—— 因为文案写的是「各 1 层」，两个来源各自发放；
 * 单人给自己上护盾时多得 1 层反击属于「补偿」，不算 bug。若将来用户要求「重合只 +1」，
 * 在 {@link #apply} 里对 {@code target == owner} 做一次分支即可。</p>
 *
 * <p><b>★ 为什么选目标与结算分离</b>：{@code request} 是<b>异步</b>的——它只是把候选列表发出去，
 * 真正的结算在玩家点选的回调里发生。所以「护盾 + 随机牌 + 被动反击 + 冷却」全部写在回调
 * {@link #apply} 里，<b>不能</b>写在 {@code onActive} 里。{@code onActive} 只负责发起选择。</p>
 *
 * <h3>护盾存目标玩家身上（{@code ChipSeals}，不是 {@code RoleSeals}）</h3>
 *
 * <p>详见 {@link SealDef#SHIELD} 的类注释。一句话：目标玩家不持有 role_05 卡，
 * {@code RoleSeals.set} 会对其静默丢弃，所以护盾必须写目标自己的 NBT（{@link ChipSeals}）。</p>
 *
 * <h3>潜能烘进数据</h3>
 *
 * <p>护盾的潜能版效果（拦截 + 5 秒抗性提升 V）取决于<b>施加者（仓鼠球）此刻是否已突破</b>，
 * 但拦截发生在目标受伤时、拿不到「谁施放的」。所以在施加时就把结论写进目标的
 * {@code shield_boost} 附属键（{@link ChipSeals}，1 = 潜能版 / 0 = 普通版），
 * 由 {@link ShieldSealHandler} 在拦截时读取。</p>
 *
 * <h2>被动：目标 + 自己各 1 层反击</h2>
 *
 * <p>直接用 {@link Counters#add}（存玩家持久化 NBT）。目标与施法者各 +1。
 * 文案「主动技能选择的<b>目标</b>和自身」——只有选目标成功时被动才生效，
 * 所以反击发放也写在选目标回调里。</p>
 *
 * <h2>潜能：护盾效果升级</h2>
 *
 * <p>主文本改动的是「护盾」的<b>效果</b>（拦截后额外给 5 秒抗性提升 V），
 * <b>不是</b>主动本身。所以主动的技能行为（给护盾 + 随机牌 + 被动反击）与是否突破无关，
 * 突破只影响护盾被触发时是否附带抗性——这一分支在 {@link ShieldSealHandler} 里。</p>
 */
public final class HamsterGirlSkillAdapter implements RoleSkill {

    /** 仓鼠球在 {@code RoleCards.NAMES} 里的编号（<b>1 起算</b>），与 {@code Skills} 的配置键同源 */
    public static final int ROLE_HAMSTER = 5;

    /** 护盾的语义名键（与 {@link SealDef#SHIELD#key()} 一致）。 */
    public static final String KEY_SHIELD = "shield";

    /**
     * 护盾的「潜能版」附属键：1 = 施加时仓鼠球已突破 → 拦截后给抗性；0 = 普通版。
     *
     * <p>存在<b>目标玩家</b>的 {@link ChipSeals} 里（同一个 {@code dice_game_chip_seals} 根标签）。
     * 它<b>不</b>在 {@link SealDef#ALL} 里，所以 HUD 不会把它当独立印记画出来——
     * 它只是护盾的一个内部附属位。</p>
     */
    public static final String KEY_SHIELD_BOOST = "shield_boost";

    @Override
    public boolean onActive(ServerPlayer player) {
        TargetRule rule = TargetRule.unlimited(TargetSessions.KIND_PLAYER_SELF, (sp, target) -> true);
        if (TargetScopes.collect(player, rule).isEmpty()) {
            PacketDistributor.sendToPlayer(player, NoticePayload.key(
                    "notice.dice_game.no_target", 0xFFFF7A7A));
            // 没有可选玩家是「已实装但条件不满足」，与小狐狸/枪匠一致，恒返回 true（不弹「尚未实装」）。
            return true;
        }
        TargetSessions.request(player, com.besson.dice_game.data.Lang.t("text.dice_game.pick_target.hamster"),
                rule, "role:" + ROLE_HAMSTER, (caster, target) -> apply(caster, target));
        return true;
    }

    /**
     * 选完目标的结算（异步回调）。给目标上护盾 + 随机牌，目标与自己各 1 层反击，最后写冷却。
     *
     * <p>冷却只在<b>真正结算之后</b>才写（§162：确认生效才扣冷却）。选目标被取消 / 超时
     * → 回调不触发 → 不写冷却，玩家可以重开。</p>
     */
    private static void apply(ServerPlayer owner, LivingEntity targetEntity) {
        if (owner == null || targetEntity == null || !targetEntity.isAlive()) {
            return;
        }
        // 文案是「选择一位玩家」，所以目标必须是玩家。KIND_PLAYER_SELF 已过滤，这里再兜一次。
        if (!(targetEntity instanceof ServerPlayer target)) {
            return;
        }

        // ① 目标获得 1 层「护盾」印记（上限 1，写目标玩家 NBT）。
        //    潜能已突破 → 把「潜能版」烘进 shield_boost，供 ShieldSealHandler 拦截时读。
        boolean potential = RoleState.potential(owner);
        ChipSeals.set(target, KEY_SHIELD, 1);           // 上限 1，直接写 1（覆盖旧值）
        ChipSeals.set(target, KEY_SHIELD_BOOST, potential ? 1 : 0);

        // ② 目标获得 1 张随机卡牌（giveRandomCard 内部会派发筹码 S2「获得新卡牌」）。
        EffectCards.giveRandomCard(target);

        // ③ 被动：目标 + 自己各 1 层反击。
        //    ⚠ 目标 = 自己时（单人/自选）二者重合，字面「各 1 层」→ 合计 +2 层（保持字面行为，见类注释）。
        Counters.add(target, 1);
        Counters.add(owner, 1);

        // ③-b 潜能（2026-11-23 用户要求）：主动技能选择的目标生命 < 50% 时，
        //     自身（施法者）也获得「护盾」+ 1 层反击（复用与目标完全相同的护盾发放与 Counters.add）。
        //     护盾同样按「施加时是否已突破」烘进 shield_boost（施法者此刻必然已突破，恒 1）。
        if (potential && target.getHealth() < target.getMaxHealth() * 0.5f) {
            ChipSeals.set(owner, KEY_SHIELD, 1);
            ChipSeals.set(owner, KEY_SHIELD_BOOST, 1);
            Counters.add(owner, 1);
            com.besson.dice_game.chip.layer.ChipLayerSync.push(owner);
            DiceGameMod.LOGGER.info("[技能] 仓鼠球 {} 潜能：目标 {} 生命低于 50% → 自身也获得护盾 + 1 层反击",
                    owner.getName().getString(), target.getName().getString());
        }

        // ④ 护盾印记层数变了 → 推给目标客户端（HUD 要画护盾图标）。
        com.besson.dice_game.chip.layer.ChipLayerSync.push(target);

        // ⑤ 筹码 S2「释放技能」阶段——必须排在 startCooldown 之前（潮涌引擎要减刚挂上的冷却）。
        ChipEngine.dispatchSkillCast(owner, null);

        // ⑥ 效果已落地 → 写主动冷却。
        int cd = Math.max(1, Skills.cooldownOf(ROLE_HAMSTER));
        RoleSkills.startCooldown(owner, cd * 20, cd * 20);

        DiceGameMod.LOGGER.info("[技能] 仓鼠球 {} 对 {} 施加护盾（潜能版={}，冷却 {}s）",
                owner.getName().getString(), target.getName().getString(), potential, cd);
    }

    /** 这个玩家当前装备的是不是仓鼠球（role_05）的技能卡。 */
    public static boolean isHamster(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_HAMSTER;
    }
}
