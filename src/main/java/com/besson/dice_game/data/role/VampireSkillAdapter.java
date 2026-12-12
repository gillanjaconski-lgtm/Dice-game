package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.combat.CombatConditions;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleSeals;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.seal.SealDef;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;

/**
 * role_04 吸血鬼：三层技能 + 吸血印记全实装（2026-11-17）。
 *
 * <h2>文案</h2>
 *
 * <p>{@code 用户素材文件\星光竞技场材质记录\角色卡\角色升级文案.txt:183-187}：</p>
 *
 * <pre>
 * 吸血鬼：
 * 主动：获得力量1和吸血印记，持续90s。
 * 被动：自身血量低于50%时，攻击力+30%。
 * 潜能突破：开启技能时自身血量视为50%以下。
 * 吸血：造成星斗伤害时，治疗自己相当于此次星斗伤害50%的生命值。
 * </pre>
 *
 * <p><b>冷却</b>：文案 L47「技能卡主动技能默认冷却120s」，吸血鬼不在例外名单
 * （枪匠 / 老板娘 90s、清扫机器人 150s）→ {@code Skills.cooldownOf(4)} = <b>120s</b>。</p>
 *
 * <h2>「力量 1」= amplifier 0 = 等级 I（换算说明）</h2>
 *
 * <p><b>⚠ 这是本批第二个容易搞错的地方。</b>原版 {@code MobEffectInstance} 的第二个构造参数是
 * <b>amplifier（0 起算）</b>，而界面显示的是 <b>amplifier + 1</b>：</p>
 *
 * <table border="1">
 *   <caption>amplifier ↔ 显示等级</caption>
 *   <tr><th>文案</th><th>amplifier</th><th>界面显示</th><th>攻击力加成</th></tr>
 *   <tr><td><b>力量 1</b></td><td><b>0</b></td><td><b>力量 I</b></td><td>+3</td></tr>
 *   <tr><td>力量 2</td><td>1</td><td>力量 II</td><td>+6</td></tr>
 * </table>
 *
 * <p>依据两条：</p>
 *
 * <ol>
 *   <li><b>项目惯例</b>：{@code TileProgress.java:144} 的「力量」写法是
 *       {@code new MobEffectInstance(MobEffects.DAMAGE_BOOST, 90 * 20, 0)}，
 *       amplifier 直接写 0；{@code NunSkillAdapter} 的「抗性提升 5」= amplifier 4
 *       也是同一套「文案的 N = 等级 N = amplifier N−1」换算。</li>
 *   <li><b>原版数值</b>：{@code DAMAGE_BOOST} 的 {@code AttackDamageModifier}
 *       每级 +3 攻击力，amplifier 0 就是 +3。文案若真要「力量 II」会写「力量 2」，
 *       而这里写的是「力量 1」。</li>
 * </ol>
 *
 * <p>所以 {@link #STRENGTH_AMPLIFIER} = <b>0</b>。若用户其实想要「力量 II」，
 * 把该常量改成 1 即可，其它代码不用动。</p>
 *
 * <h2>主动：力量 I + 吸血印记，持续 90 秒</h2>
 *
 * <p>两个效果<b>同时起止</b>，所以都用同一个 {@code ticks}：</p>
 *
 * <ul>
 *   <li>力量 I —— {@link MobEffects#DAMAGE_BOOST}，amplifier {@link #STRENGTH_AMPLIFIER}；</li>
 *   <li>吸血印记 —— {@link DiceGameMod#VAMPIRIC_BLOOD}，amplifier 0
 *       （它不带属性，只是「有吸血」的状态标记 + 90 秒计时器）。</li>
 * </ul>
 *
 * <p><b>★ 「印记是层数、没有时长」怎么解决</b>（本批核心设计问题之一）：
 * 层数（{@code RoleSeals} 的 int）只负责「HUD 上有没有这一枚图标」，
 * <b>时长与「吸血是否生效」全部由 MobEffect 承载</b>。两者的一致性靠
 * {@link VampiricBloodExpiry} 在效果到期/被移除时把层数清 0 来保证。
 * 完整方案对比见 {@link SealDef#VAMPIRIC_BLOOD} 的注释。</p>
 *
 * <h2>被动：血量 &lt; 50% 时攻击力 +30%</h2>
 *
 * <p><b>⚠ 这是本批第三个容易搞错的地方：+30% 是<b>百分比</b>，不是固定值。</b></p>
 *
 * <p><b>★ 2026-11-17 二次裁定：改成原版属性修饰符（本版实现）</b></p>
 *
 * <p>用户裁定：</p>
 *
 * <blockquote>
 * 所有的攻击力增加类说明，只要没有明确表示「星斗场内/决斗时」，均为直接加到原版上。
 * </blockquote>
 *
 * <p>吸血鬼被动的文案是「自身血量低于50%时，攻击力+30%」——<b>没有</b>决斗限定，
 * 所以它必须挂到 {@link net.minecraft.world.entity.ai.attributes.Attributes#ATTACK_DAMAGE}，
 * 原版近战也生效。实现搬到
 * {@link com.besson.dice_game.combat.HalfHpAttribute}（与护齿 +4 / 肾上腺素 +8 同一处），
 * 事件驱动见 {@link com.besson.dice_game.combat.HalfHpEvents}。</p>
 *
 * <p><b>与旧实现（{@code st.damagePercent += 0.30}）的差别</b>：旧实现只乘
 * 「面板攻击 A」，原版近战拿不到；新实现用
 * {@link net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation#ADD_MULTIPLIED_TOTAL}
 * （1.21.1 已无旧版的 {@code MULTIPLY_TOTAL}），乘的是属性<b>总值</b>
 * —— 即基础攻击 + 技能卡等级 + 筹码加成一起 ×1.3。这才是「攻击力 +30%」的字面语义。
 * 数值差异的举例见 {@code HalfHpAttribute} 的类注释。</p>
 *
 * <p>旧实现里的 {@code PASSIVE_DAMAGE_PERCENT} 常量与 {@code passiveDamagePercent(...)}
 * 方法<b>已删除</b>（不保留「返回 0 的空壳」：留着会被后人当成真源，反而制造第二处口径）。</p>
 *
 * <h2>潜能：开启技能时自身血量「视为」50% 以下</h2>
 *
 * <p>「视为」= 条件覆盖，实现为 {@link CombatConditions#forceBelowHalf} 的<b>全局</b>开关
 * （玩家 NBT 存到期 gameTime，持续与技能相同的 90 秒）。</p>
 *
 * <p><b>★ 为什么是全局覆盖而不是「只给吸血鬼被动用」</b>：文案写的是「自身血量<b>视为</b>
 * 50% 以下」，语义是「此刻算作半血」。同一时刻护齿（生命 &lt; 50% 时攻击 +4）、
 * 肾上腺素（+8）这些「半血类」筹码也应当生效 —— 这正是「视为」二字与
 * 「被动额外算一次」的区别。若用户要改成只作用于吸血鬼，改动点只有一处
 * （见 {@link CombatConditions} 类注释）。</p>
 *
 * <p><b>⚠ 打开覆盖后必须立刻刷一次属性</b>：覆盖是「无事件」的状态变更
 * （只写了一个 NBT 到期时刻），若不显式刷新，护齿/肾上腺素/吸血鬼自己的 +30%
 * 要等到下一次受伤或回血才挂上 —— 玩家会看到「开了技能但攻击力没涨」。
 * 所以 {@link #onActive} 里 {@code forceBelowHalf} 之后紧跟一次
 * {@link com.besson.dice_game.combat.HalfHpAttribute#refresh}。
 * 到期那一侧由 {@code HalfHpEvents#onServerTick} 的到期表兜住。</p>
 *
 * <p><b>⚠ 为什么不用 MobEffect 承载覆盖状态</b>：星斗场里
 * {@code ArenaFreeze#onEffectExpired} 会把到期效果续期到 400 tick，
 * 90 秒会被改成「20 秒 + 反复续期」，覆盖时长失控。存 gameTime 没有这个副作用。</p>
 *
 * <h2>吸血：造成星斗伤害时治疗此次伤害的 50%</h2>
 *
 * <p>接线点在 {@link com.besson.dice_game.combat.ArenaDamage#apply} 内部
 * （星斗伤害的<b>唯一出口</b>），由它回调 {@link #onStarlightDamage}。</p>
 *
 * <p><b>★ 为什么接在 ArenaDamage.apply 而不是 ArenaBattle.settle</b>（本批第四个设计问题）：</p>
 *
 * <table border="1">
 *   <caption>三个候选出口的覆盖面</caption>
 *   <tr><th>方案</th><th>覆盖的调用点</th><th>结论</th></tr>
 *   <tr><td>A：{@code ArenaBattle#settle}</td>
 *       <td>1 个（决斗主链路）</td>
 *       <td>追击 / 电棍 / 静默决斗 / 附魔伤害全都吃不到，文案「造成星斗伤害时」不成立</td></tr>
 *   <tr><td>B：{@code ChipEngine} 加 S4E_POST 派发</td>
 *       <td>2 个（settle + 效果牌）</td>
 *       <td>那是<b>筹码</b>的派发器，技能卡塞进去语义错位；且仍漏掉追击等 5 处</td></tr>
 *   <tr><td><b>C：{@code ArenaDamage#apply} 内部（本实装）</b></td>
 *       <td><b>全部 9 个带 source 的调用点</b></td>
 *       <td>唯一能满足文案的出口；{@code source} 形参天然就是「谁造成的」</td></tr>
 * </table>
 *
 * <p><b>依赖方向说明</b>：{@code ArenaDamage}（combat 包）回调 {@code data.role} 包，
 * 而 {@code combat/RoleSkills} 早已 import {@code data.role.RoleSkill}，
 * 所以<b>不是新增的依赖方向</b>，不存在循环依赖风险。</p>
 *
 * <p><b>⚠ 决斗中 heal() 完全无效</b>：{@code DuelHealGate#onHeal} 把
 * {@code LivingHealEvent} 压成 0、{@code ArenaFreeze#onHeal} 直接 cancel。
 * 所以本类的治疗走 {@code setHealth} 而不是 {@code heal()} —— 与
 * {@code ChipLethalGuard}（不死图腾）同一处理。这也是「星斗场的血量不走 heal」
 * 这条既有设计的延续。</p>
 */
