package com.besson.dice_game.data.role;

import java.util.List;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.CardCategory;
import com.besson.dice_game.card.CardDefs;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.combat.duel.DuelTag;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.Counters;
import com.besson.dice_game.data.RoleSeals;
import com.besson.dice_game.data.RoleState;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;

/**
 * role_08 好吃熊猫：三层技能全实装（2026-11-17）。
 *
 * <h2>文案（{@code 角色升级文案.txt:101-104}，<b>以此为准</b>）</h2>
 *
 * <pre>
 * 好吃熊猫：
 * 主动：获得一张效果牌"汉堡"。
 * 被动：每次使用美食牌使自身生命上限+2（数据记录至该技能卡），自身使用美食牌时治疗周围6米内玩家2生命。
 * 潜能突破：溢出饥饿值可以转化为疗愈层数。使用美食牌时，将美食牌给予的增益扩散至周围6米玩家。
 * </pre>
 *
 * <h2>★ 与 {@code lang} 的差异（本实装以文件为准，此处明确记录）</h2>
 *
 * <table border="1">
 *   <caption>lang 文案 vs 文件</caption>
 *   <tr><th>项</th><th>{@code lang}（旧）</th><th>文件（本实装口径）</th></tr>
 *   <tr><td>被动触发</td><td>「每次使用<b>汉堡</b>」</td><td>「每次使用<b>美食牌</b>」</td></tr>
 *   <tr><td>被动治疗</td><td>「自身使用<b>食物</b>时」</td><td>「自身使用<b>美食牌</b>时」</td></tr>
 *   <tr><td>潜能</td>
 *       <td>「<b>开启技能时为自身24格范围内怪物施加一次对自己的仇恨</b>。溢出饥饿值…」</td>
 *       <td>「溢出饥饿值可以转化为疗愈层数。使用美食牌时，将美食牌给予的增益扩散至周围6米玩家。」<br>
 *           <b>没有「仇恨」那句</b></td></tr>
 * </table>
 *
 * <p><b>⚠ 关键差异</b>：{@code lang} 的 {@code skill.3} 多了一句「开启技能时为自身 24 格范围内怪物
 * 施加一次对自己的仇恨」，<b>文件里没有</b>。本实装<b>按文件</b>实现——潜能<b>不</b>做仇恨。
 * 是否把 {@code lang} 改成一致，交由用户裁定（本实装<b>不改 lang</b>，只报告）。</p>
 *
 * <h2>三层拆解 · 落点</h2>
 * <table border="1">
 *   <caption>技能层与实现</caption>
 *   <tr><th>层</th><th>效果</th><th>实现落点</th></tr>
 *   <tr><td>主动</td><td>获得 1 张效果牌「汉堡」</td><td>{@link #onActive} → {@link EffectCards#giveCard}</td></tr>
 *   <tr><td>被动①</td><td>每次用美食牌 → 生命上限 +2（存技能卡）</td><td>{@link #onCardUsed} → {@link RoleSeals#KEY_PANDA_HP} + {@link PandaHealth#refresh}</td></tr>
 *   <tr><td>被动②</td><td>用美食牌 → 治疗周围 6 米内玩家 2 生命（含自己）</td><td>{@link #onCardUsed} → {@link #healNearby}</td></tr>
 *   <tr><td>潜能①</td><td>溢出饥饿值 → 疗愈层数</td><td>{@link #foodEat}（美食牌进食统一出口）</td></tr>
 *   <tr><td>潜能②</td><td>用美食牌 → 所有效果（含负面）扩散至周围 6 米玩家</td><td>{@link #onCardUsed}（已突破时）→ {@link #spreadBuffDiff}</td></tr>
 * </table>
 *
 * <h2>接线点：{@code EffectCards.commitUse} 末尾（照抄忍者）</h2>
 *
 * <p>被动①②、潜能②都在「这张效果牌真的被用掉」之后结算，接在
 * {@code card/EffectCards.java} 的 {@code commitUse} 末尾（忍者的 {@code onEffectCardUsed}
 * 之后），是全项目唯一「牌真的被用掉」汇合点。非熊猫在 {@link #onCardUsed} 内部直接返回，
 * 热路径只多一次 {@code roleIndex} 比较。</p>
 *
 * <h3>★ 潜能①「溢出饥饿值」的实现方案</h3>
 *
 * <p><b>什么是「溢出饥饿值」</b>：原版 {@code FoodData.eat(int nutrition, float satMod)} 把饥饿值
 * {@code foodLevel} 夹在 {@code [0,20]}、饱和度夹在 {@code [0, foodLevel]}。当玩家饥饿值已经很满
 * （接近 20）时再吃美食牌，<b>超出 20 的那部分 nutrition 被丢弃</b>——这就是「溢出饥饿值」。</p>
 *
 * <p><b>为什么不能只在 {@code onCardUsed} 里算</b>：{@code onCardUsed} 在牌效果<b>结算之后</b>才调用，
 * 此时 {@code eat()} 已经执行，溢出量无法回读。所以我们把美食牌的进食统一改走
 * {@link #foodEat}：<b>先算溢出（{@code foodLevel + nutrition - 20}，正数部分），把溢出
 * （按点数）转成等量疗愈层数，再正常 {@code eat()}</b>。非熊猫直接透传，语义与改动前完全一致。</p>
 *
 * <p><b>只在潜能已突破时转化</b>：文案把「溢出→疗愈」写在潜能里，所以 {@link #foodEat} 判
 * {@link RoleState#potential}。未突破的熊猫吃满饥饿溢出时什么都不做。</p>
 *
 * <h3>★ 潜能②「增益扩散」的实现方案（通用接口，为农夫乐事联动预留）</h3>
 *
 * <p>「将美食牌给予的增益与减益扩散至周围 6 米玩家」——做成<b>通用 mob-effect diff 接口</b>，
 * 不按卡 id 硬编码：<b>用牌前</b>记下使用者身上的<b>所有</b> MobEffect 集合（{@link #snapshotEffects}），
 * <b>用牌后</b> diff 出「这次新增的所有效果」，原样（时长 / 等级）复制给周围 6 米<b>其他</b>玩家
 * （{@link #spreadBuffDiff}）。这样将来农夫乐事把食物做成美食牌（继承食物效果）时，
 * <b>无需改本类</b>，新增的效果自动扩散。</p>
 *
 * <p><b>不区分有益 / 负面，全部都扩散</b>：用户裁定「猝死也扩散」，所以能量套餐 / 雪糕的
 * 「猝死（MODIFICATION）」这类负面效果同样扩散给周围玩家（<b>不再</b>用 {@code isBeneficial()} 过滤）。
 * <b>不含自己</b>（自己那份牌已给过，避免叠两层）。
 * <b>snapshot 时机</b>：immediate 牌在 {@code apply} 前、选目标牌在 {@code onPick} 前采集，
 * 由 {@code EffectCards} 传入 {@link #onCardUsed}。</p>
 *
 * <h2>被动②「含自己」</h2>
 *
 * <p>文案「治疗周围 6 米内玩家 2 生命」——自己到自己的距离是 0，也在「6 米内」，所以<b>含自己</b>。
 * 用 {@code getEntitiesOfClass(ServerPlayer.class, box)}，包围盒 inflate(6) 天然包含施放者本人。</p>
 */
