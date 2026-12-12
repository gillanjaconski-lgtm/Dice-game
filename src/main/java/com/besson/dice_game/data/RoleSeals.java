package com.besson.dice_game.data;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import com.besson.dice_game.DiceGameMod;

/**
 * 印记层数存储（<b>方案 B</b>：写在「玩家当前装备的那张技能卡」的
 * {@link DiceGameMod#ROLE_SEALS} 组件上）。
 *
 * <h2>为什么从「跟随人」改成「跟随卡」</h2>
 *
 * <p>旧实现 {@code data/Seals.java} 把层数写在玩家的 {@code persistentData} 的
 * {@code dice_game_seals} 子标签里——<b>跟着人走</b>。用户在 2026-11-17 明确要求改成
 * <b>跟着技能卡走</b>：印记是「这张卡练出来的东西」，把卡取下放进箱子、换给别人，
 * 层数应该原样跟过去；反过来，同一个人换一张卡，也不该继承上一张卡的印记。</p>
 *
 * <p>这一点与 {@link RoleCardData}（等级 / 潜能）的口径一致：
 * 养成数据全部挂在卡物品的组件上，玩家身上只挂「当前装备的那张卡」（{@link RoleEquip}）。</p>
 *
 * <h2>2026-11-17：三套印记存储统一到本类</h2>
 *
 * <p>迁移前并存三套：{@code RoleSeals}（本类，已闭环）、{@code RoleCardData.foxfire}（role_22 小狐狸）、
 * {@code RoleCardData.seal}（收容生物，<b>死字段、零调用</b>）。现在全部收进本类的
 * {@code Map<String, Integer>}：{@code RoleCardData} 只剩 {@code (level, potential)} 两个字段，
 * 不再为「多一种长驻资源」而改动它的 {@code STREAM_CODEC}。</p>
 *
 * <h2>存储结构</h2>
 *
 * <p>一张卡上是一个 {@code Map<String, Integer>}（印记名 → 层数），键<b>不预设</b>：
 * 每个角色用自己的键，互不干扰。已知的印记名见各角色的实装类，例如</p>
 *
 * <ul>
 *   <li>{@link #KEY_LIFE_INSURANCE}「人身保险」——role_01 老板娘，上限 1，死亡消耗；</li>
 *   <li>{@link #KEY_TRANSFER_ACCUM} 转账累计金额——role_01 老板娘，满 50 折 1 层；</li>
 *   <li>{@link #KEY_FOXFIRE}「狐火」——role_22 小狐狸，<b>无上限</b>，只是「追击的燃料」；</li>
 *   <li>{@link #KEY_KOI}「龙鳞」——<b>role_30 锦鲤</b>，上限 4，死亡清零。</li>
 * </ul>
 *
 * <h2>为什么上限不写死在存储层</h2>
 *
 * <p>各角色的印记上限完全不一样（人身保险 1、龙鳞 4、蓄势无上限……），
 * 所以 {@link #add} 的 {@code cap} 由<b>调用方</b>传；{@link #set}/{@link #add} 只做
 * 「非负 + 不超过 {@link #MAX_LAYERS}」的物理保护，不做语义上限。</p>
 *
 * <p>同理，清除规则（死亡清零 / 消耗一层 / 永不清）也由各角色自己决定，
 * {@link #clear} 与 {@link #clearAll} 只是工具。</p>
 *
 * <h2>没有装备技能卡时</h2>
 *
 * <p>{@link #get} 返回 0，{@link #set} 静默忽略（没有卡就没有地方写）。
 * 这条规则让所有调用方都不必自己判空。</p>
 */
public final class RoleSeals {

    /**
     * 单张卡上印记层数的物理上限（防脏数据/溢出，不是语义上限）。
     *
     * <p>2026-11-17 从 {@code 99} 提到 {@code 9999}；2026-11-19 用户要求「永久成长类印记不设上限」，
     * 再提到 {@link Integer#MAX_VALUE}{@code - 1}（保留 1 级余量，防 {@code value + delta} 溢出成负）。
     * 这只是防溢出/脏数据的<b>硬闸</b>，语义上限仍由各调用方自己传的 {@code cap} 决定：</p>
     * <ul>
     *   <li>进度型（转账累计 49 / 折券 26 / 忍者复制 2 / 废品 3）—— 语义 cap 兜底，满即清零，不受影响；</li>
     *   <li>语义固定型（人身保险 1 / 龙鳞 4 / 休养生息 / 运功 / 太刀等）—— 各自 cap 兜底，不受影响；</li>
     *   <li>永久线性成长、无封顶语义者（忍者效果牌伤害、熊猫生命上限、狐火燃料、太刀潜能层数等）—— 
     *       现在真正放开，可以随对局长期累积到 {@code Integer.MAX_VALUE - 1}。</li>
     * </ul>
     * <p>存储是 {@code int}，normal 对局远达不到上限，实际等价于「不设上限」。</p>
     */
    public static final int MAX_LAYERS = Integer.MAX_VALUE - 1;

    /** role_01 老板娘：转账累计金额（满 {@code 50} 折 1 层「人身保险」）。 */
    public static final String KEY_TRANSFER_ACCUM = "transfer_accum";

    /** role_01 老板娘：「人身保险」，上限 1，死亡时消耗 1 层免除金币惩罚。 */
    public static final String KEY_LIFE_INSURANCE = "life_insurance";