public final class VampireSkillAdapter implements RoleSkill {

    /** 吸血鬼在 {@code RoleCards.NAMES} 里的编号（<b>1 起算</b>），与 {@code Skills} 的配置键同源 */
    public static final int ROLE_VAMPIRE = 4;

    /** 主动 / 潜能效果的持续时间（秒）。文案：「持续90s」。 */
    public static final int DURATION_SECONDS = 90;

    /**
     * 「力量 1」的 amplifier = <b>0</b>（界面显示「力量 I」，+3 攻击力）。
     *
     * <p>⚠ 文案的「1」是<b>等级</b>不是 amplifier。写成 1 会变成「力量 II」（+6）。
     * 完整换算见类注释的表格。</p>
     */
    public static final int STRENGTH_AMPLIFIER = 0;

    // 被动「血量 < 50% 时攻击力 +30%」的数值常量已迁到
    //   combat/HalfHpAttribute#VAMPIRE_MULTIPLIER（2026-11-17）
    // 原因：那条加成改成原版 ATTACK_DAMAGE 的属性修饰符，与护齿 +4 / 肾上腺素 +8 同处管理。
    // 本类不再保留同义常量 —— 留一份副本，改阈值时必然漂移。

    /** 吸血：治疗量 = 本次星斗伤害 × 50%。 */
    public static final double LIFESTEAL_RATIO = 0.50D;

