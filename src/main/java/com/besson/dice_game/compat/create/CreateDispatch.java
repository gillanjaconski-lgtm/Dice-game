package com.besson.dice_game.compat.create;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ChipDef;
import com.besson.dice_game.chip.ChipDefs;
import com.besson.dice_game.chip.ChipSystem;
import com.besson.dice_game.compat.ModDispatch;
import com.besson.dice_game.compat.ModIds;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.api.stress.BlockStressValues;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * 机械动力（Create）联动接入点。
 *
 * <p><b>本包（{@code compat/create/}）是唯一允许 import {@code com.simibubi.*} 的地方。</b>
 * 未装 Create 时这些类<b>永远不会被加载</b>（{@link com.besson.dice_game.compat.CompatManager}
 * 的 {@code if (ModIds.loaded(...))} 是唯一入口），所以不会触发
 * {@code NoClassDefFoundError}。</p>
 *
 * <p><b>内容</b>：</p>
 * <ul>
 *   <li>「曲柄」联动筹码（方块系 / 占 1 点 / +3 方块值上限）</li>
 *   <li>「永动曲柄」方块 + 方块实体类型 + 方块物品</li>
 *   <li>应力注册（跟随 Create 的 {@code hand_crank} 配置）</li>
 * </ul>
 */
public final class CreateDispatch extends ModDispatch {

    /** 联动筹码 id（物品 id 是 {@code chip_create_crank}）。 */
    public static final String CRANK_CHIP_ID = "create_crank";

    /** 触发「永动曲柄」消耗的方块值。 */
    public static final int CRANK_COST = 2;

    /** 曲柄筹码提供的方块值上限加成。 */
    public static final int CRANK_BLOCK_CAP_BONUS = 3;

    /** 女仆装筹码 id（物品 id 是 {@code chip_create_maid}）。 */
    public static final String MAID_CHIP_ID = "create_maid";

    /** 女仆装提供的方块值上限加成。 */
    public static final int MAID_BLOCK_CAP_BONUS = 4;

    /** 女仆装筹码的点数消耗。 */
    public static final int MAID_CHIP_COST = 2;

    /**
     * 摇动手摇曲柄时<b>每次</b>消耗的方块值。
     *
     * <p><b>为什么是 1</b>：Create 的饥饿值消耗是「每次右键一次」（见
     * {@code HandCrankBlock#useItemOn} 字节码），方块值与之同频。女仆装自带 +4 上限，
     * 配 1 点/次时满上限 20 可摇 20 次，不至于一两下就抽干，也不至于形同免费。</p>
     *
     * <p><b>只扣得动增量段</b>：{@code LayerStore.spend} 只扣「事件给的增量」，
     * 筹码自带的基础段不会被扣 —— 所以扣不动时（{@code spend == 0}）不影响加成生效，
     * 这与「方块值归零后加成仍然生效」的定稿语义一致。</p>
     */
    public static final int MAID_CRANK_COST = 1;

    /**
     * 永动曲柄方块。
     *
     * <p>放在本类而不是主类，是为了让主类<b>完全不碰 Create 类型</b> ——
     * 主类若声明 {@code DeferredBlock<CreateCrankBlock>} 就会在未装 Create 时
     * 解析失败（字段类型也是类引用，会触发链接）。</p>
     */
    public static DeferredHolder<Block, Block> CRANK_BLOCK;

    /** 永动曲柄的方块实体类型。 */
    public static DeferredHolder<BlockEntityType<?>, BlockEntityType<CreateCrankBlockEntity>> CRANK_BE;

    /**
     * 永动曲柄的物品形态（{@link BlockItem}）。
     *
     * <p><b>仅供放置逻辑使用，不在任何界面显示</b>：</p>
     * <ul>
     *   <li>不进入创造模式页签（本类<b>不再覆写</b>
     *       {@link ModDispatch#acceptCreativeItems}，走默认空实现）</li>
     *   <li>玩家没有任何获取途径：方块被破坏时掉的是 Create 的手摇曲柄
     *       （见 {@code CreateCrankBlock#playerDestroy}），不掉自己</li>
     *   <li>玩家实际拿到的是 Create 的手摇曲柄；下蹲放置 + 装配「曲柄」筹码时
     *       由 {@code CreateCrankHandler} 用 {@code level.setBlock(...)} 替换成永动曲柄方块</li>
     * </ul>
     *
     * <p><b>为什么仍保留注册</b>：{@link BlockItem} 是方块能通过物品形态进入世界的
     * 前提之一，且原版 {@code Block#getCloneItemStack}、创造模式中键取方块等逻辑会
     * 按「方块 → 对应物品」查找；缺失时行为未定义。保留成本为零，删掉风险未知。</p>
     */
    public static DeferredItem<Item> CRANK_ITEM;