    /**
     * role_22 小狐狸：「狐火」层数的存储键。
     *
     * <p><b>用户确认（2026-11-17）：狐火只是「追击的燃料」，本身无任何被动效果。</b>
     * 层数只在一个地方被消费——追击触发时扣 1 层（{@code ChaseEngine#fire}），
     * 并参与追击伤害公式 {@code 施加方攻击力 + 狐火层数 - 守方基础防御}。
     * 除此之外<b>不给</b>攻击力 / 护甲 / 速度等任何加成，也不因层数多而改变其它行为。</p>
     *
     * <p><b>无上限</b>（用户早期口径「狐火无上限」+ 现在确认它只是燃料，攒多少层就代表
     * 能触发多少次追击）。但物理上仍受 {@link #MAX_LAYERS} 保护，所以调用 {@link #add} 时
     * 传 {@code Integer.MAX_VALUE} 会被钳到 {@link #MAX_LAYERS}。</p>
     */
    public static final String KEY_FOXFIRE = "foxfire";

    /**
     * role_30 锦鲤：「龙鳞」印记的存储键。
     *
     * <p>⚠ 名字保留旧的 {@code "koi"}（锦鲤 = koi），<b>不要</b>和 role_24 蛟龙的「蓄势」混。
     * 蛟龙是 {@code role_24}（副输出，印记「蓄势」，来自主动技能），
     * 锦鲤是 {@code role_30}（主输出，印记「龙鳞」，来自效果牌「酒」）——两个完全不同的角色。</p>
     */
    public static final String KEY_KOI = "koi";

    /**
     * role_24 蛟龙：「蓄势」层数的存储键。
     *
     * <p>文案 {@code 角色升级文案.txt:111-114}：</p>
     * <pre>
     * 主动：……并使自身获得一层"蓄势"。技能开启时范围内每有一名玩家，使获得的"蓄势"层数+1。
     * 被动："蓄势"层数≥10层后，攻击力+4。
     * 潜能突破：每有一层"蓄势"，使自身攻击力+1%。
     * </pre>
     *
     * <p><b>用户确认（2026-11-19）</b>：蓄势层数<b>死亡不清零、卸卡清零、绑定技能卡</b>
     * （存技能卡的 {@link DiceGameMod#ROLE_SEALS} 组件）、<b>无上限</b>。
     * 语义上无封顶，物理闸为 {@link #MAX_LAYERS}。</p>
     *
     * <p>⚠ 与锦鲤 {@link #KEY_KOI}「龙鳞」不是一回事：蛟龙是 role_24（蓄势来自主动技能），
     * 锦鲤是 role_30（龙鳞来自效果牌「酒」）。</p>
     */
    public static final String KEY_JIAOLONG_XUSHI = "jiaolong_xushi";
    /**
     * role_19 调查员：「新人调查员」技能层数的存储键。
     *
     * <p>层数唯一用途是「活体书页」的伤害 —— 公式 {@code 2 + 层数}，每次用「活体书页」
     * 命中后 +1（{@code card.effect.CardEffects} 的 {@code tome} 分支）。</p>
     *
     * <p><b>2026-11-17 迁移</b>：旧实现把层数写在玩家的 {@code persistentData}
     * （键 {@code dice_game_investigator_layers}），<b>跟着人走</b>；现在统一进
     * {@link #KEY_INVESTIGATOR}，<b>跟着技能卡走</b>。语义变化：</p>
     *
     * <ul>
     *   <li>卸下技能卡 → 层数<b>留在卡上</b>，玩家身上读不到（{@link #get} 返回 0）；</li>
     *   <li>换一张卡 → 新卡看不到旧卡的层数；</li>
     *   <li>把卡交易给别人 → 层数跟着卡过去（这正是用户「印记跟随技能卡」的口径）。</li>
     * </ul>
     *
     * <p>旧玩家 NBT 里的 {@code dice_game_investigator_layers} 不再被读取，
     * 等价于「旧存档的调查员层数归零」——这是迁移的既定代价，不做数据搬迁
     * （旧值没有卡的归属，搬过去等于凭空给卡加层）。</p>
     */
    public static final String KEY_INVESTIGATOR = "investigator_layers";

    /** 调查员层数上限（防「活体书页」伤害被刷到不可控）。 */
    public static final int INVESTIGATOR_MAX = 99;

    /**
     * role_19 调查员「潜能印记」层数（满 9 清空并进冷却）。与 {@link #KEY_INVESTIGATOR}
     * （书页加成，永久成长不清零）<b>分开</b>存储。
     *
     * <p>2026-11-19 拆分：上一批实装的 {@code InvestigatorSkillAdapter.onCardDamage} 潜能
     * 错用了 {@link #KEY_INVESTIGATOR}，把「潜能 9 层」和「书页加成」混在同一个键里。
     * 现独立出本键，潜能走本键、书页加成仍走 {@link #KEY_INVESTIGATOR}。</p>
     */
    public static final String KEY_INVESTIGATOR_POTENTIAL = "investigator_potential_layers";
    public static final int INVESTIGATOR_POTENTIAL_MAX = 9;

    /**
     * role_03 忍者：已用效果牌次数（0..{@code NinjaSkillAdapter.USES_PER_RETURN - 1} = 0..2）。
     *
     * <p>满 3 次返还最后使用的效果牌并归零。存<b>技能卡</b>上（文案对潜能的明确要求
     * 「数据记入技能卡」，被动保持同一套口径）：卸卡冻结、换卡不继承、交易跟着卡走。</p>
     *
     * <p><b>⚠ 这里刻意<b>不</b>存「最后使用的卡牌 id」</b>：本组件只能存 int，而卡牌 id 是字符串。
     * 忍者的被动在「第 3 次使用」的瞬间触发，此刻「最后使用的效果牌」就是正在结算的那张牌，
     * 所以返还对象直接由调用方传入，<b>不需要任何持久化</b>。完整论证见
     * {@code data/role/NinjaSkillAdapter} 类注释的「方案 E」一节。</p>
     */
    public static final String KEY_NINJA_CARD_USES = "ninja_card_uses";