    /**
     * 吸血印记的层数上限：<b>恒 1 层</b>。
     *
     * <p>文案只说「获得吸血印记」，没说可叠层，且印记在这里只是「有没有」的标记。
     * 与 {@link SealDef#VAMPIRIC_BLOOD} 的 {@code cap()} 同源。</p>
     */
    public static final int VAMPIRIC_BLOOD_LAYERS = 1;

    @Override
    public boolean onActive(ServerPlayer player) {
        int ticks = DURATION_SECONDS * 20;

        // ① 力量 I（amplifier 0 = 等级 I = +3 攻击力）
        //    ambient=false, visible=true, showIcon=true —— 与 NunSkillAdapter 同款：
        //    保留粒子与 HUD 图标，玩家看得见自己身上有力量。
        player.addEffect(new MobEffectInstance(
                MobEffects.DAMAGE_BOOST, ticks, STRENGTH_AMPLIFIER, false, true, true));

        // ② 吸血印记（90s）：MobEffect 承载「是否生效 + 时长」，层数只做 HUD 标记。
        //    两个效果同一个 ticks，所以起止天然一致。
        //    ⚠ 这里传的是 DeferredHolder 本身（它实现了 Holder<MobEffect>），
        //      不能 .get() —— MobEffectInstance 的构造参数要 Holder，不是 MobEffect。
        //      与 CardEffects 里 new MobEffectInstance(DiceGameMod.FRAMED, ...) 同款。
        player.addEffect(new MobEffectInstance(
                DiceGameMod.VAMPIRIC_BLOOD, ticks, 0, false, true, true));
        RoleSeals.set(player, SealDef.VAMPIRIC_BLOOD.key(), VAMPIRIC_BLOOD_LAYERS);
        // 印记层数变了 → 推给客户端（HUD 要画「吸血」图标）。
        // ChipLayerSync 现在会按 SealDef.store 去 RoleSeals 读值（v39 起）。
        com.besson.dice_game.chip.layer.ChipLayerSync.push(player);

        // ③ 潜能：开启技能时自身血量视为 50% 以下，持续与技能一致（90s）。
        boolean potential = RoleState.potential(player);
        if (potential) {
            CombatConditions.forceBelowHalf(player, ticks);
            // ⚠ 必须立刻刷一次属性：forceBelowHalf 只写了一个 NBT 到期时刻，
            //   <b>不产生任何事件</b>。不刷的话，护齿 +4 / 肾上腺素 +8 / 本卡自己的
            //   ×1.3 要等到下一次受伤或回血才挂上 —— 玩家会看到「开了技能但攻击力没涨」。
            //   到期那一侧由 HalfHpEvents#onServerTick 的到期表兜住（那里也不需要事件）。
            com.besson.dice_game.combat.HalfHpAttribute.refresh(player);
        }

        // ④ 筹码 S2「释放技能」阶段（特斯拉线圈 / 潮涌引擎等）。
        //    必须排在 startCooldown 之前：潮涌引擎要减「本次技能刚挂上的冷却」，
        //    顺序反了它就减不到（见 ChipAbilities 的 tech_surge 注释）。
        ChipEngine.dispatchSkillCast(player, null);

        // ⑤ 效果已经落地 → 写冷却（§162：确认生效才扣冷却）
        int cd = Math.max(1, Skills.cooldownOf(ROLE_VAMPIRE));
        RoleSkills.startCooldown(player, cd * 20, cd * 20);

        DiceGameMod.LOGGER.info("[技能] 吸血鬼 {} 主动：力量 I（amplifier {}）+ 吸血印记 {}s{}（冷却 {}s）",
                player.getName().getString(), STRENGTH_AMPLIFIER, DURATION_SECONDS,
                potential ? " + 潜能（视为半血）" : "（未突破，无覆盖）", cd);
        return true;
    }