public final class PandaSkillAdapter implements RoleSkill {

    /** 好吃熊猫在 {@code RoleCards.NAMES} 里的编号（<b>1 起算</b>）。 */
    public static final int ROLE_PANDA = 8;

    /** 文案：「治疗周围6米内玩家2生命」——半径 6 米。 */
    public static final double HEAL_RADIUS = 6.0D;

    /** 被动②：每次用美食牌治疗周围玩家的生命量（文案「2 生命」）。 */
    public static final float HEAL_AMOUNT = 2.0F;

    /** 被动：触发「生命上限 +1」所需的美食牌饱食度恢复阈值（≥8）。 */
    public static final int HP_BONUS_MIN_NUTRITION = 8;

    /** 主动给的牌：效果牌「汉堡」。 */
    public static final String BURGER = CardDefs.NS + "burger";

    @Override
    public boolean onActive(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        // ① 获得 1 张效果牌「汉堡」（giveCard 内部会派发筹码 S2「获得新卡牌」）
        EffectCards.giveCard(player, BURGER);

        // ② 筹码 S2「释放技能」阶段（排 startCooldown 之前，与其它角色一致）
        ChipEngine.dispatchSkillCast(player, null);

        // ③ 写主动冷却（默认 120s；好吃熊猫不在例外名单）
        int cd = Math.max(1, Skills.cooldownOf(ROLE_PANDA));
        RoleSkills.startCooldown(player, cd * 20, cd * 20);

        DiceGameMod.LOGGER.info("[技能] 好吃熊猫 {} 主动：获得 1 张「汉堡」（技能冷却 {}s）",
                player.getName().getString(), cd);
        return true;
    }