    /**
     * role_03 忍者 · 潜能：效果牌伤害永久加成（每触发一次被动 +1）。
     *
     * <p>读取点 {@code chip/ChipHooks#cardDamage}（效果牌伤害的唯一出口），
     * 所以只影响效果牌，不影响战斗牌 / 技能伤害 / 星斗场决斗伤害。</p>
     */
    public static final String KEY_NINJA_DMG_BONUS = "ninja_dmg_bonus";

    /**
     * role_20 机械师：主动轰炸的「初始伤害永久加成」（每达成潜能条件 +1，<b>永久无上限</b>）。
     *
     * <p>文案 {@code 角色升级文案.txt:109}：潜能突破「本次轰炸次数≥4时……使主动技能的初始伤害永久+1」。
     * 存<b>技能卡</b>的印记组件（跟着卡走：卸卡冻结、换卡不继承、交易跟卡走），
     * 读取点 {@code data/role/MechanicSkillAdapter#mechanicInitialBonus}，写点在同一类 {@code onActive} 的潜能分支。
     * 与 {@link #KEY_NINJA_DMG_BONUS} 同口径；无语义上限，物理闸 {@link #MAX_LAYERS}。</p>
     */
    public static final String KEY_MECHANIC_INITIAL_DMG = "mechanic_initial_dmg";

    /**
     * role_08 好吃熊猫：被动「每次使用美食牌使自身生命上限 +2」的<b>永久累积值</b>。
     *
     * <p>文案 {@code 角色升级文案.txt:101-104}：「每次使用美食牌使自身生命上限+2
     * （数据记录至该技能卡）」。这里的值只是「累积了多少 +2」，即加到 MAX_HEALTH 上的<b>修饰符数值</b>
     * （每使用一张美食牌 +2）。它不是「印记」，不进 {@link com.besson.dice_game.seal.SealDef#ALL}，
     * 因此 HUD 不画它——与 {@link #KEY_TRASH_DMG} / {@link #KEY_NINJA_DMG_BONUS} 同口径。
     *
     * <p>存储载体：技能卡的 {@code ROLE_SEALS} 组件（<b>跟着卡走</b>：卸卡冻结、换卡不继承、交易跟着走）。
     * 实际生效由 {@link com.besson.dice_game.data.role.PandaHealth} 挂到 MAX_HEALTH 修饰符上。
     */
    public static final String KEY_PANDA_HP = "panda_hp";

    /**
     * role_08 好吃熊猫：潜能②「使用美食牌时把增益扩散至周围 6 米玩家」的<b>开关标记</b>。
     *
     * <p>潜能一旦突破就永久生效，本身不需要累计值。这里不单独存——直接用
     * {@link RoleCardData#potential()} 判。此常量仅作备注，说明熊猫潜能②没有独立计数。
     */
    public static final String KEY_PANDA_NOTE = "panda_note";

    /**
     * role_11 中华娘：「休养生息」印记的存储键。
     *
     * <p>文案 {@code 角色升级文案.txt:147-151}：放过目标时 +1 层（上限 5）；发起的决斗结束时
     * -1 层；若结束时满 5 层则改为 -3 层并对 6 米内生物造成 80% 本场伤害的星斗伤害。</p>
     *
     * <p>作用<b>于自己</b>、跟随技能卡（{@link #KEY_FOXFIRE} 同口径），
     * 定义见 {@link com.besson.dice_game.seal.SealDef#REST}。</p>
     */
    public static final String KEY_REST = "xiu_yang_sheng_xi";

    /** 「休养生息」印记上限（文案：上限 5 层）。 */
    public static final int REST_CAP = 5;

    /**
     * role_11 中华娘：「运功」印记的存储键。
     *
     * <p>来自主动技能：把当前「休养生息」层数<b>等量转化</b>为「运功」。
     * 决斗结束后 -1 层；决斗造成的最终伤害额外 +10% × 运功层数。
     * 上限 {@link #YUNGONG_CAP}（用户 2026-11-17 裁定：运功与休养生息层数上限均为 5）。
     * 定义见 {@link com.besson.dice_game.seal.SealDef#YUNGONG}。</p>
     */
    public static final String KEY_YUNGONG = "yun_gong";

    /** 「运功」印记上限（用户 2026-11-17 裁定：与休养生息同为 5 层）。 */
    public static final int YUNGONG_CAP = 5;

    /** 中华娘在 {@code RoleCards} 里的编号（1 起算）。 */
    public static final int ROLE_CHINESE_GIRL = 11;

    /** 「运功」每层：决斗最终伤害额外 +10%。 */
    public static final double YUNGONG_PER_LAYER = 0.10D;

    /** role_06 售货员（lang 名「售货员」/ 文案「打工人」）在 {@code RoleCards} 里的编号（1 起算）。 */
    public static final int ROLE_SALESMAN = 6;

    /** role_08 好吃熊猫在 {@code RoleCards} 里的编号（1 起算）。 */
    public static final int ROLE_PANDA = 8;

    /** 好吃熊猫使用饱食度恢复 ≥8 的美食牌时生命上限的增量（+1）。 */
    public static final int PANDA_HP_PER_FOOD = 1;

    /**
     * 好吃熊猫生命上限累积的物理上限（防脏数据；文案未写上限）。
     *
     * <p>单张美食牌 +2，取 {@code 9999} 与 {@link #MAX_LAYERS} 同量级即可满足长期对局；
     * 真实上限交给引擎（MAX_HEALTH 本身有 {@code 1024} 的硬顶，见属性修饰符注释）。
     */
    public static final int PANDA_HP_CAP = 9999;

    /** role_06 售货员：「优惠券」印记（上限 1，被动每销毁 27 张牌 +1 层；进店时消耗 1 层）。 */
    public static final String KEY_COUPON = "coupon";

    /** role_06 售货员：「千金坠」印记（上限 1，潜能：开主动 +1 层；与悬赏目标决斗时消耗）。 */
    public static final String KEY_QIANJIN = "qianjin";