    // ------------------------------------------------------------------
    // 被动：血量 < 50% 时攻击力 +30%
    //   已迁到 combat/HalfHpAttribute（原版 ATTACK_DAMAGE 属性修饰符，2026-11-17）
    //   挂/摘时机见 combat/HalfHpEvents。本类不再有被动攻击力的任何入口。
    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    // 吸血：造成星斗伤害时治疗自己 50%
    //   接线点：ArenaDamage#apply（星斗伤害的唯一出口）
    // ------------------------------------------------------------------

    /**
     * 造成一次星斗伤害之后的吸血回调（由 {@code ArenaDamage#apply} 调用）。
     *
     * <p>三个前置条件全满足才回血：</p>
     *
     * <ol>
     *   <li>施法者是玩家（{@code ArenaDamage} 的 {@code source} 可能是 null 或生物）；</li>
     *   <li>装备的是吸血鬼卡（{@link #isVampire}）；</li>
     *   <li>身上有吸血印记（{@link #hasVampiricBlood}）。</li>
     * </ol>
     *
     * <p><b>治疗量</b>：{@code ceil(applied × 0.5)}，{@code applied} 是
     * {@code ArenaDamage#apply} 返回的<b>实际扣血量</b>（护甲/抗性/黄心之后的净变化），
     * 与文案「此次星斗伤害」同口径 —— 用公式值会在「打黄心、实际 0」时凭空回血。</p>
     *
     * <p><b>⚠ 走 {@code setHealth} 不走 {@code heal()}</b>：决斗中
     * {@code DuelHealGate} / {@code ArenaFreeze} 会把 {@code LivingHealEvent} 压成 0
     * 或直接 cancel，{@code heal()} 在决斗里等于无效。而吸血恰恰主要发生在决斗里。
     * 与 {@code ChipLethalGuard}（不死图腾）同一处理。</p>
     *
     * <p>治疗量钳到生命上限，且<b>不溢出成疗愈层数</b>（那是「守护协议」筹码的效果，
     * 不能因为吸血鬼回血白送层数）。</p>
     *
     * @param player  造成伤害的玩家
     * @param applied 本次星斗伤害的<b>实际扣血量</b>（&le; 0 直接忽略）
     */
    public static void onStarlightDamage(ServerPlayer player, int applied) {
        if (player == null || applied <= 0) {
            return;
        }
        if (!isVampire(player) || !hasVampiricBlood(player)) {
            return;
        }
        float max = player.getMaxHealth();
        float before = player.getHealth();
        if (before >= max) {
            return;   // 满血不白算，省一次写血量 + 日志
        }
        int heal = Math.max(1, (int) Math.ceil(applied * LIFESTEAL_RATIO));
        float after = Math.min(max, before + heal);
        if (after <= before) {
            return;
        }
        player.setHealth(after);
        // 虚拟血量快照要跟着刷新，否则界面血条不涨（refreshHp 只读真实值，不写实体）。
        com.besson.dice_game.combat.ArenaStats.refreshHp(player);
        // ⚠ 这里是 setHealth、<b>绕过 LivingHealEvent</b>（决斗中 heal() 被 DuelHealGate /
        //   ArenaFreeze 拦死，所以吸血只能直接写血量）。而「半血类攻击力加成」
        //   （护齿 +4 / 肾上腺素 +8 / 本卡 ×1.3）靠回血事件摘除 —— 事件被绕过后
        //   必须在这里补一次，否则「吸血把自己吸回 50% 以上」时加成会一直挂着。
        com.besson.dice_game.combat.HalfHpAttribute.refresh(player);
        DiceGameMod.LOGGER.info("[吸血鬼] {} 吸血：星斗伤害 {} → 治疗 {}（{} -> {}）",
                player.getName().getString(), applied, (int) (after - before), before, after);
    }

    /**
     * 身上是否有「吸血印记」的<b>效果</b>（吸血是否生效的唯一判据）。
     *
     * <p>读 MobEffect 而不是读 {@code RoleSeals} 的层数：层数只是 HUD 标记，
     * 时长由效果管。两者由 {@link VampiricBloodExpiry} 保持同步，
     * 但<b>生效判据只有效果这一个真源</b> —— 这样「效果到期但层数没清干净」
     * 也不会让吸血多活一段时间（宁可少回血，不可多回血）。</p>
     */
    public static boolean hasVampiricBlood(ServerPlayer player) {
        return player != null && player.hasEffect(DiceGameMod.VAMPIRIC_BLOOD);
    }

    /** 这个玩家当前装备的是不是吸血鬼（role_04）的技能卡。 */
    public static boolean isVampire(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_VAMPIRE;
    }
}
