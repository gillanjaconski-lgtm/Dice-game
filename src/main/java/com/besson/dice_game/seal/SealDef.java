package com.besson.dice_game.seal;

import java.util.List;

import javax.annotation.Nullable;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.resources.ResourceLocation;

/**
 * 印记定义表：<b>语义名</b> + <b>触发该印记的物品图标</b> + 上限 + 死亡规则。
 *
 * <h2>为什么是「定义表」而不是「每处自己记 key」</h2>
 *
 * <p>用户 2026-11-17 的两条口径合起来要求「印记」同时具备三样东西：</p>
 *
 * <ol>
 *   <li><b>语义名分键</b>（「印记改为跟随玩家」）——印记是玩家自己的资源，
 *       不按筹码 id 分键。所以键是 {@code "reset"}（「重置」）这种语义名；</li>
 *   <li><b>图标 = 触发它的物品</b>（「所有印记都使用触发该印记的物品，如筹码触发就用
 *       筹码图标，技能卡触发就用技能卡」）——同一个「重置」印记，将来若由别的筹码
 *       触发，图标跟着那个筹码变；</li>
 *   <li><b>上限 / 死亡规则</b>——各印记不同（「重置」上限 1 且死亡不清零，
 *       将来「龙鳞」上限 4 且死亡清零）。</li>
 * </ol>
 *
 * <p>这三样都是「印记这一种类」的固有属性，不是某次调用的参数，所以收进一个
 * {@code record} 常量表。{@link com.besson.dice_game.chip.ChipSeals} 只负责
 * 「按 key 存 int」，{@link com.besson.dice_game.client.chip.LayerHud} 只负责
 * 「按 {@link #ALL} 的顺序画图标 + 数字」——两边都不需要知道对方的存在。</p>
 *
 * <h2>为什么图标尺寸也进定义</h2>
 *
 * <p>{@code GuiGraphics#blit} 的源尺寸（{@code uWidth/vHeight/texWidth/texHeight}）
 * 必须与贴图的<b>真实像素尺寸</b>一致，否则会按比例裁切或拉伸：</p>
 *
 * <ul>
 *   <li>筹码图标 {@code textures/item/chip/*.png} —— 全部 <b>64×64</b>（56 张已核对）；</li>
 *   <li>角色图标 {@code textures/item/role/icon/*.png} —— 全部 <b>32×32</b>（30 张已核对）；</li>
 *   <li>体系图标 {@code textures/gui/chip/system_*.png} —— <b>128×128</b>。</li>
 * </ul>
 *
 * <p>三者尺寸不同，而 HUD 上统一画成 {@code 8×8}（{@code LayerHud.ICON}），
 * 所以源尺寸必须跟着定义走，不能写死一个常量。</p>
 *
 * <h2>为什么不用「印记实例记来源」（方案 B）</h2>
 *
 * <p>方案 B 会在玩家 NBT 里再存一份 {@code 印记 key → 图标来源}，好处是同一印记可以
 * 有多个来源、且能记住「这一层是谁给的」。不采用的理由：</p>
 *
 * <ul>
 *   <li>用户的口径是「<b>触发该印记的物品</b>」，每个印记在定义期就确定了唯一来源，
 *       没有「同一印记两种图标」的需求；</li>
 *   <li>多一份 NBT 就多一份脏数据面（来源字符串指向已删除的筹码时 HUD 画不出来），
 *       而定义表是编译期常量，永远画得出来；</li>
 *   <li>层数本身已经是<b>跨筹码共享的池子</b>（见 {@link #RESET} 的说明），
 *       「这一层是谁给的」在语义上已经不存在了，记来源只会误导。</li>
 * </ul>
 *
 * <p>将来若真的出现「同一语义、两种来源、要分开显示」的需求，再升级到方案 B；
 * 届时只需给本 record 加一个 {@code @Nullable String iconOverrideKey}，
 * 由 {@code ChipSeals} 在写入时补记，读取侧优先用覆盖值。</p>
 *
 * @param key          印记的<b>语义名</b>（不是筹码 id），同时是玩家 NBT 里的子键
 * @param icon         触发该印记的物品图标（HUD 用）
 * @param iconSize     {@code icon} 的原始边长（像素，正方形），blit 源尺寸
 * @param cap          语义上限（防刷）；{@code ChipSeals} 的物理闸另有一套
 * @param clearOnDeath 死亡是否清零。{@code false} = 跟随玩家永久保留
 * @param store        层数<b>存在哪一套印记系统</b>里，见 {@link SealStore}
 */