    /**
     * role_07 垃圾桶：「废品回收」印记 —— 上限 3，满 3 层<b>清空</b>并使自身伤害永久 +1。
     *
     * <p>文案 {@code 角色升级文案.txt:126-129}：「每使用主动技能击杀目标后获得 1 印记『废品回收』，
     * 达到 3 层后清空并使自身伤害永久 +1（数据记录至该技能卡）。」</p>
     *
     * <p><b>印记本身就是计数器</b>：因为「满 3 层清空」，不需要额外的 progress 键
     * （不同于老板娘 {@link #KEY_TRANSFER_ACCUM} / 售货员 {@link #KEY_COUPON_PROGRESS}，
     * 那两个是「累计到阈值再折成印记」，这里印记层数直接就是计数）。</p>
     *
     * <p>作用于自己、跟随技能卡（{@link #KEY_NINJA_DMG_BONUS} 同口径），
     * 定义见 {@link com.besson.dice_game.seal.SealDef#SCRAP}。</p>
     */
    public static final String KEY_SCRAP = "scrap";

    /** 「废品回收」印记上限（文案：满 3 层清空）。 */
    public static final int SCRAP_CAP = 3;

    /**
     * role_07 垃圾桶：自身伤害永久加成（每满 3 层「废品回收」+1，记入技能卡）。
     *
     * <p>读取点：{@link com.besson.dice_game.combat.ArenaDamage#apply} ——
     * 星斗伤害的<b>唯一出口</b>。因为垃圾桶自身造成的伤害（主动 5 伤害、决斗伤害）
     * 全部经过这个出口，所以在这里加就正好是文案「自身伤害永久 +1」。
     * 加成只对「施法者是垃圾桶」的星斗伤害生效（非垃圾桶恒 0）。</p>
     */
    public static final String KEY_TRASH_DMG = "trash_dmg";

    /**
     * role_06 售货员：被动「每销毁 27 张卡牌」的<b>累计器</b>（0..26）。
     *
     * <p>这不是「印记」，只是内部计数器——借 {@link RoleSeals} 的 {@code Map<String,Integer>}
     * 存到技能卡上（跟随卡）。它<b>不</b>在 {@link com.besson.dice_game.seal.SealDef#ALL} 里，
     * 所以 HUD 不会把它当印记画出来。语义同老板娘 {@link #KEY_TRANSFER_ACCUM}：
     * 满 27 给 1 层优惠券后<b>清零</b>（不存余数）；优惠券已满时累计器保持 0、不再累计。</p>
     */
    public static final String KEY_COUPON_PROGRESS = "coupon_progress";

    /**
     * role_13 太刀侍卫：「层数」的存储键（文案「获得1层数，上限3层」）。
     *
     * <p>文案 {@code 角色升级文案.txt:174-176}：</p>
     * <pre>
     * 被动：星斗场内造成伤害、闪避成功或开启主动技能造成伤害时获得1层数，上限3层。
     *      每层使攻击力+1，3层时额外增加2攻击力（数据记在技能卡）。
     * 潜能突破：被动加攻不再有上限。
     * </pre>
     *
     * <p><b>语义</b>：这是太刀的核心养成资源——既是「攻击力加成的来源」（每层 +1，满 3 层再 +2），
     * 也是主动技能「居合斩」的消耗/获得单位（开技能时若满 3 层 → 消耗 2 层 + 得一张居合斩；
     * 未满 → +1 层）。用 {@link SealStore#ROLE} 存（跟随技能卡，数据记技能卡）。</p>
     *
     * <p>层数上限 {@link #TACHI_LAYERS_CAP} = 3（普通）；潜能突破后层数上限取消
     * （见 {@link com.besson.dice_game.data.role.TachiGuardSkillAdapter#layerCap}）。</p>
     */
    public static final String KEY_TACHI_LAYERS = "tachi_layers";

    /** 太刀侍卫层数上限（文案「上限3层」，普通形态）。 */
    public static final int TACHI_LAYERS_CAP = 3;

    /** 太刀侍卫每层攻击力加成（文案「每层使攻击力+1」）。 */
    public static final int TACHI_ATTACK_PER_LAYER = 1;

    /** 太刀侍卫满 3 层时额外攻击力（文案「3层时额外增加2攻击力」）。 */
    public static final int TACHI_ATTACK_BONUS_AT_CAP = 2;

    /** role_13 太刀侍卫在 {@code RoleCards} 里的编号（1 起算）。 */
    public static final int ROLE_TACHI_GUARD = 13;

    /** 锦鲤在 {@link RoleCards} 里的编号（1 起算）。 */
    public static final int ROLE_KOI = 30;

    /** 锦鲤印记「龙鳞」上限（文案：最高 4 层）。 */
    public static final int KOI_MAX = 4;

    /**
     * role_30 锦鲤：<b>旧版</b>「反击」印记的存储键（★ 2026-12 已废弃，保留仅用于清理旧档残留）。
     *
     * <p>文案（角色升级文案.txt 锦鲤段）：主动「获得一张效果牌『酒』和<b>一层反击</b>」。</p>
     *
     * <p><b>★ 2026-12 统一</b>：反击资源一律走玩家持久化 NBT 的 {@code Counters}
     * （与酒葫芦「酒」的 {@code Counters.add(player, 1)} 同一口径），
     * {@code KoiSkillAdapter#onActive} 不再写本键，判定 / 消耗（{@code ArenaBattle#counterAvailable()}、
     * {@code ArenaBattle#extend()}、{@code ArenaBattles#fireCounterDuel}、{@code ArenaFreeze}）
     * 也<b>不再读</b>本键 —— 旧档若残留本键会变成「隐形反击」，故统一由
     * {@link #clearLegacyKoiCounter} 在死亡 / 消费兜底时清掉。</p>
     */
    public static final String KEY_COUNTER = "koi_counter";