    // ------------------------------------------------------------------
    // 被动①② + 潜能②：用掉一张效果牌之后（由 EffectCards.commitUse 接线）
    // ------------------------------------------------------------------

    /**
     * 用掉一张效果牌之后调用（由 {@code EffectCards.commitUse} 末尾接线，忍者之后）。
     *
     * <p>只对美食牌（{@link CardCategory#FOOD}）生效：</p>
     * <ol>
     *   <li><b>其他玩家对熊猫使用美食牌</b>：仅熊猫获得 1 层反击（{@link Counters#add}），不触发 6 米治疗与生命上限 +1；</li>
     *   <li><b>熊猫自己对自己使用美食牌</b>：获得 1 层反击 + 治疗周围 6 米内玩家（含自己）2 生命；若该牌定义的饱食度恢复
     *       {@code nutrition >= 8}，生命上限 +1（存技能卡 {@link RoleSeals#KEY_PANDA_HP}，重挂 MAX_HEALTH）；
     *       潜能突破时将新增 MobEffect 扩散至周围 6 米其他玩家；</li>
     *   <li><b>熊猫对其他玩家使用单目标美食牌</b>：不触发熊猫自身被动。</li>
     * </ol>
     *
     * @param caster     本次出牌的施法者
     * @param cardId     刚用掉那张牌的完整 id（{@code "dice_game:burger"}）
     * @param beforeIds  用牌前施法者身上的所有 MobEffect id 集合（潜能② 的 diff 基准）
     * @param fedTargets 本次美食牌实际作用的玩家及其卡牌定义的饱食度恢复量
     */
    public static void onCardUsed(ServerPlayer caster, String cardId,
            java.util.Set<net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect>> beforeIds,
            java.util.Map<ServerPlayer, Integer> fedTargets) {
        if (caster == null || cardId == null || cardId.isEmpty()) {
            return;
        }
        // 只认「美食牌」——CardCategory.of 会把裸 path 补成完整 id 再查表
        if (CardCategory.of(cardId) != CardCategory.FOOD) {
            return;
        }
        if (fedTargets == null || fedTargets.isEmpty()) {
            return;
        }

        for (var entry : fedTargets.entrySet()) {
            ServerPlayer target = entry.getKey();
            if (!isPanda(target)) {
                continue;
            }
            int nutrition = entry.getValue() == null ? 0 : entry.getValue();
            if (target == caster) {
                // 熊猫自己对自己使用美食牌：1 层反击 + 治疗 6 米内玩家 2 生命 + 饱食度恢复 ≥8 时生命上限 +1
                int counterStacks = Counters.add(target, 1);
                healNearby(target, HEAL_AMOUNT);
                int hpTotal = RoleSeals.get(target, RoleSeals.KEY_PANDA_HP);
                boolean gainedHp = false;
                if (nutrition >= HP_BONUS_MIN_NUTRITION) {
                    hpTotal = RoleSeals.add(target, RoleSeals.KEY_PANDA_HP,
                            RoleSeals.PANDA_HP_PER_FOOD, RoleSeals.PANDA_HP_CAP);
                    PandaHealth.refresh(target);
                    gainedHp = true;
                }
                if (RoleState.potential(target)) {
                    spreadBuffDiff(target, beforeIds);
                }
                DiceGameMod.LOGGER.info(
                        "[技能] 好吃熊猫 {} 自用美食牌「{}」(饱食={})：反击 +1(当前 {})，治疗周围 {} 米玩家 {} 生命{}{}",
                        target.getName().getString(), cardId, nutrition, counterStacks,
                        (int) HEAL_RADIUS, HEAL_AMOUNT,
                        gainedHp ? ("，生命上限 +1(累计 +" + hpTotal + ")") : "",
                        RoleState.potential(target) ? "，潜能增益已扩散" : "");
            } else {
                // 其他玩家对熊猫使用美食牌：仅熊猫获得 1 层反击
                int counterStacks = Counters.add(target, 1);
                DiceGameMod.LOGGER.info(
                        "[技能] 玩家 {} 对好吃熊猫 {} 使用美食牌「{}」：仅熊猫获得反击 +1(当前 {})",
                        caster.getName().getString(), target.getName().getString(), cardId, counterStacks);
            }
        }
    }