public record SealDef(String key, ResourceLocation icon, int iconSize, int cap, boolean clearOnDeath,
                      SealStore store, SealTextColor textColor) {

    /**
     * 印记数字的<b>配色语义</b>（2026-11-17 用户裁定）。
     *
     * <p>HUD 上印记「图标 + 数字」里的数字颜色按以下规则取：</p>
     * <ul>
     *   <li>{@link #WHITE} —— <b>临时叠层 / 被动印记</b>，固定白色。如忍者已用次数（用完清零）、
     *       潮涌引擎的重置、吸血（限时 90s）、护盾、售货员的「优惠券」被动、垃圾桶的
     *       「废品回收」临时计数；以及「没有永久但有两个印记，如售货员」时的被动印记。</li>
     *   <li>{@link #JOB_KIND} —— <b>永久加成 / 潜能印记</b>，数字用触发者当前装备角色的
     *       <b>职业体系色</b>。如垃圾桶「攻击力永久加成」（主输出→洋红）、售货员
     *       「千金坠」（潜能，钱辅→金黄）。颜色映射见 {@code LayerHud#jobKindColor}。</li>
     * </ul>
     */
    public enum SealTextColor {
        /** 临时叠层 / 被动印记 —— 固定白色。 */
        WHITE,
        /** 永久加成 / 潜能印记 —— 用触发者的职业体系色。 */
        JOB_KIND,
    }

    /**
     * 印记层数的<b>存储归属</b>：本表同时服务两套互不相通的印记系统。
     *
     * <h2>为什么必须有这个字段（2026-11-17 role_04 吸血鬼实装时补）</h2>
     *
     * <p>项目里并存两套印记存储，语义完全不同：</p>
     *
     * <table border="1">
     *   <caption>两套印记系统</caption>
     *   <tr><th>系统</th><th>存储载体</th><th>语义</th><th>键</th></tr>
     *   <tr><td>{@link com.besson.dice_game.chip.ChipSeals}</td>
     *       <td>玩家 {@code persistentData} 的 {@code dice_game_chip_seals}</td>
     *       <td><b>跟随玩家</b>（卸下筹码仍在）</td><td>{@code "reset"}</td></tr>
     *   <tr><td>{@link com.besson.dice_game.data.RoleSeals}</td>
     *       <td>技能卡的 {@code ROLE_SEALS} DataComponent</td>
     *       <td><b>跟随技能卡</b>（卸卡冻结、交易跟走）</td>
     *       <td>{@code "vampiric_blood"} 等</td></tr>
     * </table>
     *
     * <p>本表（{@link #ALL}）原先<b>只服务</b> {@code ChipSeals}：{@code LayerHud#drawSeals}
     * 按 {@link #ALL} 的顺序画图，读的是 {@code ChipSeals.snapshot} 推下来的那份 Map。
     * 所以吸血鬼的「吸血」印记若只写进 {@code RoleSeals}，<b>值存得进去、HUD 却画不出来</b>
     * —— 这是「两套系统共用一个定义表」暴露出来的真实缺口。</p>
     *
     * <p>加了这个字段之后，{@link com.besson.dice_game.chip.layer.ChipLayerSync}
     * 可以按 {@link #store} 逐条去对应的存储读值、合并成一个 Map 下发，
     * 两套系统仍然各存各的、互不污染（键名也不共享命名空间，见下方「键名冲突」）。</p>
     *
     * <h2>键名冲突</h2>
     *
     * <p>下发的 Map 是「语义名 → 层数」的<b>扁平</b>结构，两套系统的键因此同处一个命名空间。
     * 目前没有重名（筹码侧只有 {@code "reset"}）。新增印记时若两套系统要用同一个语义名，
     * 必须改用不同的 key —— 否则 HUD 上两枚印记会互相覆盖。</p>
     */
    public enum SealStore {
        /** 存在玩家身上（{@code ChipSeals}），跟随玩家、与筹码解耦。 */
        CHIP,
        /** 存在技能卡的 {@code ROLE_SEALS} 组件上（{@code RoleSeals}），跟随技能卡。 */
        ROLE
    }

    /** 筹码图标的原始边长（{@code textures/item/chip/*.png} 全部 64×64）。 */
    public static final int CHIP_ICON = 64;

    /** 技能卡图标的原始边长（{@code textures/item/role/icon/*.png} 全部 32×32）。 */
    public static final int ROLE_ICON = 32;

    /**
     * 「重置」印记 —— 潮涌引擎（筹码 {@code tech_surge}）触发。
     *
     * <h2>语义</h2>
     *
     * <p>开启主动技能时攒 1 层；<b>下一次</b>用掉效果牌时消耗它并立刻重置效果牌冷却。
     * 上限 1（用户 2026-11-17：「上限 1」）—— 连开两次技能仍然只有 1 层，
     * 不是「可以攒多次重置」。</p>
     *
     * <h2>为什么键是 {@code "reset"} 而不是 {@code "tech_surge"}</h2>
     *
     * <p>用户 2026-11-17：「这样，印记改为跟随玩家。」印记是<b>玩家身上的一套资源</b>，
     * 与筹码解耦：</p>
     *
     * <ul>
     *   <li>卸下潮涌引擎 → 印记<b>保留</b>（它在玩家身上，不在筹码上）；</li>
     *   <li>重新装上 → 印记还在；</li>
     *   <li>将来若有别的筹码也产生「重置」印记，它们<b>共享同一个池子</b>——
     *       因为键是语义名，不是筹码 id。</li>
     * </ul>
     *
     * <p>反过来，<b>消耗条件也不再要求装着潮涌引擎</b>（用户 2026-11-17：
     * 「重置印记即使卸下潮涌引擎也能生效，这是允许的」）。即「装潮涌引擎 → 开技能攒印记
     * → 卸下 → 用牌仍然能重置」是<b>刻意允许</b>的路径，不是漏洞。</p>
     *
     * <p>图标用 {@code tech_surge} 筹码本身 —— 它是这个印记当前的唯一触发物品。</p>
     */
    public static final SealDef RESET = chip("reset", "tech_surge", 1, false, SealTextColor.WHITE);

    /**
     * 「吸血」印记 —— role_04 吸血鬼（技能卡 {@code role_04}）触发。
     *
     * <h2>语义（文案 L184 / L187）</h2>
     *
     * <pre>
     * 主动：获得力量1和吸血印记，持续90s。
     * 吸血：造成星斗伤害时，治疗自己相当于此次星斗伤害50%的生命值。
     * </pre>
     *
     * <p>印记本身<b>只是「吸血开关」</b>：有没有这个印记决定「造成星斗伤害时要不要回血」，
     * 层数恒为 1（没有「攒多层」的概念，文案也没写）。</p>
     *
     * <h2>★ 时长怎么表示：印记是层数，没有「到期时间」</h2>
     *
     * <p>这是本批唯一需要新设计的地方。三个方案与取舍：</p>
     *
     * <table border="1">
     *   <caption>「印记持续 90s」的候选方案</caption>
     *   <tr><th>方案</th><th>做法</th><th>结论</th></tr>
     *   <tr><td>A</td><td>给 {@code RoleSeals} 加「到期 gameTime」旁路</td>
     *       <td>要新增存储面（组件只能存 int，得再加一个组件或塞玩家 NBT），
     *           而「到期时刻」与「层数」会分裂成两处真源，容易不同步</td></tr>
     *   <tr><td>B</td><td>用 MobEffect 承载时长</td>
     *       <td><b>不可行</b>：{@code ArenaFreeze#onEffectExpired} 在决斗中会 cancel 到期并把
     *           时长顶到 400 tick（{@code ArenaEffects#hold}），90 秒在决斗里会变成
     *           「20 秒 + 反复续期」，时长语义直接失真</td></tr>
     *   <tr><td><b>C（本实装）</b></td>
     *       <td><b>自定义 MobEffect 承载时长，印记层数只做「有 / 无」标记</b></td>
     *       <td>吸血判定<b>只读 MobEffect</b>（单一真源，时长由原版 tick 管），
     *           印记层数写 1 层<b>纯为 HUD 显示</b>，由 MobEffect 的到期/移除事件清 0</td></tr>
     * </table>
     *
     * <p>⚠ 方案 B 不可行这一点是本批最重要的勘察结论：
     * <b>星斗场里任何「靠 MobEffect 计时」的效果都会被打断</b>，
     * 所以「时长」要么用 MobEffect 且接受被续期，要么用 gameTime。
     * 这里选 MobEffect 是因为吸血必须与「力量 I」同时起止，
     * 而力量 I 本身就是 MobEffect —— 两者同源，到期时刻天然一致。</p>
     *
     * <p>代价：决斗中它会被 {@code ArenaEffects} 续期到 400 tick（20 秒）并反复续。
     * 因为吸血判定的<b>唯一条件</b>就是这个效果在不在身上，
     * 而「在不在」与「还剩多久」在决斗里都不影响结论（决斗本身就是短时事件），
     * 所以续期只影响「决斗结束后还剩多久」，不影响决斗内的吸血行为。</p>
     *
     * <p>图标取 {@code role/icon/role_04.png}（32×32 独立技能卡图标）—— 用户口径
     * 「技能卡触发就用技能卡」。</p>
     *
     * <p>死亡<b>不清零</b>：{@code clearOnDeath = false}。但实际生效的时长由 MobEffect 决定，
     * 玩家死亡会掉光效果（原版行为），印记层数由 {@code VampireSkillAdapter} 的
     * 到期/移除监听清 0，所以不会出现「印记还在、效果没了」的错位。</p>
     */
    public static final SealDef VAMPIRIC_BLOOD = role("vampiric_blood", 4, 1, false, SealTextColor.WHITE);

    /**
     * 「护盾」印记 —— role_05 仓鼠球主动技能给<b>目标</b>上的印记。
     *
     * <h2>语义（文案 {@code 角色升级文案.txt:78-82}）</h2>
     *
     * <pre>
     * 主动：选择一位玩家，使其获得一层"护盾"印记和一张随机卡牌。
     * "护盾"：上限1，受到伤害时层数-1，拦截此次伤害。
     * 被动：主动技能选择的目标和自身同时获得1层反击。
     * 潜能突破："护盾"的效果变为"下次受到伤害时，拦截此次伤害并获得5秒的抗性提升5"。
     * </pre>
     *
     * <h2>★ 为什么 {@code store = CHIP}（存玩家 NBT）而不是 {@code ROLE}（存技能卡）</h2>
     *
     * <p>这是本实装与其它 role_XX 印记最大的不同：<b>护盾施加在「被选中的目标玩家」身上，
     * 而那个目标玩家根本不持有 role_05 的技能卡</b>。</p>
     *
     * <p>{@link com.besson.dice_game.data.RoleSeals#set} 的存储载体是「当前装备的那张卡」的
     * {@code ROLE_SEALS} 组件——目标没装备卡时它<b>静默忽略</b>（见其类注释「没有装备技能卡时」）。
     * 若把护盾写进 {@code RoleSeals}，绝大多数目标（没装备 role_05 卡的玩家）拿到的护盾会
     * <b>直接丢失</b>，拦截永远不生效。</p>
     *
     * <p>所以护盾必须存<b>目标玩家自己的 NBT</b>（{@link com.besson.dice_game.chip.ChipSeals}，
     * {@link SealStore#CHIP}）：它跟随玩家、不依赖目标装什么卡，正好匹配「主动给别的玩家加护盾」
     * 这条语义。{@link #snapshot} 与 {@code ChipLayerSync} 已按 {@code store} 分流读取，
     * 所以 HUD 上照样能画出这枚护盾图标。</p>
     *
     * <p>图标仍取 {@code role/icon/role_05.png}（32×32 独立技能卡图标）——用户口径「技能卡触发就用技能卡」。
     * 这里直接 {@code new SealDef(...)} 手工构造。</p>
     *
     * <h2>潜能怎么表示</h2>
     *
     * <p>护盾的「潜能版效果」（拦截 + 5 秒抗性提升 V）取决于<b>施加者（仓鼠球）是否已突破</b>，
     * 但拦截发生在<b>目标受伤的那一刻</b>——那时手上没有「谁施放的」这个信息。
     * 所以施加时就把结论<b>烘进目标的数据</b>：在 {@link com.besson.dice_game.chip.ChipSeals}
     * 里另存一个附属键 {@code "shield_boost"}（1 = 潜能版，0 = 普通版）。
     * 拦截时读护盾键决定拦不拦，再读 {@code shield_boost} 决定要不要追加剧性提升。
     * 这样「护盾」本体只有一枚图标（{@code "shield"}），潜能只是它内部的一个附属位，
     * HUD 语义不受影响。</p>
     *
     * <h2>clearOnDeath（用户 2026-11-17：护盾死亡清零）</h2>
     *
     * <p>用户裁定：「护盾是抵挡伤害的，死亡时就说明护盾已经没了，清零。」所以 {@code clearOnDeath = true}。
     * 死亡清算由 {@code ChipSeals.clearOnDeath} 负责：它按 {@link #store} 分流只清 {@link SealStore#CHIP}
     * 的印记，护盾正是 {@code CHIP}，所以会被清；同时它还会连带清附属键 {@code shield_boost}（不在
     * {@link #ALL}，需单独处理）。调用点在 {@code ShieldSealHandler#onDeath}（{@code LivingDeathEvent}）。</p>
     */
    public static final SealDef SHIELD = new SealDef("shield",
            roleIcon(5), ROLE_ICON, 1, true, SealStore.CHIP, SealTextColor.WHITE);

    /**
     * 「优惠券」印记 —— role_06 售货员（lang 名「售货员」/ 文案「打工人」）被动触发。
     *
     * <h2>语义（文案 {@code 角色升级文案.txt:57-58}）</h2>
     *
     * <pre>
     * 被动：每销毁27张卡牌获得1层印记“优惠券”。
     * ”优惠券“：上限1，骰点的最后随机地块必定为筹码格。进入筹码商店时层数-1，并使所有购买消耗降为0。
     * </pre>
     *
     * <p>这是一枚<b>计数型印记</b>（不是 MobEffect、不是 buff），作用于自己，
     * 所以用 {@code ROLE} 存储（{@code RoleSeals}，跟随技能卡）。上限 1。</p>
     *
     * <p><b>clearOnDeath / 死亡规则</b>：用户未明确，本实装取 {@code false}（死亡不清零），
     * 在报告里作为待确认项标注。</p>
     *
     * <p>图标取 {@code role/icon/role_06.png}（32×32 独立技能卡图标）。</p>
     */
    public static final SealDef COUPON = role("coupon", 6, 1, false, SealTextColor.WHITE);

    /**
     * 「千金坠」印记 —— role_06 售货员潜能突破触发。
     *
     * <h2>语义（文案 {@code 角色升级文案.txt:59-60}）</h2>
     *
     * <pre>
     * 潜能突破：开启主动技能后获得1层印记“千金坠”。
     * “千金坠”：上限1，与持有“悬赏”buff的目标发起决斗时消耗1层，此次攻击力增加持有金币量的20%，
     *          决斗结束后等量扣除。
     * </pre>
     *
     * <p>同样是<b>计数型印记</b>（上限 1），作用于自己，用 {@code ROLE} 存储（{@code RoleSeals}）。
     * {@code clearOnDeath = false}（死亡不清零，与优惠券一致；用户未明确，报告标注待确认）。</p>
     */
    public static final SealDef QIANJIN = role("qianjin", 6, 1, false, SealTextColor.JOB_KIND);

    /**
     * 「废品回收」印记 —— role_07 垃圾桶。
     *
     * <h2>语义（文案 {@code 角色升级文案.txt:126-129}）</h2>
     *
     * <pre>
     * 被动：…每使用主动技能击杀目标后获得1印记“废品回收”，达到3层后清空并使自身伤害永久+1
     *      （数据记录至该技能卡）。
     * 潜能突破：通过决斗击杀的目标也记入层数。…
     * </pre>
     *
     * <p><b>印记本身就是计数器</b>：上限 3，满 3 层<b>清空</b>（归零）并令
     * {@link com.besson.dice_game.data.RoleSeals#KEY_TRASH_DMG} +1。
     * 「数据记录至该技能卡」→ 用 {@code ROLE} 存储（跟随技能卡）。</p>
     *
     * <p><b>clearOnDeath</b>：用户未明确，本实装取 {@code false}（死亡不清零），
     * 作为待确认项在报告里标注。若改为 {@code true}，死亡会丢掉半截的 1~2 层进度。</p>
     *
     * <p>图标取 {@code role/icon/role_07.png}（32×32 独立技能卡图标）。</p>
     */
    public static final SealDef SCRAP = role("scrap", 7, 3, false, SealTextColor.WHITE);

    /**
     * 「复制计数」—— role_03 忍者：已用效果牌次数（0..2），满 3 次返还最后一张牌并归零。
     *
     * <h2>2026-11-17 用户裁定</h2>
     *
     * <p>「忍者的复制叠层时没有图标……这两个都是有多个叠层的，叠层时均使用技能卡图标表示，
     * 且临时叠层使用白色字」。所以把它从「内部计数器」提升为 HUD 可见的印记：</p>
     * <ul>
     *   <li>图标 = {@code role/icon/role_03.png} 技能卡图标（32×32）；</li>
     *   <li>文本色 = {@link SealTextColor#WHITE}（<b>临时叠层</b>：用完 3 次即清零，不是永久成长）；</li>
     *   <li>上限 2（值域 0..2；满 3 时 adapter 直接 set 0 并触发返还，所以显示值最大 2）。</li>
     * </ul>
     *
     * <p>存储仍走 {@link SealStore#ROLE}（{@code RoleSeals.KEY_NINJA_CARD_USES}，跟随技能卡）。</p>
     */
    public static final SealDef NINJA_COPY = new SealDef(
            com.besson.dice_game.data.RoleSeals.KEY_NINJA_CARD_USES,
            roleIcon(3), ROLE_ICON, 2, false, SealStore.ROLE, SealTextColor.WHITE);

    /**
     * 「攻击力加成层数」—— role_07 垃圾桶：每满 3 层「废品回收」清空并令自身伤害<b>永久 +1</b>。
     *
     * <h2>2026-11-17 用户裁定</h2>
     *
     * <p>「垃圾桶的攻击力加成层数也没图标……叠层时均使用技能卡图标……永久加成使用对应职业的字」。
     * 把它从「内部计数器」提升为 HUD 可见的印记：</p>
     * <ul>
     *   <li>图标 = {@code role_07.png} 技能卡图标；</li>
     *   <li>文本色 = {@link SealTextColor#JOB_KIND}（<b>永久加成</b>：垃圾桶是主输出 → 洋红）；</li>
     *   <li>上限无上限（物理闸 = {@code RoleSeals.MAX_LAYERS}，现已放开到 {@code Integer.MAX_VALUE - 1}）。</li>
     * </ul>
     *
     * <p>存储走 {@link SealStore#ROLE}（{@code RoleSeals.KEY_TRASH_DMG}，跟随技能卡）。</p>
     */
    public static final SealDef TRASH_DAMAGE = new SealDef(
            com.besson.dice_game.data.RoleSeals.KEY_TRASH_DMG,
            roleIcon(7), ROLE_ICON, com.besson.dice_game.data.RoleSeals.MAX_LAYERS, false, SealStore.ROLE, SealTextColor.JOB_KIND);

    /**
     * 「休养生息」印记 —— role_11 中华娘。
     *
     * <p>文案 {@code 角色升级文案.txt:147-151}：</p>
     * <pre>
     * 被动：选择放过目标时获得一层"休养生息"，上限5层。发起的决斗结束时减少1层。
     *      若此时层数为满，则战斗结束时减少的层数改为3层，对自身6米内生物造成相当于此次星斗场伤害80%的星斗伤害。
     * </pre>
     *
     * <p><b>临时叠层</b>（决斗结束会减层）→ {@link SealTextColor#WHITE}，上限 5，
     * 用 {@link SealStore#ROLE} 存储（跟随技能卡）。图标取 {@code role_11.png}。</p>
     */
    public static final SealDef REST = role(
            com.besson.dice_game.data.RoleSeals.KEY_REST, 11,
            com.besson.dice_game.data.RoleSeals.REST_CAP, false, SealTextColor.WHITE);

    /**
     * 「运功」印记 —— role_11 中华娘。
     *
     * <p>文案 {@code 角色升级文案.txt:151}：主动技能把「休养生息」等量转化为「运功」；
     * 决斗结束后 -1 层；决斗造成的最终伤害额外 +10% × 层数。上限 5（用户 2026-11-17 裁定：
     * 运功与休养生息层数上限均为 5）、临时叠层 → {@link SealTextColor#WHITE}，
     * 用 {@link SealStore#ROLE} 存储（跟随技能卡）。图标取 {@code role_11.png}。</p>
     */
    public static final SealDef YUNGONG = role(
            com.besson.dice_game.data.RoleSeals.KEY_YUNGONG, 11,
            com.besson.dice_game.data.RoleSeals.YUNGONG_CAP, false, SealTextColor.WHITE);

    /**
     * 「层数」印记 —— role_13 太刀侍卫。
     *
     * <h2>语义（文案 {@code 角色升级文案.txt:174-176}）</h2>
     * <pre>
     * 被动：星斗场内造成伤害、闪避成功或开启主动技能造成伤害时获得1层数，上限3层。
     *      每层使攻击力+1，3层时额外增加2攻击力（数据记在技能卡）。
     * 潜能突破：被动加攻不再有上限。
     * </pre>
     *
     * <p>层数<b>贴层即临时资源</b>（决斗外的伤害也会 +1，但上限 3；开主动时会消耗/获得），
     * 数字色用 {@link SealTextColor#WHITE}（被动叠层，不是永久成长）。
     * 用 {@link SealStore#ROLE} 存储（跟随技能卡，数据记技能卡）。图标取 {@code role_13.png}。</p>
     *
     * <p>语义上限 {@link com.besson.dice_game.data.RoleSeals#TACHI_LAYERS_CAP} = 3；
     * 潜能突破后层数上限取消（引擎侧 {@code TachiGuardSkillAdapter#layerCap} 放开），
     * 本定义只是 HUD 上限，物理上限仍为 {@code RoleSeals.MAX_LAYERS}。</p>
     */
    public static final SealDef TACHI_LAYERS = role(
            com.besson.dice_game.data.RoleSeals.KEY_TACHI_LAYERS, 13,
            com.besson.dice_game.data.RoleSeals.TACHI_LAYERS_CAP, false, SealTextColor.WHITE);

    /**
     * 「赏金层数」印记 —— role_16 黑市掌权人被动。
     *
     * <h2>语义（文案 {@code 角色升级文案.txt:73-76}）</h2>
     * <pre>
     * 被动：使其他玩家获得卡牌时获得1层赏金。自身每有6赏金层数，攻击力+1，护甲值+1。
     * </pre>
     *
     * <p><b>2026-11-18 用户裁定</b>：赏金层数存<b>技能卡</b>（{@link com.besson.dice_game.data.RoleSeals}
     * 的 {@link com.besson.dice_game.data.RoleSeals#KEY_BM_BOUNTY}），<b>不存玩家 NBT</b>。</p>
     *
     * <h2>★ 为什么必须单独登记一枚（不能靠 {@code ChipSystem.BOUNTY}）</h2>
     *
     * <p>HUD 上的 {@code ChipSystem.BOUNTY} 条目读的是 {@code LayerKind.BOUNTY}——那是
     * <b>赏金筹码</b>（小袋 / 大袋 / 破损金币袋）自带的「金币产出加成层数」（{@code BountyFormula}），
     * 与黑市被动赏金完全是两回事。黑市赏金迁到技能卡后，{@code ChipSystem.BOUNTY} 不再包含它，
     * 所以<b>不补这枚 {@code SealDef}，黑市赏金就完全不上 HUD</b>。</p>
     *
     * <p>图标取 {@code role_16.png} 技能卡图标（技能卡触发用技能卡）；文本色
     * {@link SealTextColor#WHITE}（被动叠层，不是永久成长的单次加成）；上限
     * {@link com.besson.dice_game.data.RoleSeals#BM_BOUNTY_CAP}。</p>
     */
    public static final SealDef BM_BOUNTY = role(
            com.besson.dice_game.data.RoleSeals.KEY_BM_BOUNTY, 16,
            com.besson.dice_game.data.RoleSeals.BM_BOUNTY_CAP, false, SealTextColor.WHITE);

    /**
     * 「标记书页」加成层数 —— role_19 调查员：「活体书页」每次命中后 +1，永久成长不清零，
     * 伤害公式 {@code 2 + 层数}。
     *
     * <p>数字色 {@link SealTextColor#JOB_KIND}（永久加成，用职业色）；上限
     * {@link com.besson.dice_game.data.RoleSeals#INVESTIGATOR_MAX}。图标取 {@code role_19.png}。</p>
     */
    public static final SealDef INVESTIGATOR_PAGE = new SealDef(
            com.besson.dice_game.data.RoleSeals.KEY_INVESTIGATOR,
            roleIcon(19), ROLE_ICON, 99, false, SealStore.ROLE, SealTextColor.JOB_KIND);

    /**
     * 「潜能印记」层数 —— role_19 调查员潜能：命中带标记目标 +1，满 9 清空进 90s 冷却。
     *
     * <p>与 {@link #INVESTIGATOR_PAGE}（书页加成）<b>分键</b>存储；数字色
     * {@link SealTextColor#WHITE}（临时叠层），死亡清零，上限
     * {@link com.besson.dice_game.data.RoleSeals#INVESTIGATOR_POTENTIAL_MAX}。图标 {@code role_19.png}。</p>
     */
    public static final SealDef INVESTIGATOR_POTENTIAL = new SealDef(
            com.besson.dice_game.data.RoleSeals.KEY_INVESTIGATOR_POTENTIAL,
            roleIcon(19), ROLE_ICON, 9, true, SealStore.ROLE, SealTextColor.WHITE);

    /**
     * 「狐火」层数 —— role_22 小狐狸（追击燃料，无上限，物理闸 MAX_LAYERS）。
     * 数字色 {@link SealTextColor#WHITE}（临时叠层），死亡清零（燃料性质）。图标 {@code role_22.png}。
     */
    public static final SealDef FOXFIRE = new SealDef(
            com.besson.dice_game.data.RoleSeals.KEY_FOXFIRE,
            roleIcon(22), ROLE_ICON, com.besson.dice_game.data.RoleSeals.MAX_LAYERS, true, SealStore.ROLE, SealTextColor.WHITE);

    /**
     * 「龙鳞」层数 —— role_30 锦鲤（永久减伤，上限 4）。数字色 {@link SealTextColor#JOB_KIND}
     * （永久加成）。图标 {@code role_30.png}。
     */
    public static final SealDef KOI = new SealDef(
            com.besson.dice_game.data.RoleSeals.KEY_KOI,
            roleIcon(30), ROLE_ICON, 4, false, SealStore.ROLE, SealTextColor.JOB_KIND);

    /**
     * 「人身保险」层数 —— role_01 老板娘（上限 1，一次性，死亡消耗）。数字色
     * {@link SealTextColor#WHITE}（一次性白色）。图标 {@code role_01.png}。
     */
    public static final SealDef LIFE_INSURANCE = new SealDef(
            com.besson.dice_game.data.RoleSeals.KEY_LIFE_INSURANCE,
            roleIcon(1), ROLE_ICON, 1, true, SealStore.ROLE, SealTextColor.WHITE);

    /** role_01 老板娘「转账累计」进度（0..49，满 50 折 1 层「人身保险」；进度型，限 0~49）。 */
    public static final SealDef TRANSFER_ACCUM = new SealDef(
            com.besson.dice_game.data.RoleSeals.KEY_TRANSFER_ACCUM,
            roleIcon(1), ROLE_ICON, 49, false, SealStore.ROLE, SealTextColor.WHITE);

    /** role_06 售货员「折券进度」计数器（0..26，满 27 给 1 层优惠券并清零；进度型，限 0~26）。 */
    public static final SealDef COUPON_PROGRESS = new SealDef(
            com.besson.dice_game.data.RoleSeals.KEY_COUPON_PROGRESS,
            roleIcon(6), ROLE_ICON, 26, false, SealStore.ROLE, SealTextColor.WHITE);

    /** role_03 忍者「效果牌伤害永久加成」数值（每触发一次 +1，永久；职业色）。 */
    public static final SealDef NINJA_DMG_BONUS = new SealDef(
            com.besson.dice_game.data.RoleSeals.KEY_NINJA_DMG_BONUS,
            roleIcon(3), ROLE_ICON, com.besson.dice_game.data.RoleSeals.MAX_LAYERS, false, SealStore.ROLE, SealTextColor.JOB_KIND);

    /** role_08 好吃熊猫「生命上限累积」数值（每张美食牌 +2，永久；职业色）。 */
    public static final SealDef PANDA_HP = new SealDef(
            com.besson.dice_game.data.RoleSeals.KEY_PANDA_HP,
            roleIcon(8), ROLE_ICON, com.besson.dice_game.data.RoleSeals.MAX_LAYERS, false, SealStore.ROLE, SealTextColor.JOB_KIND);

    /**
     * 「印记」—— role_29 收容生物（潜能印记，上限 1，死亡清零）。
     *
     * <h2>语义（lang role_29.skill.3）</h2>
     * <pre>
     * 印记：该角色专属，持有时星斗场中作为攻方时第一轮骰点必为6，之后层数-1。
     * （获得：潜能骰点为 1 时 +1；开启主动时 +1。上限 1。）
     * </pre>
     *
     * <p>临时叠层 → {@link SealTextColor#WHITE}，用 {@link SealStore#ROLE} 存储（跟随技能卡），
     * 死亡清零（{@code clearOnDeath = true}，由 {@code ContainmentSigilEvents#onDeath} 执行）。
     * 图标取 {@code role_29.png}（技能卡触发用技能卡）。</p>
     */
    public static final SealDef CONTAIN = new SealDef(
            com.besson.dice_game.data.RoleSeals.KEY_CONTAIN,
            roleIcon(29), ROLE_ICON, com.besson.dice_game.data.RoleSeals.CONTAIN_CAP,
            true, SealStore.ROLE, SealTextColor.WHITE);

    /** 全部印记定义，<b>顺序即 HUD 绘制顺序</b>。
     *
     * <p>HUD 会把体系层数（疗愈 / 赏金 / 电量）先排进同一个网格，然后按本表的顺序
     * 接着往后排（{@code LayerHud#drawLayers} 的 index 衔接）。所以这里的顺序
     * 决定了印记出现在第几个格位，改动会影响视觉排布。</p>
     *
     * <p><b>新增印记必须在这里登记</b>，否则 {@code ChipLayerSync} 不会把它推给客户端、
     * HUD 也画不出来（值仍然会存进 NBT，只是不可见）。</p>
     */
    public static final List<SealDef> ALL = List.of(RESET, VAMPIRIC_BLOOD, SHIELD, COUPON, QIANJIN, SCRAP,
            NINJA_COPY, TRASH_DAMAGE, REST, YUNGONG, TACHI_LAYERS, BM_BOUNTY,
            INVESTIGATOR_PAGE, INVESTIGATOR_POTENTIAL, FOXFIRE, KOI, LIFE_INSURANCE,
            TRANSFER_ACCUM, COUPON_PROGRESS, NINJA_DMG_BONUS, PANDA_HP, CONTAIN);

    // ------------------------------------------------------------------
    // 构造快捷方式
    // ------------------------------------------------------------------

    /**
     * 由<b>筹码</b>触发的印记（层数存 {@code ChipSeals}，跟随玩家）。
     *
     * @param key          语义名（如 {@code "reset"}）
     * @param chipId       筹码 id（{@code ChipDefs} 里的那个），图标取
     *                     {@code textures/item/chip/<chipId>.png}
     * @param cap          语义上限
     * @param clearOnDeath 死亡是否清零
     * @param textColor    数字配色语义（临时叠层白色 / 永久加成职业色）
     */
    public static SealDef chip(String key, String chipId, int cap, boolean clearOnDeath, SealTextColor textColor) {
        return new SealDef(key, itemTexture("chip", chipId), CHIP_ICON, cap, clearOnDeath, SealStore.CHIP, textColor);
    }

    /**
     * 由<b>技能卡</b>触发的印记（层数存 {@code RoleSeals}，跟随技能卡）。
     *
     * @param key          语义名
     * @param roleIndex    角色编号（1 起算，与 {@code RoleCards} 一致），图标取
     *                     {@code textures/item/role/icon/role_XX.png}
     * @param cap          语义上限
     * @param clearOnDeath 死亡是否清零
     * @param textColor    数字配色语义（临时叠层白色 / 永久加成职业色）
     */
    public static SealDef role(String key, int roleIndex, int cap, boolean clearOnDeath, SealTextColor textColor) {
        return new SealDef(key, roleIcon(roleIndex),
                ROLE_ICON, cap, clearOnDeath, SealStore.ROLE, textColor);
    }

    private static ResourceLocation roleIcon(int roleIndex) {
        return ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,
                "textures/item/role/icon/" + String.format("role_%02d", roleIndex) + ".png");
    }
    private static ResourceLocation itemTexture(String group, String name) {
        return ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID,
                "textures/item/" + group + "/" + name + ".png");
    }

    // ------------------------------------------------------------------
    // 查询
    // ------------------------------------------------------------------

    /** 按语义名找定义；找不到返回 {@code null}（未知印记只存不画）。 */
    @Nullable
    public static SealDef byKey(@Nullable String key) {
        if (key == null || key.isEmpty()) {
            return null;
        }
        for (SealDef def : ALL) {
            if (def.key.equals(key)) {
                return def;
            }
        }
        return null;
    }

    /**
     * 把<b>两套</b>印记存储的当前值合并成「语义名 → 层数」的扁平 Map（只含层数 &gt; 0 的键）。
     *
     * <p>{@code ChipLayerSync} 用它一次读全，HUD 那边不需要知道某个印记存在哪套系统里 ——
     * {@code LayerHud#drawSeals} 仍然是「按 {@link #ALL} 顺序 + 查扁平 Map」。</p>
     *
     * <p>两套系统各存各的、互不污染：本方法只做<b>读取侧的合并</b>，
     * 写侧仍然由调用方明确指定走 {@code ChipSeals} 还是 {@code RoleSeals}
     * （写错系统的后果是「HUD 画得出来但效果不生效」，所以不提供「自动挑一个」的写入口）。</p>
     *
     * <h2>为什么按 {@link #ALL} 遍历，而不是把 {@code RoleSeals.all()} 整个并进来</h2>
     *
     * <p>{@code RoleSeals} 上存的不全是「印记」：{@code transfer_accum}（转账累计金额）、
     * {@code ninja_card_uses}（用牌次数）、{@code ninja_dmg_bonus}（永久加伤）这些是
     * <b>角色内部计数器</b>，只是借用了同一张 {@code Map<String,Integer>} 组件。
     * 全量并进去会把这些内部数值一并推给客户端（HUD 虽然不画，但包里白带、
     * 也让「印记」这个词失去边界）。</p>
     *
     * <p>所以只推<b>在 {@link #ALL} 里登记过</b>的键 —— 这也与
     * {@code LayerHud#drawSeals} 的遍历口径严格一致：<b>HUD 画得出来的，包里一定有；
     * 包里有的，HUD 一定画得出来。</b></p>
     *
     * @param player 目标玩家（可为 null，返回空 Map）
     */
    public static java.util.Map<String, Integer> snapshot(net.minecraft.server.level.ServerPlayer player) {
        if (player == null) {
            return java.util.Map.of();
        }
        java.util.Map<String, Integer> out = new java.util.LinkedHashMap<>();
        for (SealDef def : ALL) {
            int value = switch (def.store) {
                case CHIP -> com.besson.dice_game.chip.ChipSeals.get(player, def.key);
                case ROLE -> com.besson.dice_game.data.RoleSeals.get(player, def.key);
            };
            if (value > 0) {
                out.put(def.key, Math.min(def.cap, value));
            }
        }
        return java.util.Map.copyOf(out);
    }
}