    /** 锦鲤「反击」印记上限（文案：一层）。★ 2026-12 起仅用于旧档残留钳制。 */
    public static final int KOI_COUNTER_MAX = 1;

    /** 龙鳞每层：攻击 +5%、能量上限 +1（减伤另见 {@link #KOI_REDUCTION_PER_LAYER}）。 */
    public static final double KOI_PER_LAYER = 0.05D;

    /**
     * 龙鳞每层的<b>减伤</b>比例（4%）。
     *
     * <p>2026-12 调整：减伤由 5% 下调为 4%，攻击加成仍为 {@link #KOI_PER_LAYER} = 5%。
     * 减伤走独立乘数 {@code 1 - koiReduction}，不并进 Σ百分比。</p>
     */
    public static final double KOI_REDUCTION_PER_LAYER = 0.04D;

    /**
     * role_16 黑市掌权人：被动「赏金层数」的存储键。
     *
     * <p>文案 {@code 角色升级文案.txt:73-76}：</p>
     * <pre>
     * 被动：使其他玩家获得卡牌时获得1层赏金。自身每有6赏金层数，攻击力+1，护甲值+1。
     * </pre>
     *
     * <p><b>2026-11-18 用户裁定</b>：「赏金层数是保存在技能卡，不放到玩家nbt。」
     * 所以本层数从旧的 {@code LayerStore.BOUNTY}（玩家 {@code persistentData}）迁到
     * 技能卡的 {@link DiceGameMod#ROLE_SEALS} 组件（<b>跟着卡走</b>：
     * 卸卡冻结 / 换卡不继承 / 交易跟走），与其它 role_XX 印记一套口径。</p>
     *
     * <p><b>⚠ 与「赏金筹码层数」不是一回事</b>：{@code LayerStore.BOUNTY} 是筹码
     * （小袋 / 大袋 / 破损金币袋）自带的「金币产出加成层数」，由
     * {@code BountyFormula} 读、商店买卖都吃它，与黑市掌权人无关。本项目<b>不</b>改那一段，
     * 黑市被动赏金独立存在本键里。</p>
     *
     * <p>获得途径（只有两种真正「施予」事件，且只给<b>施予者本人</b>）：
     * <ul>
     *   <li>「无中生有」(share_card) 的<b>发起者</b>是黑市 → 发起者 +1（目标是接收方，不加）；</li>
     *   <li>黑市主动放进别人商店的卡<b>被购买</b> → 放卡的黑市 owner +1（买家不加）。</li>
     * </ul></p>
     */
    public static final String KEY_BM_BOUNTY = "bm_bounty";

    /**
     * role_29 收容生物：「印记」的存储键（上限 1，死亡清零）。
     *
     * <p>文案（{@code 角色升级文案.txt} 收容生物段 + lang role_29）：</p>
     * <pre>
     * 潜能突破：骰点为1时获得一层印记，上限1。第一轮骰点为6时，将目标防御属性强制为0。
     *          开启主动技能时立刻获得一层印记。
     * 印记：该角色专属，持有时星斗场中作为攻方时第一轮骰点必为6，之后层数-1。
     * </pre>
     *
     * <p>获取：① 潜能骰点 = 1（{@code ContainmentSkillAdapter#onDicePoint}）；
     * ② 开启主动（{@code ContainmentSkillAdapter#onActive}）。上限 {@link #CONTAIN_CAP} = 1。</p>
     *
     * <p>消耗：持印记作为攻方时首轮骰点强制为 6，之后层数 -1
     * （{@code ContainmentSkillAdapter#forceFirstRoundSixIfSigil}）。死亡清零
     * （{@link com.besson.dice_game.data.role.ContainmentSigilEvents#onDeath}）。
     * 跟随技能卡（{@link SealStore#ROLE} 同口径：卸卡冻结、换卡不继承、交易跟走）。</p>
     */
    public static final String KEY_CONTAIN = "contain_sigil";

    /** 收容生物「印记」上限（文案「上限1」）。 */
    public static final int CONTAIN_CAP = 1;

    /** 词条「使用后获得 1 赏金」依附在任意技能卡上的赏金层数键（随卡走，不写玩家 NBT）。 */
    public static final String KEY_AFFIX_BOUNTY = "affix_bounty";

    /**
     * role_16 黑市被动赏金层数的物理上限（防脏数据；文案未写上限）。
     *
     * <p>文案只说「每有6赏金层数 +1」，没有封顶。这里取 {@link #MAX_LAYERS}（9999）作物理闸，
     * 让长局里也不会被静默截断，同时与其它印记同口径。</p>
     */
    public static final int BM_BOUNTY_CAP = MAX_LAYERS;

    private RoleSeals() {
    }

    // ------------------------------------------------------------------
    // 基础读写（通用，不预设任何角色）
    // ------------------------------------------------------------------

    /**
     * 该玩家<b>当前装备的那张技能卡</b>上的全部印记（不可变快照）。
     *
     * <p>没装备卡时返回空 Map。</p>
     */
    public static Map<String, Integer> all(ServerPlayer player) {
        ItemStack card = RoleEquip.stack(player);
        if (card.isEmpty()) {
            return Map.of();
        }
        Map<String, Integer> seals = card.get(DiceGameMod.ROLE_SEALS.get());
        return seals == null ? Map.of() : Map.copyOf(seals);
    }

    /** 读取印记层数（从玩家当前装备的技能卡读）；没装备卡 / 没这个键 → 0。 */
    public static int get(ServerPlayer player, String key) {
        if (key == null) {
            return 0;
        }
        ItemStack card = RoleEquip.stack(player);
        if (card.isEmpty()) {
            return 0;
        }
        Map<String, Integer> seals = card.get(DiceGameMod.ROLE_SEALS.get());
        if (seals == null) {
            return 0;
        }
        Integer value = seals.get(key);
        return value == null ? 0 : Math.max(0, Math.min(MAX_LAYERS, value));
    }