    /**
     * 采集「使用者当前身上的<b>所有</b> MobEffect id 集合」——用于潜能② 的 diff 基准。
     *
     * <p>由 {@code EffectCards} 在<b>美食牌效果结算之前</b>调用（immediate 牌在 {@code apply} 前，
     * 选目标牌在 {@code onPick} 前）。非熊猫 / 非美食牌返回 {@code null}（不采集，省一次遍历）。</p>
     *
     * <p><b>记录全部效果，不区分有益 / 负面</b>：用户裁定「猝死也扩散」，所以这里<b>不再</b>用
     * {@code isBeneficial()} 过滤，正面、负面一律纳入基准，用牌后新增的全部扩散。</p>
     */
    public static java.util.Set<net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect>> snapshotEffects(
            ServerPlayer player, String cardId) {
        if (!isPanda(player) || cardId == null || CardCategory.of(cardId) != CardCategory.FOOD) {
            return null;
        }
        java.util.Set<net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect>> ids = new java.util.HashSet<>();
        for (MobEffectInstance inst : player.getActiveEffects()) {
            ids.add(inst.getEffect());
        }
        return ids;
    }

    // ------------------------------------------------------------------
    // 治疗工具（决斗兼容）
    // ------------------------------------------------------------------

    /**
     * 治疗周围 6 米内的玩家（含自己）{@code amount} 生命。
     *
     * <p>决斗中 {@code DuelHealGate} / {@code ArenaFreeze.onHeal} 会把所有 {@code heal()} 压成 0，
     * 所以这里用 {@link #healSafe} 兜底：能 {@code heal} 就 {@code heal}，被拦时改用
     * {@code setHealth} 直接抬血（不经过 {@code LivingHealEvent}，不会被决斗闸门拦），
     * 与吸血鬼吸血 / 疗愈层的兜底口径一致。</p>
     */
    private static void healNearby(ServerPlayer center, float amount) {
        List<ServerPlayer> nearby = com.besson.dice_game.util.Targeting.nearPlayers(
                center, HEAL_RADIUS, true);
        for (ServerPlayer p : nearby) {
            healSafe(p, amount);
        }
    }

    /**
     * 安全治疗：优先 {@code heal()}（走正常治疗事件链），决斗中 {@code heal} 被拦截时用
     * {@code setHealth} 兜底抬血 {@code amount}（不超过生命上限）。
     *
     * <p>判定「是否被拦」的做法：先记录抬血前的血量，调 {@code heal()}，若血量<b>没有增加</b>
     * 且仍在决斗中，则视为被闸门压成 0，改用 {@code setHealth}。</p>
     */
    public static void healSafe(ServerPlayer p, float amount) {
        if (p == null || !p.isAlive() || amount <= 0.0F) {
            return;
        }
        float before = p.getHealth();
        p.heal(amount);
        float after = p.getHealth();
        boolean blocked = after <= before + 1.0E-4F && before < p.getMaxHealth();
        // 决斗中或 heal 未生效 → setHealth 兜底（不经过 LivingHealEvent，绕开决斗治疗闸门）
        if (blocked && DuelTag.isDueling(p)) {
            p.setHealth(Math.min(p.getMaxHealth(), before + amount));
        }
    }

    // ------------------------------------------------------------------
    // 潜能②：增益扩散
    // ------------------------------------------------------------------

