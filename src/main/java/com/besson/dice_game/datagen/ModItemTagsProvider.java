package com.besson.dice_game.datagen;

import java.util.Locale;
import java.util.concurrent.CompletableFuture;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.PackOutput;
import net.minecraft.data.tags.ItemTagsProvider;
import net.minecraft.data.tags.TagsProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.common.data.ExistingFileHelper;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.CardCategory;
import com.besson.dice_game.card.CardDef;
import com.besson.dice_game.card.CardDefs;
import com.besson.dice_game.chip.ChipDef;
import com.besson.dice_game.chip.ChipDefs;
import com.besson.dice_game.chip.ChipSystem;
import com.besson.dice_game.data.RoleCards;
import com.besson.dice_game.data.RoleUpgrades;
import com.besson.dice_game.event.TileEvents;

/**
 * 物品 tag 自动派生（技术债第 7 项）。
 *
 * <p><b>为什么要有这个 provider：</b>这 26 个 tag 原来是手写 json，
 * 历史上已经漏登记过两次 —— {@code chips.json} 漏 3 条、{@code effect_cards.json} 漏 13 张。
 * 手写清单与代码数据源是两份互相不知道对方的真相，新增物品时必然再漏。
 * 现在改成从 {@link CardDefs#ALL} / {@link ChipDefs#ALL} / {@link RoleUpgrades#KINDS} /
 * {@link TileEvents.Type} 逐条派生，<b>新增数据源里的任何一行都会自动进 tag</b>，
 * 「漏登记」这个缺陷类别被结构性消除。</p>
 *
 * <h2>每个 tag 的数据来源</h2>
 * <table border="1">
 *   <caption>派生映射表</caption>
 *   <tr><th>tag</th><th>数据源</th><th>筛选条件</th></tr>
 *   <tr><td>{@code cards/attack}</td><td>{@link CardDefs#ALL}</td><td>{@code type == ATTACK}</td></tr>
 *   <tr><td>{@code cards/defense}</td><td>{@link CardDefs#ALL}</td><td>{@code type == DEFENSE}</td></tr>
 *   <tr><td>{@code effect_cards}</td><td>{@link CardDefs#ALL}</td><td>{@code type == EFFECT}（代码用，保持扁平）</td></tr>
 *   <tr><td>{@code cards/damage|food|buff|utility}</td><td>{@link CardCategory#BY_ID}</td>
 *       <td>效果牌 id 查表</td></tr>
 *   <tr><td>{@code cards/combat}</td><td>引用</td><td>{@code #cards/attack + #cards/defense}</td></tr>
 *   <tr><td>{@code cards/effect}</td><td>引用</td><td>{@code #effect_cards}</td></tr>
 *   <tr><td>{@code cards}</td><td>引用</td><td>{@code #cards/combat + #cards/effect}</td></tr>
 *   <tr><td>{@code chips/&lt;system&gt;}</td><td>{@link ChipDefs#ALL}</td>
 *       <td>{@code system} 的小写枚举名（{@code NONE} 跳过）</td></tr>
 *   <tr><td>{@code chips}</td><td>引用</td><td>6 个体系</td></tr>
 *   <tr><td>{@code role_cards/&lt;kind&gt;}</td><td>{@link RoleUpgrades#KINDS}</td>
 *       <td>下标 i → {@code role_(i+1)}，定位枚举名小写</td></tr>
 *   <tr><td>{@code role_cards}</td><td>引用</td><td>4 个定位</td></tr>
 *   <tr><td>{@code events/good}</td><td>{@link TileEvents.Type}</td><td>{@link TileEvents#isGood}</td></tr>
 *   <tr><td>{@code events/bad}</td><td>{@link TileEvents.Type}</td>
 *       <td>非好事件且非 {@code COMPLEMENT}（中性事件两边都不进）</td></tr>
 *   <tr><td>{@code events}</td><td>引用</td><td>{@code #good + #bad + event_complement}</td></tr>
 * </table>
 *
 * <h2>派生范围</h2>
 * <p>2026-12 起三条攻击类附魔（{@code mark_strike} / {@code heal_strike} / {@code bounty_strike}）
 * 已连同注册、{@code data/dice_game/enchantment/*.json} 与
 * {@code enchantable/*} tag 一起暂时下线（铁砧压书合成方式同步移除），
 * 因此这里不再有「保持手写」的例外：本 provider 覆盖全部物品 tag。</p>
 *
 * <h2>顺序</h2>
 * <p>条目顺序跟随数据源的声明顺序（{@code List.of(...)} 顺序），因此 datagen 输出是<b>确定的</b>，
 * 不会每次运行都抖动。tag 语义上无序，与手写 json 的差异仅在条目排列，值集合一致。</p>
 */