    /**
     * 设置印记层数（写回技能卡）。
     *
     * <p>写 0 = 删除这个键（保持组件干净）。<b>没装备技能卡时静默忽略。</b></p>
     */
    public static void set(ServerPlayer player, String key, int layers) {
        if (player == null || key == null) {
            return;
        }
        ItemStack card = RoleEquip.stack(player);
        if (card.isEmpty()) {
            if (KEY_KOI.equals(key)) com.besson.dice_game.data.role.KoiPassiveEvents.refresh(player);
            return;
        }
        int clamped = Math.max(0, Math.min(KEY_KOI.equals(key) ? KOI_MAX : MAX_LAYERS, layers));
        Map<String, Integer> current = card.get(DiceGameMod.ROLE_SEALS.get());
        int now = current == null || current.get(key) == null ? 0 : current.get(key);
        if (now == clamped) {
            // 同值也要修复缺失/错误属性；卡组件仍不重写。
            if (KEY_KOI.equals(key)) com.besson.dice_game.data.role.KoiPassiveEvents.refresh(player);
            return;
        }
        Map<String, Integer> next = current == null ? new HashMap<>() : new HashMap<>(current);
        if (clamped == 0) {
            next.remove(key);
        } else {
            next.put(key, clamped);
        }
        // §143 的教训：直接改附件里那个 ItemStack 实例再 setData 同一个对象，
        // NeoForge 侧不一定判定为变更（出现过「改了又回到旧值」）。
        // 所以先复制一份、在副本上改组件，再把副本塞回附件。
        ItemStack updated = card.copy();
        if (next.isEmpty()) {
            updated.remove(DiceGameMod.ROLE_SEALS.get());
        } else {
            updated.set(DiceGameMod.ROLE_SEALS.get(), Map.copyOf(next));
        }
        RoleEquip.set(player, updated);
        if (KEY_KOI.equals(key)) com.besson.dice_game.data.role.KoiPassiveEvents.refresh(player);
    }

    /**
     * 累加（带上限）。返回累加后的层数。
     *
     * <p>{@code cap} 由调用方给（各角色上限不同）；{@code delta} 可为负。</p>
     */
    public static int add(ServerPlayer player, String key, int delta, int cap) {
        int limit = Math.max(0, Math.min(MAX_LAYERS, cap));
        int now = Math.max(0, Math.min(limit, get(player, key) + delta));
        set(player, key, now);
        return now;
    }

    /** 清除某个印记（写 0 = 删键）。 */
    public static void clear(ServerPlayer player, String key) {
        set(player, key, 0);
    }

    /** 清除全部印记（该技能卡上的所有印记）。 */
    public static void clearAll(ServerPlayer player) {
        if (player == null) {
            return;
        }
        ItemStack card = RoleEquip.stack(player);
        if (card.isEmpty() || !card.has(DiceGameMod.ROLE_SEALS.get())) {
            com.besson.dice_game.data.role.KoiPassiveEvents.refresh(player);
            return;
        }
        ItemStack updated = card.copy();
        updated.remove(DiceGameMod.ROLE_SEALS.get());
        RoleEquip.set(player, updated);
        com.besson.dice_game.data.role.KoiPassiveEvents.refresh(player);
    }

    /**
     * 卸卡时仅清理「明确要求卸卡清零」或「纯瞬态镜像」的印记键，<b>保留</b>其余跟随技能卡的叠层。
     *
     * <p>历史教训（2026-11-17 提交 {@code 4cced4f}）：旧代码在 {@code RoleEquip.unequip} 里直接调用
     * {@link #clearAll}，把整张技能卡的 {@code ROLE_SEALS} 组件全部抹掉——导致锦鲤「龙鳞」、小狐狸「狐火」、
     * 垃圾桶永久加伤、熊猫生命上限等所有「跟随技能卡」的数据一卸卡就被直接清零，重装后永远丢失。</p>
     *
     * <p>现改为仅精准移除以下三类非持久键：</p>
     * <ul>
     *   <li>{@link #KEY_JIAOLONG_XUSHI}：role_24 蛟龙「蓄势」（2026-11-19 用户明确裁定卸卡清零）；</li>
     *   <li>{@code SealDef.VAMPIRIC_BLOOD}：role_04 吸血鬼「吸血」HUD 镜像（实际时长走玩家身上的 MobEffect，
     *       卸卡期间效果可能到期，留卡上会在重装时产生假图标）；</li>
     *   <li>{@link #KEY_TENTACLE_POTENTIAL_DMG}：role_27 魔物触手单次伤害临时快照。</li>
     * </ul>
     * <p>锦鲤 {@link #KEY_KOI}（龙鳞）、{@link #KEY_COUNTER}（反击）以及其余全部技能卡叠层/成长数据
     * 均随卡保留在 {@code ROLE_SEALS} 组件中：卸卡后玩家侧读为 0、不生效、HUD 立即消失，
     * 重新装备同一张卡时原样恢复并立即同步给客户端。</p>
     */
    public static void clearTransientOnUnequip(ServerPlayer player) {
        if (player == null) {
            return;
        }
        ItemStack card = RoleEquip.stack(player);
        if (card.isEmpty()) {
            return;
        }
        Map<String, Integer> current = card.get(DiceGameMod.ROLE_SEALS.get());
        if (current == null || current.isEmpty()) {
            return;
        }
        String vampiricKey = com.besson.dice_game.seal.SealDef.VAMPIRIC_BLOOD.key();
        boolean hasTransient = current.containsKey(KEY_JIAOLONG_XUSHI)
                || current.containsKey(vampiricKey)
                || current.containsKey(KEY_TENTACLE_POTENTIAL_DMG);
        if (!hasTransient) {
            return;
        }
        Map<String, Integer> next = new HashMap<>(current);
        next.remove(KEY_JIAOLONG_XUSHI);
        next.remove(vampiricKey);
        next.remove(KEY_TENTACLE_POTENTIAL_DMG);
        ItemStack updated = card.copy();
        if (next.isEmpty()) {
            updated.remove(DiceGameMod.ROLE_SEALS.get());
        } else {
            updated.set(DiceGameMod.ROLE_SEALS.get(), Map.copyOf(next));
        }
        RoleEquip.set(player, updated);
    }