    /**
     * 把「这张美食牌给予使用者的<b>所有</b> MobEffect」扩散到周围 6 米内的<b>其他</b>玩家（不含自己）。
     *
     * <p><b>通用接口（为农夫乐事联动预留）</b>：不按卡 id 逐张硬编码载荷，而是用
     * 「用牌前 / 用牌后」的 MobEffect <b>diff</b>——把「这次用牌给使用者新增的所有效果」复制出去。
     * 这样将来农夫乐事把食物做成美食牌（继承食物效果）时，<b>无需改本类</b>，新增的效果自动被扩散。</p>
     *
     * <p><b>不区分有益 / 负面，全部都扩散</b>：用户裁定「猝死也扩散」。所以能量套餐 / 雪糕的
     * 「猝死」（{@code MODIFICATION}）这类负面效果也照样扩散给周围玩家（<b>不再</b>用
     * {@code isBeneficial()} 过滤）。文案已同步改为「将其给予的增益与减益扩散」。</p>
     *
     * <p><b>为什么不含自己</b>：使用者自己那份效果牌已经给过了，再扩散一次等于叠两层。</p>
     *
     * @param user      使用者
     * @param beforeIds 用牌前使用者身上的所有效果 id 集合（用于 diff 出新增）
     */
    private static void spreadBuffDiff(ServerPlayer user, java.util.Set<net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect>> beforeIds) {
        if (beforeIds == null) {
            return;
        }
        // 用牌后：把「新增的 MobEffect」挑出来（不区分有益 / 负面）
        List<MobEffectInstance> added = new java.util.ArrayList<>();
        for (MobEffectInstance inst : user.getActiveEffects()) {
            if (!beforeIds.contains(inst.getEffect())) {
                added.add(inst);
            }
        }
        if (added.isEmpty()) {
            return;
        }

        List<ServerPlayer> nearby = com.besson.dice_game.util.Targeting.nearPlayers(
                user, HEAL_RADIUS, false);

        for (ServerPlayer other : nearby) {
            for (MobEffectInstance src : added) {
                // 原样复制时长 / 等级（amplifier）；不把来源算作使用者（避免仇恨/击杀归因错乱）
                other.addEffect(new MobEffectInstance(src.getEffect(), src.getDuration(), src.getAmplifier(),
                        src.isAmbient(), src.isVisible(), src.showIcon()));
            }
        }
        if (!nearby.isEmpty()) {
            DiceGameMod.LOGGER.info("[技能] 好吃熊猫 {} 潜能②：美食牌效果 {} 种（含负面）扩散至 {} 名 6 米内玩家",
                    user.getName().getString(), added.size(), nearby.size());
        }
    }

    // ------------------------------------------------------------------
    // 潜能①：溢出饥饿值 → 疗愈层数（美食牌进食统一出口）
    // ------------------------------------------------------------------

    /**
     * 美食牌进食的统一出口（{@code card/effect/CardEffects} 的 6 张美食牌改走这里）。
     *
     * <p>非熊猫直接透传 {@code foodData.eat(nutrition, satMod)}，语义与改动前完全一致。</p>
     *
     * <p>熊猫<b>且潜能已突破</b>时：先算「溢出饥饿值」= {@code foodLevel + nutrition - 20} 的正数部分，
     * 把等量点数转成疗愈层数（{@link LayerKind#HEAL}），再正常 {@code eat()}。</p>
     *
     * @param player     进食者（美食牌的受益者，通常是施放者本人）
     * @param nutrition  该牌提供的饥饿值点数（与 {@code FoodData.eat} 的第一个参数一致）
     * @param satMod     饱和度系数（与 {@code FoodData.eat} 的第二个参数一致）
     */
    public static void foodEat(Player player, int nutrition, float satMod) {
        if (player == null) {
            return;
        }
        if (player instanceof ServerPlayer sp) {
            EffectCards.recordFoodUse(sp, nutrition);
            if (isPanda(sp) && RoleState.potential(sp)) {
                int current = sp.getFoodData().getFoodLevel();
                int overflow = Math.max(0, current + nutrition - 20);
                if (overflow > 0) {
                    LayerStore.add(sp, LayerKind.HEAL, overflow);
                    DiceGameMod.LOGGER.debug("[技能] 好吃熊猫 {} 进食溢出 {} → 疗愈 +{}",
                            sp.getName().getString(), overflow, overflow);
                }
            }
        }
        player.getFoodData().eat(nutrition, satMod);
    }

    // ------------------------------------------------------------------
    // 角色判定
    // ------------------------------------------------------------------

    /** 这个玩家当前装备的是不是好吃熊猫（role_08）的技能卡。 */
    public static boolean isPanda(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_PANDA;
    }
}