public class ModItemTagsProvider extends ItemTagsProvider {

    /** 体系 tag 的固定输出顺序，与手写 {@code chips.json} 的引用顺序一致。 */
    private static final String[] CHIP_SYSTEMS = {
            "bounty", "heal", "mark", "tech", "block", "general"
    };

    /** 定位 tag 的固定输出顺序，与手写 {@code role_cards.json} 的引用顺序一致。 */
    private static final String[] ROLE_KINDS = {
            "dps", "sub", "money", "util"
    };

    /**
     * @param blockTags 项目没有 block tag provider，调用方传
     *                  {@code CompletableFuture.completedFuture(TagLookup.empty())}。
     *                  本类不调用 {@link #copy}，所以 {@code blockTags} 永远不会被求值
     *                  （见 {@code ItemTagsProvider#createContentsProvider}）。
     */
    public ModItemTagsProvider(PackOutput output,
            CompletableFuture<HolderLookup.Provider> lookup,
            CompletableFuture<TagsProvider.TagLookup<Block>> blockTags,
            ExistingFileHelper existing) {
        super(output, lookup, blockTags, DiceGameMod.MOD_ID, existing);
    }

    private static TagKey<Item> key(String path) {
        return TagKey.create(Registries.ITEM,
                ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, path));
    }

    @Override
    protected void addTags(HolderLookup.Provider provider) {
        cardTags();
        chipTags();
        roleCardTags();
        eventTags();
    }

    // ------------------------------------------------------------------
    // 卡牌：36 = 战斗 10 + 效果 26
    //
    // P1-A：tag 里的条目是【物品 id】（dice_game:attack_mid），不是卡牌 id
    //       （dice_game:attack_mid 对内置卡恰好同形，但附属卡是
    //       dice_game:mymod_fireball 而卡牌 id 是 mymod:fireball）。
    //       所以这里必须走 DiceGameMod.cardItem(def.id()) —— 它按
    //       def.id()（完整卡牌 id）取句柄，句柄自身携带正确的物品注册 id。
    //       直接用 def.path() 或 def.id() 拼 ResourceLocation 都会错：
    //         def.path()  → 附属卡会指向 dice_game:fireball（不存在）
    //         def.id()    → 含 ':'，ResourceLocation 解析出双命名空间
    // ------------------------------------------------------------------
    private void cardTags() {
        for (CardDef def : CardDefs.ALL) {
            Item item = itemOf(DiceGameMod.cardItem(def.id()));
            if (item == null) {
                continue;
            }
            // P1：CardKind 是类不是 enum，switch 不再成立，改按语义判定。
            // 语义与旧 switch 完全一致：ATTACK / DEFENSE 各自登记，
            // EFFECT 登记到 effect_cards + 分类 tag，UNKNOWN（及附属自定义类型）不登记。
            if (def.isAttack()) {
                append("cards/attack", item);
            } else if (def.isDefense()) {
                append("cards/defense", item);
            } else if (def.isEffect()) {
                // 代码用的大类，必须保持扁平（26 条直接成员，不引用子 tag）
                append("effect_cards", item);
                CardCategory cat = CardCategory.of(def.id());
                if (cat != null) {
                    append("cards/" + cat.tagPath(), item);
                }
            }
            // else：UNKNOWN / 附属自定义类型 —— 不登记，免得把未分类卡塞进任何集合
        }
        ref("cards/combat", "cards/attack", "cards/defense");
        ref("cards/effect", "effect_cards");
        ref("cards", "cards/combat", "cards/effect");
    }

    // ------------------------------------------------------------------
    // 筹码：54 = 赏金 8 / 疗愈 9 / 标记 8 / 能源 7 / 方块 7 / 通用 15
    // ------------------------------------------------------------------
    private void chipTags() {
        for (ChipDef def : ChipDefs.ALL) {
            ChipSystem sys = def.system();
            // NONE 没有对应 tag 文件；防御性跳过（当前没有筹码用它）
            if (sys == null || sys == ChipSystem.NONE) {
                continue;
            }
            Item item = itemOf(DiceGameMod.CHIPS.get(def.id()));
            if (item == null) {
                continue;
            }
            append("chips/" + sys.name().toLowerCase(Locale.ROOT), item);
        }
        // 联动筹码：ChipDefs.ALL 里只在装了对应模组时才有这一条，
        // 但 datagen 跑的时候未必装了 Create。所以按 id 硬编码追加一次。
        // addOptional 允许引用「当前不存在」的物品 —— 没装 Create 时该物品不存在，
        // TagLoader 会静默忽略，不会让整份 tag 加载失败。
        appendOptionalId("chips/" + ChipSystem.BLOCK.name().toLowerCase(Locale.ROOT),
                "chip_create_crank");
        // 女仆装（同属方块系联动筹码，处理方式与上面的曲柄完全一致）
        appendOptionalId("chips/" + ChipSystem.BLOCK.name().toLowerCase(Locale.ROOT),
                "chip_create_maid");
        ref("chips", prefix("chips/", CHIP_SYSTEMS));
    }

    // ------------------------------------------------------------------
    // 技能卡：30，按 RoleUpgrades.KINDS 的定位分组
    // ------------------------------------------------------------------
    private void roleCardTags() {
        int count = Math.min(RoleCards.count(), RoleUpgrades.KINDS.size());
        for (int i = 0; i < count; i++) {
            Item item = itemOf(DiceGameMod.ROLE_CARDS.get(RoleCards.id(i)));
            if (item == null) {
                continue;
            }
            String kind = RoleUpgrades.KINDS.get(i).name().toLowerCase(Locale.ROOT);
            append("role_cards/" + kind, item);
        }
        ref("role_cards", prefix("role_cards/", ROLE_KINDS));
    }

    // ------------------------------------------------------------------
    // 事件：15 = 好 8 + 坏 6 + 中性 1（COMPLEMENT）
    // ------------------------------------------------------------------
    private void eventTags() {
        Item neutral = null;
        for (TileEvents.Type type : TileEvents.Type.values()) {
            Item item = itemOf(DiceGameMod.EVENT_ITEMS.get(eventId(type)));
            if (item == null) {
                continue;
            }
            if (TileEvents.isGood(type)) {
                append("events/good", item);
            } else if (type != TileEvents.Type.COMPLEMENT) {
                append("events/bad", item);
            } else {
                // 中性事件（平等交换）两边都不进，只作为直接成员挂在大类上
                neutral = item;
            }
        }
        // 大类 = #good + #bad + 中性直挂，与手写 events.json 的条目顺序一致
        ref("events", "events/good", "events/bad");
        if (neutral != null) {
            append("events", neutral);
        }
    }

    /** 事件物品 id：{@code event_<枚举名小写>}（与 {@code DiceGameMod.EVENT_ITEMS} 的注册方式一致）。 */
    private static String eventId(TileEvents.Type type) {
        return "event_" + type.name().toLowerCase(Locale.ROOT);
    }

    // ------------------------------------------------------------------
    // 工具方法
    // ------------------------------------------------------------------

    /**
     * 取已注册的物品；未注册（{@code RESERVED_IDS} 之类的预留 id）返回 {@code null}。
     *
     * <p>预留 id 在 {@code DiceGameMod} 里根本不进 {@code DeferredRegister}，
     * 这里拿到的是 {@code null} map 值，跳过即可 —— 不能让它变成 NPE 把整次 datagen 打断。</p>
     */
    private static Item itemOf(net.neoforged.neoforge.registries.DeferredItem<Item> holder) {
        return holder == null ? null : holder.get();
    }

    /** 往 tag 里加一条直接成员。 */
    private void append(String path, Item item) {
        tag(key(path)).add(item);
    }

    /**
     * 按<b>物品 id</b> 往 tag 里加一条<b>可选</b>成员（不需要该物品已注册）。
     *
     * <p><b>为什么需要这个</b>：联动筹码（如 Create 的 {@code chip_create_crank}）
     * 只在装了对应模组时才注册成物品。datagen 运行时若没装那个模组，
     * {@code DiceGameMod.CHIPS} 里就没有它，{@link #append} 拿不到 Item。
     * 但 tag 又必须包含它，否则装了模组的玩家那边该筹码不在 tag 里。</p>
     *
     * <p>{@code addOptional} 生成的是 {@code {"id": "...", "required": false}} 形式的
     * 条目：目标物品不存在时 TagLoader <b>静默跳过</b>，不会让整份 tag 加载失败。
     * 这是原版专门为「可选跨模组引用」提供的机制。</p>
     *
     * @param path    tag 路径（不含命名空间），如 {@code chips/block}
     * @param itemId  物品 id（不含命名空间），如 {@code chip_create_crank}
     */
    private void appendOptionalId(String path, String itemId) {
        tag(key(path)).addOptional(
                ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, itemId));
    }

    /** 把子 tag 以 {@code #namespace:path} 形式引用进父 tag。 */
    private void ref(String parentPath, String... childPaths) {
        TagsProvider.TagAppender<Item> appender = tag(key(parentPath));
        for (String child : childPaths) {
            appender.addTag(key(child));
        }
    }

    private static String[] prefix(String prefix, String[] suffixes) {
        String[] out = new String[suffixes.length];
        for (int i = 0; i < suffixes.length; i++) {
            out[i] = prefix + suffixes[i];
        }
        return out;
    }
}