    // ------------------------------------------------------------------
    // 小狐狸（role_22）的「狐火」燃料池
    //
    // 迁移自旧字段 RoleCardData.foxfire（2026-11-17 统一印记存储）。
    // 语义完全不变，只是换了存储载体：
    //   · 读写跟随「小狐狸那张技能卡」——旧实现也是挂在卡的 ROLE_DATA 组件上，
    //     所以「换卡/取下/交易」的行为与迁移前完全一致；
    //   · 决斗结束不清零、永久存卡（旧口径不变）；
    //   · **无上限**（旧口径不变），物理闸是 MAX_LAYERS。
    //
    // ⚠ 用户确认（2026-11-17）：狐火只是「追击的燃料」，本身无任何被动加成。
    //   所以本类**不提供**任何 foxfireBonus / 攻击加成 / 减伤之类的派生方法，
    //   层数只在 ChaseEngine 里被读一次（进伤害公式）和被扣一次（触发追击）。
    // ------------------------------------------------------------------

    /** 狐火层数（小狐狸；无上限、决斗结束不清零、永久存卡）。没装备卡 → 0。 */
    public static int foxfire(ServerPlayer player) {
        return get(player, KEY_FOXFIRE);
    }

    /**
     * 加狐火（可为负，钳到 0）。返回加完之后的值。
     *
     * <p>上限传 {@link Integer#MAX_VALUE}（= 无上限），实际被 {@link #add} 钳到
     * {@link #MAX_LAYERS}。小狐狸在决斗里每打出 3 点能量加 1 层。</p>
     */
    public static int addFoxfire(ServerPlayer player, int delta) {
        return add(player, KEY_FOXFIRE, delta, Integer.MAX_VALUE);
    }

    /**
     * 扣 1 层狐火（追击触发时用）。
     *
     * @return 是否扣成功；层数不足返回 {@code false} 且不扣
     */
    public static boolean spendFoxfire(ServerPlayer player) {
        if (foxfire(player) <= 0) {
            return false;
        }
        add(player, KEY_FOXFIRE, -1, Integer.MAX_VALUE);
        return true;
    }

    // ------------------------------------------------------------------
    // 调查员（role_19）的「新人调查员」层数
    //
    // ⚠ 迁移自 EffectCards 里写在玩家 persistentData 的
    //   dice_game_investigator_layers（2026-11-17 并入统一印记存储）。
    //   存储载体从「玩家 NBT」变成「技能卡的 ROLE_SEALS 组件」，
    //   所以层数从此跟随技能卡：卸卡冻结、换卡不继承、交易跟着走。
    //
    // 上限仍是 99（与迁移前一致），由下面的读写方法夹住 —— RoleSeals 的
    // 通用 MAX_LAYERS=9999 只是防脏数据的物理闸，不是这个角色的语义上限。
    // ------------------------------------------------------------------

    /** 调查员层数（读卡；夹在 [0, {@link #INVESTIGATOR_MAX}]）。没装备卡 → 0。 */
    public static int investigatorLayers(ServerPlayer player) {
        return Math.min(INVESTIGATOR_MAX, get(player, KEY_INVESTIGATOR));
    }

    /** 写调查员层数（夹在 [0, {@link #INVESTIGATOR_MAX}]；写 0 = 删键）。没装备卡 → 静默忽略。 */
    public static void setInvestigatorLayers(ServerPlayer player, int layers) {
        set(player, KEY_INVESTIGATOR, Math.max(0, Math.min(INVESTIGATOR_MAX, layers)));
    }

    /** 调查员层数 +1（「活体书页」命中后调用），返回加完之后的层数。 */
    public static int addInvestigatorLayer(ServerPlayer player) {
        return add(player, KEY_INVESTIGATOR, 1, INVESTIGATOR_MAX);
    }

    /**
     * 调查员「潜能印记」层数（读卡；夹在 [0, {@link #INVESTIGATOR_POTENTIAL_MAX}]）。
     * 没装备卡 → 0。
     */
    public static int investigatorPotentialLayers(ServerPlayer player) {
        return Math.min(INVESTIGATOR_POTENTIAL_MAX, get(player, KEY_INVESTIGATOR_POTENTIAL));
    }

    /**
     * 写调查员「潜能印记」层数（夹在 [0, {@link #INVESTIGATOR_POTENTIAL_MAX}]；写 0 = 删键）。
     * 没装备卡 → 静默忽略。
     */
    public static void setInvestigatorPotentialLayers(ServerPlayer player, int layers) {
        set(player, KEY_INVESTIGATOR_POTENTIAL, Math.max(0, Math.min(INVESTIGATOR_POTENTIAL_MAX, layers)));
    }

    // ------------------------------------------------------------------
    // 锦鲤（role_30）的「龙鳞」印记
    //
    // 写入点：EffectCards#commitUse（使用「酒」→ RoleSeals.add(..., KEY_KOI, 1, KOI_MAX)）。
    // 死亡清零：KoiPassiveEvents#onDeath（死亡当次清零 KEY_KOI 与 KEY_COUNTER）。
    // 跟随技能卡：存卡的 ROLE_SEALS 组件，卸卡随卡带走（不清空），重装原样恢复并推 HUD。
    // ------------------------------------------------------------------

