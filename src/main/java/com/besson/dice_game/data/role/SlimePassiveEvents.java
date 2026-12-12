package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.layer.ChipLayerSync;
import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.combat.duel.ArenaEndEvent;
import com.besson.dice_game.combat.duel.DuelTag;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

/**
 * role_10 史莱姆被动的「受伤」事件接线。
 *
 * <h2>基础被动</h2>
 * <pre>
 * 被动：自身受到伤害时获得一层疗愈（决斗中累计，战后统一补发）；星斗场受伤主动冷却 -30s。
 * </pre>
 * <p>注：旧版「潜能突破后受伤给平面 9/12 米内其他玩家 +1 疗愈」已彻底移除；
 * 新潜能改为强化主动技能（取消范围限制 + 目标 4 米内所有敌对生物获得缓慢 II 30s），
 * 详见 {@link SlimeSkillAdapter}。</p>
 *
 * <h2>★ 与基础机制 {@code LayerMechanics.onHurtPost} 的顺序（关键）</h2>
 *
 * <p>{@code LayerMechanics.onHurtPost}（疗愈减半转回血）挂在 {@code LivingDamageEvent.Post}
 * 的<b>默认优先级</b>（NORMAL）。本类用 {@link EventPriority#LOWEST}——优先级数值越低越靠后执行，
 * 所以史莱姆的「受伤 +1」<b>排在减半之后</b>。</p>
 *
 * <p><b>为什么必须排后</b>：</p>
 * <ol>
 *   <li><b>否则永远拿不到那 1 层</b>：减半公式是 {@code 剩 floor(旧层数/2)}。
 *       若先加 1 层（旧 0 → 1）再减半，1 层会被削成 floor(1/2) = 0，玩家每挨一次打都白挨。
 *       排后则是：先按旧层数减半（3→1），再加 1（1→2），这才是「受伤额外 +1」的预期。</li>
 *   <li><b>语义</b>：「受伤时获得疗愈」是这一次伤害结算完整结束<b>之后</b>的结果，
 *       排在一次伤害的全部结算（含基础疗愈减半）之后发放最直观。</li>
 * </ol>
 *
 * <p>即一次受伤：① 基础层数减半转回血 → ② 史莱姆被动 +1 层（普通）/ 范围内全部玩家各 +1（潜能）。</p>
 *
 * <p><b>不要</b>把这个干到 {@code ChipAbilities.S4E_TAKEN}（筹码系统）— 那是筹码的挨打阶段，
 * 技能卡不该挂那里。</p>
 *
 * <h2>★ 2026-11-17（第二次调整）：普通被动疗愈改「决斗中记录 → 战后补发」+ 冷却 10s → 30s</h2>
 *
 * <p>用户裁定：「史莱姆被动的疗愈增加在星斗场受伤时记录，结束后触发；被动的冷却减少由 10 改为 30。」</p>
 *
 * <h3>为什么普通被动疗愈必须延迟到战后</h3>
 * <p>之前是「受伤立刻 +1 层」。但基础机制 {@code LayerMechanics.onHurtPost} 会在同一次伤害里把
 * 受伤者自己的疗愈层数<b>减半转回血</b>：立刻加的那 1 层若落在减半之前会被削成 0，
 * 即便排在减半之后（本类的 LOWEST 已排在后面），下一次受伤减半又会把它卷进去。
 * 也就是说——<b>决斗中每次挨打的这 1 层都保不住</b>（下一个 tick / 下一击即被消耗）。
 * 故改为：决斗中挨打只累计「待补发层数」（玩家 NBT {@value #KEY_PENDING_HEAL}），
 * 星斗场结束（{@link ArenaEndEvent}）时一次性 {@code LayerStore.add(HEAL, pending)} 并清零。
 * 战后补发不再有「同 tick 被减半」的问题，层数真正留存。</p>
 *
 * <h3>潜能分支：不延迟（关键洞察）</h3>
 * <p>{@code onHurtPost} 的减半<b>只作用于受伤者自己</b>（它操作 {@code event.getEntity()}）。
 * 潜能分支是把疗愈给「平面 9 米内<b>其他</b>玩家」，<b>别人的层数不受史莱姆这次受伤的减半影响</b>，
 * 因此潜能分支<b>技术上不需要延迟</b>，保持「受伤时立刻给周围其他玩家各 +1」即可。
 * 若强行也延迟，反而会让周围玩家的疗愈错过整场战斗（他们自己是受益方，不存在被消耗的问题）。
 * 故：<b>普通分支延迟、潜能分支即时</b>。见 {@link #onDamaged} 与类尾注释的补充说明。</p>
 *
 * <p>⚠ 若日后产品要求「潜能也给战后补发（行为一致性优先于技术必要性）」，
 * 需另存「史莱姆受伤时周围玩家名单快照」，战后统一补——但当前按技术正确性取即时。</p>
 *
 * <h3>边界：脱战 / 下线 / 换维度时 pending 的归属</h3>
 * <ul>
 *   <li><b>正常决斗结束</b>：{@code ArenaBattle#end()} 发布 {@link ArenaEndEvent}，双方史莱姆都 flush。</li>
 *   <li><b>决斗中下线</b>：玩家实体卸载，NBT（含 {@code dice_game_slime_pending_heal}）随玩家存档；
 *       但 {@code ArenaEndEvent} 若在 <b>该玩家已离线</b> 后发布，{@code event.player()/target()} 可能已是
 *       下线的 {@code ServerPlayer}（或 flow 转入 offline），{@code isSlime} 读不到卡 → 本次不 flush。
 *       再次上线时 pending 仍在 NBT 里，若又进一场决斗，会在那场结束时一并补发（不会凭空消失，只是延后）。</li>
 *   <li><b>换维度</b>：{@code ServerPlayer} 实体重建但 persistentData 跟随玩家，pending 不丢；
 *       若换维度打断了决斗并触发 {@code ArenaBattle.end()}，正常 flush。</li>
 *   <li><b>非决斗受伤</b>：不进 pending（只在 {@code DuelTag.isDueling} 时记录），
 *       普通分支的「受伤得到疗愈」在非决斗场景下仍需即时发放（无减半消耗方）→ 见实现。</li>
 * </ul>
 *
 * <h2>★ 2026-11-17 新增第三条被动：星斗场受到伤害 → 主动技能冷却 -10s（本次改为 30s）</h2>
 *
 * <p>用户裁定：「史莱姆新增被动效果：星斗场受到伤害后主动技能冷却 -10s」。
 * 这是<b>新增</b>的第三条被动，<b>与原「受伤 +1 疗愈」并存</b>（不替换）。</p>
 *
 * <h3>「星斗场受到伤害」的判定：在 {@code Post} 里读 {@link DuelTag#isDueling} 是否可靠？</h3>
 *
 * <p><b>可靠（非致死一击），且这正是唯一有意义的判定时刻。</b>逐条验证：</p>
 * <ul>
 *   <li>{@code DuelTag.mark} 只在 {@code ArenaBattle} 开局调一次；{@link DuelTag#unmark} <b>只在</b>
 *       {@code ArenaBattle#end()} 里调用，而 {@code end()} 仅由 {@code LivingDeathEvent}
 *       （致死一击）或主动结算触发。</li>
 *   <li>本被动只在「受伤」时触发；只要这一击<b>没有打死史莱姆</b>，{@code end()} 不会跑，
 *       {@code LivingDamageEvent.Post} 里 {@code DuelTag} <b>仍然在</b>，{@code isDueling(sp)} 返回 true。
 *       史莱姆是<b>受伤害方</b>，绝大多数情况是挨非致死伤。</li>
 *   <li>致死一击：{@code ArenaDamage#apply} 的注释（第 67-68 行）确认「{@code hurt()} 内同步触发
 *       {@code LivingDeathEvent → ArenaBattle.end → DuelTag.unmark}」，此时 {@code Post} 里
 *       {@code isDueling} 可能已被摘成 false。<b>但玩家已经死亡，减冷却无意义</b>（重生，冷却本就不继承），
 *       所以致死一击漏减<b>无副作用</b>，无需为它单独在 {@code ArenaDamage#apply} 里取 {@code wasDueling}
 *       快照去补减——那反而要额外覆盖「非星斗伤害」的决斗伤害，得不偿失。</li>
 *   <li>为什么不用 {@code ArenaDamage#apply} 的 {@code wasDueling} 快照（方案 B）：
 *       该方法只覆盖<b>星斗伤害</b>（{@code target.hurt} 的调用点），而文案要的是「星斗场受到伤害」=
 *       决斗中的<b>任何</b>伤害。用方案 A 在 {@code LivingDamageEvent.Post} 判 {@code isDueling}
 *       天然覆盖决斗中的全部伤害来源（星斗伤害、追击、连击…），口径与文案一致。</li>
 * </ul>
 * <p><b>结论：采用方案 A</b>（{@code Post} 里 {@code DuelTag.isDueling(sp)}），已验证可靠；致死一击的
 * 漏减因玩家已死而无害，不另设快照。</p>
 *
 * <h3>减冷却的实现：只在<b>真在冷却</b>时减，且防止减成负数</h3>
 *
 * <p>{@code RoleSkills} 没有公开的 {@code cutCooldown} 方法（{@code ChipAbilities#cutSkillCooldown}
 * 是私有、且带「待减免」补扣语义，属潮涌引擎专属）。故本类照抄 {@code ShadowHunterSkillAdapter}
 * 副技能的做法：直接改玩家 NBT 的 {@code dice_game_skill_cd}（到期 gameTime）→ {@code RoleSkills.push}。
 * 与暗影猎手不同，这里<b>先用 {@link RoleSkills#isCooling} 判「是否在冷却」</b>：主动没在冷却
 * （{@code cdDue <= now}）时减冷却没有意义，直接跳过，不写 {@code now}（更干净，不无谓触发 push）。</p>
 *
 * <p>减的量：{@value #DUEL_HURT_CD_CUT_SECONDS} 秒 = {@value #DUEL_HURT_CD_CUT_TICKS} tick。
 * 用 {@code Math.max(now, cdDue - cut)} 保证不早于现在（防减成负数 / 负数冷却）。</p>
 *
 * <p>⚠ 2026-11-17（第二次调整）：{@code DUEL_HURT_CD_CUT_SECONDS} 由 10 改为 <b>30</b>，
 * {@code lang} 的 {@code role_10.skill.2} 同步「-10s」→「-30s」。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class SlimePassiveEvents {

    /** 星斗场受到伤害 → 主动技能冷却减少的秒数（文案「-30s」，2026-11-17 由 10 改 30）。 */
    public static final int DUEL_HURT_CD_CUT_SECONDS = 30;
    /** 同上，换算成 tick（30s × 20）。 */
    public static final int DUEL_HURT_CD_CUT_TICKS = DUEL_HURT_CD_CUT_SECONDS * 20;

    /**
     * 普通被动：决斗中每次受伤累计的「待补发疗愈层数」（玩家 persistentData 的 int 键）。
     * 战后（{@link ArenaEndEvent}）一次性 {@code LayerStore.add(HEAL, pending)} 并移除该键。
     */
    public static final String KEY_PENDING_HEAL = "dice_game_slime_pending_heal";

    private SlimePassiveEvents() {
    }

    /**
     * 受伤后（{@code Post}，血量已扣完）：史莱姆获得疗愈 + 星斗场减冷却。
     *
     * <p>用 {@link EventPriority#LOWEST} 排在 {@code LayerMechanics.onHurtPost}（NORMAL）之后，
     * 具体的顺序论证见类注释。</p>
     *
     * <p>本方法不取消、不修改伤害，只在伤害结算后加层数（或决斗中记账）/ 减冷却。</p>
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDamaged(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer sp)) {
            return;
        }
        if (!SlimeSkillAdapter.isSlime(sp)) {
            return;
        }

        // ① 基础被动：受伤获得 1 层疗愈（决斗中/守方下线结算记账，战后统一补发；非决斗即时发放）。
        boolean defenderLogoutSettle = com.besson.dice_game.combat.ArenaBattles
                .isDefenderLogoutSettle(sp);
        if (defenderLogoutSettle || DuelTag.isDueling(sp)) {
            var data = sp.getPersistentData();
            int pending = data.getInt(KEY_PENDING_HEAL) + 1;
            data.putInt(KEY_PENDING_HEAL, pending);
            DiceGameMod.LOGGER.debug("[技能] 史莱姆 {} 决斗受伤：待补发疗愈累计 {} 层（战后发放）",
                    sp.getName().getString(), pending);
        } else {
            LayerStore.add(sp, LayerKind.HEAL, 1);
            ChipLayerSync.push(sp);
        }

        // ② 新增被动：星斗场（决斗中）受到伤害 → 主动技能冷却 -30s。
        //    ⚠ 判据见类注释「判定」一节：Post 里读 DuelTag.isDueling 对非致死一击可靠；
        //      致死一击因玩家已死漏减，无害，不另设快照。
        if (DuelTag.isDueling(sp)) {
            cutActiveCooldown(sp, DUEL_HURT_CD_CUT_TICKS);
        }
    }

    /**
     * 星斗场结束（E8，不可取消的收尾通知）：把双方史莱姆决斗中累计的待补发疗愈一次性发放。
     *
     * <p>{@link ArenaEndEvent} 同时有 {@link ArenaEndEvent#player()}（发起方）与
     * {@link ArenaEndEvent#target()}（守方）——<b>双方都可能是史莱姆</b>，都要 flush。
     * 写法参考 {@code ChaseEngine.onDuelEnd}。</p>
     *
     * <p>事件只在 {@code ArenaBattle#end()} 发布（已确认：`ArenaBattle.java:623-624` 是唯一发布点，
     * 且 {@code end()} 只在决斗结束/致死一击/主动结算时跑），<b>非决斗时不发布</b>，监听安全。</p>
     */
    @SubscribeEvent
    public static void onArenaEnd(ArenaEndEvent event) {
        flushPendingHeal(event.player());
        if (event.target() instanceof ServerPlayer t) {
            flushPendingHeal(t);
        }
    }

    /** 把某玩家（若是史莱姆）累计的待补发疗愈一次性发放并清零。 */
    private static void flushPendingHeal(ServerPlayer sp) {
        if (sp == null || !SlimeSkillAdapter.isSlime(sp)) {
            return;
        }
        var data = sp.getPersistentData();
        int pending = data.getInt(KEY_PENDING_HEAL);
        if (pending > 0) {
            LayerStore.add(sp, LayerKind.HEAL, pending);
            ChipLayerSync.push(sp);
            data.remove(KEY_PENDING_HEAL);
            DiceGameMod.LOGGER.debug("[技能] 史莱姆 {} 星斗场结束：补发疗愈 {} 层",
                    sp.getName().getString(), pending);
        }
    }

    /**
     * 把主动技能冷却减掉若干 tick（星斗场受伤被动用）。
     *
     * <p>只在<b>真在冷却</b>时减（{@link RoleSkills#isCooling}）：主动没在冷却时减冷却没有意义，
     * 跳过、不写 {@code now}（比暗影猎手「无条件 Math.max(now, ...)」更干净，不无谓触发客户端推包）。</p>
     *
     * <p>减后到期时刻用 {@code Math.max(now, due - cut)} 夹到「不早于现在」，防止减成负数、
     * 也防止下一次 {@code isCooling} 读到负值。</p>
     */
    private static void cutActiveCooldown(ServerPlayer player, int ticks) {
        if (player == null || ticks <= 0) {
            return;
        }
        if (!RoleSkills.isCooling(player)) {
            return;   // 主动本来没在冷却 → 减冷却无意义，跳过
        }
        long now = player.level().getGameTime();
        var data = player.getPersistentData();
        long due = data.getLong("dice_game_skill_cd");
        long newDue = Math.max(now, due - ticks);   // 不早于现在（防负）
        data.putLong("dice_game_skill_cd", newDue);
        RoleSkills.push(player);   // 同步客户端表盘
        DiceGameMod.LOGGER.debug("[技能] 史莱姆 {} 星斗场受伤：主动冷却 -{}s（{} → {}）",
                player.getName().getString(), ticks / 20, due, newDue);
    }
}