    @Override
    public String modId() {
        return ModIds.CREATE;
    }

    /**
     * 条件内容注册：在 mod 构造期、{@code RegisterEvent} 派发前调用。
     *
     * <p><b>调用时序</b>：由 {@code DiceGameMod} 的静态块<b>首行</b>触发
     * （早于 {@code CHIPS} 注册循环），保证 {@code ChipDefs.addCompat(...)}
     * 追加的筹码能被注册成物品。</p>
     */
    @Override
    public void registerContent() {
        // ---- 1. 联动筹码：方块系 / 占 1 点 / +3 方块值上限 ----
        ChipDefs.addCompat(new ChipDef(
                CRANK_CHIP_ID,
                "chip.dice_game.create_crank.name",
                ChipSystem.BLOCK,
                1,
                "chip.dice_game.create_crank.desc"));

        // 方块值上限 +3：走 LayerStore 的公开联动入口
        com.besson.dice_game.chip.layer.LayerStore.bonusCompat(
                CRANK_CHIP_ID,
                com.besson.dice_game.chip.layer.LayerKind.BLOCK,
                CRANK_BLOCK_CAP_BONUS);

        // ---- 1b. 女仆装筹码：方块系 / 占 2 点 / +4 方块值上限 ----
        // 效果本体在两条路径上：
        //   路径 A（Create 原版手摇曲柄）→ HandCrankUseMixin + HandCrankStressMixin
        //   路径 B（我们的永动曲柄）    → CreateCrankBlockEntity#calculateAddedStressCapacity
        // 这里只负责「筹码存在 + 上限 +4」，两条路径都靠 MAID_CHIP_ID 判装备。
        ChipDefs.addCompat(new ChipDef(
                MAID_CHIP_ID,
                "chip.dice_game.create_maid.name",
                ChipSystem.BLOCK,
                MAID_CHIP_COST,
                "chip.dice_game.create_maid.desc"));

        // 方块值上限 +4
        com.besson.dice_game.chip.layer.LayerStore.bonusCompat(
                MAID_CHIP_ID,
                com.besson.dice_game.chip.layer.LayerKind.BLOCK,
                MAID_BLOCK_CAP_BONUS);

        // ---- 2. 方块 ----
        DeferredRegister.Blocks blocks = DiceGameMod.BLOCKS;
        CRANK_BLOCK = blocks.register("create_crank",
                () -> new CreateCrankBlock(BlockBehaviour.Properties.of()
                        .mapColor(MapColor.WOOD)
                        .strength(2.0F)
                        .sound(SoundType.WOOD)
                        .noOcclusion()));

        // ---- 3. 方块实体类型 ----
        // CreateCrankBlockEntity 的两参构造器内部从 CRANK_BE 取类型，
        // 所以这里用标准方法引用即可（工厂只在造 BE 时才被调用，那时字段已赋值）。
        CRANK_BE = DiceGameMod.BLOCK_ENTITIES.register("create_crank",
                () -> BlockEntityType.Builder.of(CreateCrankBlockEntity::new,
                        CRANK_BLOCK.get()).build(null));

        // ---- 4. 方块物品（放置用；不在任何界面显示） ----
        // 仍保留 BlockItem：方块放置/中键取方块/原版「方块→物品」查找都依赖它。
        // 但本类不覆写 acceptCreativeItems，所以它不会出现在创造页签里。
        CRANK_ITEM = DiceGameMod.ITEMS.register("create_crank",
                () -> new BlockItem(CRANK_BLOCK.get(), new Item.Properties()));
    }

    /**
     * 通用初始化：注册应力 + 挂事件监听。
     *
     * <p>时机是 {@code FMLCommonSetupEvent}，此时方块已注册完成，可以安全 {@code .get()}。</p>
     */
    @Override
    public void commonSetup() {
        // 应力容量跟随 Create 的 hand_crank 配置：
        // 每次求值时都去问 Create 当前配置，所以玩家改 create-server.toml 后立即生效。
        BlockStressValues.CAPACITIES.register(CRANK_BLOCK.get(),
                () -> BlockStressValues.getCapacity(AllBlocks.HAND_CRANK.get()));

        // 放置后替换的事件监听
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(CreateCrankHandler.class);
    }

    // 注意：本类不覆写 ModDispatch#acceptCreativeItems。
    // 永动曲柄只是「筹码触发时的替换方块」，玩家不该从创造页签拿到它的物品形态。
    // 默认实现是空方法，不覆写即等价于「不往页签里塞任何东西」。
}