    /** 锦鲤印记层数：只有装备着 role_30 的卡才可能非 0（卡上没这个键就是 0）。 */
    public static int koiLayers(ServerPlayer player) {
        if (!isKoi(player)) {
            return 0;
        }
        return Math.min(KOI_MAX, get(player, KEY_KOI));
    }

    /** 这个玩家当前装备的是不是锦鲤（role_30）的技能卡。 */
    public static boolean isKoi(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_KOI;
    }

    /**
     * 锦鲤减伤倍率（{@link #KOI_REDUCTION_PER_LAYER} = 4% × 龙鳞层数，夹在 [0, 0.16]）。
     *
     * <p>调用点：{@code ArenaBattle} / {@code SilentDuel} / {@code ChaseEngine}，
     * 都按「独立乘数 {@code 1 - koiReduction}」使用，不并进 Σ百分比。</p>
     */
    public static double koiReduction(ServerPlayer player) {
        return Math.min(KOI_MAX * KOI_REDUCTION_PER_LAYER,
                koiLayers(player) * KOI_REDUCTION_PER_LAYER);
    }

    /** 醉意攻击属性修饰量（0.05 × 层数），仅供KoiPassiveEvents聚合；战内禁止再次乘算。 */
    public static double koiAttackBonus(ServerPlayer player) {
        return koiLayers(player) * KOI_PER_LAYER;
    }

    /** 锦鲤能量上限加成（每层 +1，满 4 层时文案另给 +2，由决斗能量槽那边处理）。 */
    public static int koiEnergyBonus(ServerPlayer player) {
        return koiLayers(player);
    }

    /**
     * 锦鲤<b>旧版</b>「反击」印记层数（读卡；上限 {@link #KOI_COUNTER_MAX}）。
     *
     * <p>★ 2026-12 起<b>不再参与任何反击判定与消耗</b>（反击统一走 {@code Counters}），
     * 本方法仅用于「旧档残留」的读取与清理（见 {@link #clearLegacyKoiCounter}）。</p>
     */
    public static int koiCounterLayers(ServerPlayer player) {
        if (!isKoi(player)) {
            return 0;
        }
        return Math.min(KOI_COUNTER_MAX, get(player, KEY_COUNTER));
    }

    /**
     * ★ 2026-12：清掉旧档残留的锦鲤「反击」印记（{@link #KEY_COUNTER}）。
     *
     * <p>反击已统一到玩家持久化 NBT 的 {@code Counters}，旧档里留在技能卡上的这层印记
     * 若不清掉就是「隐形反击」（界面上看不到、判定也不再读，但键还在）。这里在
     * <b>死亡</b>与<b>反击消费兜底</b>两处调用，幂等：无残留时不做任何写入。</p>
     *
     * @return 是否真的清掉了残留（清掉时会推一次 HUD）
     */
    public static boolean clearLegacyKoiCounter(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        ItemStack card = RoleEquip.stack(player);
        if (card.isEmpty()) {
            return false;
        }
        Map<String, Integer> seals = card.get(DiceGameMod.ROLE_SEALS.get());
        if (seals == null || seals.get(KEY_COUNTER) == null || seals.get(KEY_COUNTER) <= 0) {
            return false;
        }
        clear(player, KEY_COUNTER);
        com.besson.dice_game.chip.layer.ChipLayerSync.push(player);
        return true;
    }

    // ------------------------------------------------------------------
    // 蛟龙（role_24）的「蓄势」层数
    //
    // 用户确认（2026-11-19）：死亡不清零、卸卡清零、绑定技能卡、无上限。
    // 存储载体 = 技能卡的 ROLE_SEALS 组件（跟着卡走：卸卡冻结/换卡不继承/交易跟走），
    // 与其它 role_XX 印记一套口径。
    // ------------------------------------------------------------------

    /** 蛟龙「蓄势」层数（读卡；夹在 [0, {@link #MAX_LAYERS}]）。没装备卡 → 0。 */
    public static int jiaolongXushi(ServerPlayer player) {
        return Math.min(MAX_LAYERS, get(player, KEY_JIAOLONG_XUSHI));
    }

    /** 写蛟龙「蓄势」层数（夹在 [0, {@link #MAX_LAYERS}]；写 0 = 删键）。没装备卡 → 静默忽略。 */
    public static void setJiaolongXushi(ServerPlayer player, int layers) {
        set(player, KEY_JIAOLONG_XUSHI, Math.max(0, Math.min(MAX_LAYERS, layers)));
    }

    // ------------------------------------------------------------------
    // role_27 魔物触手：「本次潜能增伤快照」——
    //   潜能突破：自身造成的星斗伤害额外增加等同目标标记层数的伤害。
    //   这个快照是「本次伤害要额外加多少」的临时值，由 ArenaDamage 在施测前写入，
    //   读一次即清空。用技能卡印记组件承载，避免给 combat 再引入静态字段。
    // ------------------------------------------------------------------

    /** 魔物触手本次星斗伤害潜能加成的临时键（读一次即清空，不参与长期成长）。 */
    public static final String KEY_TENTACLE_POTENTIAL_DMG = "tentacle_potential_dmg";

    /** 写入魔物触手本次潜能增伤值（>=0）。 */
    public static void setTentaclePotentialDamage(ServerPlayer player, int dmg) {
        set(player, KEY_TENTACLE_POTENTIAL_DMG, Math.max(0, dmg));
    }

    /** 读取并清空魔物触手本次潜能增伤值（无则 0）。 */
    public static int takeTentaclePotentialDamage(ServerPlayer player) {
        int v = get(player, KEY_TENTACLE_POTENTIAL_DMG);
        if (v != 0) {
            clear(player, KEY_TENTACLE_POTENTIAL_DMG);
        }
        return Math.max(0, v);
    }
}
