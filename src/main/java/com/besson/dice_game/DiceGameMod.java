package com.besson.dice_game;

import com.besson.dice_game.item.BlankCardItem;
import com.besson.dice_game.item.HeadDiceItem;
import com.mojang.logging.LogUtils;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.slf4j.Logger;

/**
 * 骰子游戏（Dice Game）主类 —— Minecraft 1.21.1 / NeoForge 21.1.x
 *
 * <p>规划内容：</p>
 * <ul>
 *   <li>饰品：筹码装配系统</li>
 *   <li>战斗：新 UI 与战斗机制</li>
 *   <li>配方：道具合成</li>
 *   <li>交易：商店购物</li>
 *   <li>事件：随机 / 触发式事件</li>
 * </ul>
 *
 * <p>当前是骨架：注册一个示例物品 + 一个创造模式页签，
 * 用来验证开发环境与注册链路是否正常。</p>
 */
@Mod(DiceGameMod.MOD_ID)
public class DiceGameMod {

    /** 模组标识，必须与 gradle.properties 的 mod_id 一致 */
    public static final String MOD_ID = "dice_game";

    public static final Logger LOGGER = LogUtils.getLogger();

    // ------------------------------------------------------------------
    // 注册器
    // ------------------------------------------------------------------

    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MOD_ID);

    public static final DeferredRegister<CreativeModeTab> CREATIVE_TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, MOD_ID);

    /** 方块注册器 */
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MOD_ID);

    /**
     * 方块实体类型注册器。
     *
     * <p>注意：{@code ENTITIES} 是给 Entity 用的，<b>不是</b> BlockEntityType，
     * 所以方块实体必须单独开一个注册器。</p>
     */
    public static final DeferredRegister<net.minecraft.world.level.block.entity.BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, MOD_ID);

    /** 骰子方块 0~10（0 为空白面） */
    public static final java.util.List<DeferredBlock<com.besson.dice_game.block.DiceBlock>> DICE_BLOCKS =
            new java.util.ArrayList<>();
    public static final java.util.List<DeferredItem<net.minecraft.world.item.BlockItem>> DICE_BLOCK_ITEMS =
            new java.util.ArrayList<>();

    static {
        for (int i = 0; i <= 10; i++) {
            final String name = "dice_block_" + i;
            var block = BLOCKS.registerBlock(name,
                    com.besson.dice_game.block.DiceBlock::new,
                    net.minecraft.world.level.block.state.BlockBehaviour.Properties.of()
                            .strength(0.5f)
                            .noOcclusion());
            DICE_BLOCKS.add(block);
            DICE_BLOCK_ITEMS.add(ITEMS.register(name,
                    () -> new net.minecraft.world.item.BlockItem(block.get(),
                            new Item.Properties())));
        }
    }

    /** 取指定点数的骰子方块（0~10，越界回退到 0） */
    public static com.besson.dice_game.block.DiceBlock diceBlock(int value) {
        int i = Math.max(0, Math.min(10, value));
        return DICE_BLOCKS.get(i).get();
    }

    /** 城镇建筑：书店（词条附加） */
    public static final DeferredBlock<com.besson.dice_game.block.TownStationBlock> BOOKSTORE =
            BLOCKS.register("bookstore", () -> new com.besson.dice_game.block.TownStationBlock(
                    com.besson.dice_game.block.TownStationBlock.Kind.BOOKSTORE,
                    net.minecraft.world.level.block.state.BlockBehaviour.Properties.of()
                            .strength(2.0F)
                            .sound(net.minecraft.world.level.block.SoundType.WOOD)
                            .noOcclusion()));

    /** 城镇建筑：合成屋（21 张卡牌制作） */
    public static final DeferredBlock<com.besson.dice_game.block.TownStationBlock> SYNTHESIS_HOUSE =
            BLOCKS.register("synthesis_house", () -> new com.besson.dice_game.block.TownStationBlock(
                    com.besson.dice_game.block.TownStationBlock.Kind.SYNTHESIS_HOUSE,
                    net.minecraft.world.level.block.state.BlockBehaviour.Properties.of()
                            .strength(2.0F)
                            .sound(net.minecraft.world.level.block.SoundType.WOOD)
                            .noOcclusion()));

    /** 城镇建筑：重铸台（词条刷新与锁定） */
    public static final DeferredBlock<com.besson.dice_game.block.TownStationBlock> REFORGE_TABLE =
            BLOCKS.register("reforge_table", () -> new com.besson.dice_game.block.TownStationBlock(
                    com.besson.dice_game.block.TownStationBlock.Kind.REFORGE_TABLE,
                    net.minecraft.world.level.block.state.BlockBehaviour.Properties.of()
                            .strength(2.0F)
                            .sound(net.minecraft.world.level.block.SoundType.ANVIL)
                            .noOcclusion()));

    /** 城镇建筑：小钱袋（骰点产币与经验成长） */
    public static final DeferredBlock<com.besson.dice_game.block.CoinBagBlock> COIN_BAG =
            BLOCKS.register("coin_bag", () -> new com.besson.dice_game.block.CoinBagBlock(
                    net.minecraft.world.level.block.state.BlockBehaviour.Properties.of()
                            .strength(1.0F)
                            .sound(net.minecraft.world.level.block.SoundType.WOOL)
                            .noOcclusion()));

    /** 小钱袋方块实体类型 */
    public static final DeferredHolder<net.minecraft.world.level.block.entity.BlockEntityType<?>,
            net.minecraft.world.level.block.entity.BlockEntityType<com.besson.dice_game.block.CoinBagBlockEntity>>
            COIN_BAG_BE = BLOCK_ENTITIES.register("coin_bag", () ->
                    net.minecraft.world.level.block.entity.BlockEntityType.Builder.of(
                            com.besson.dice_game.block.CoinBagBlockEntity::new,
                            COIN_BAG.get()).build(null));

    /** 城镇建筑方块物品（同步放入 MISC 创造标签页） */
    public static final DeferredItem<net.minecraft.world.item.BlockItem> BOOKSTORE_ITEM =
            ITEMS.register("bookstore", () -> new net.minecraft.world.item.BlockItem(
                    BOOKSTORE.get(), new Item.Properties()));
    public static final DeferredItem<net.minecraft.world.item.BlockItem> SYNTHESIS_HOUSE_ITEM =
            ITEMS.register("synthesis_house", () -> new net.minecraft.world.item.BlockItem(
                    SYNTHESIS_HOUSE.get(), new Item.Properties()));
    public static final DeferredItem<net.minecraft.world.item.BlockItem> REFORGE_TABLE_ITEM =
            ITEMS.register("reforge_table", () -> new net.minecraft.world.item.BlockItem(
                    REFORGE_TABLE.get(), new Item.Properties()));
    public static final DeferredItem<net.minecraft.world.item.BlockItem> COIN_BAG_ITEM =
            ITEMS.register("coin_bag", () -> new net.minecraft.world.item.BlockItem(
                    COIN_BAG.get(), new Item.Properties().stacksTo(1)));

    /** 数据组件：骰子点数（1~10，0 表示未掷） */
    public static final DeferredRegister.DataComponents DATA_COMPONENTS =
            DeferredRegister.createDataComponents(MOD_ID);

    /** 星币掉落物携带的数值 */
    public static final java.util.function.Supplier<net.minecraft.core.component.DataComponentType<Integer>> COIN_VALUE =
            DATA_COMPONENTS.registerComponentType("coin_value", builder -> builder
                    .persistent(com.mojang.serialization.Codec.INT)
                    .networkSynchronized(net.minecraft.network.codec.ByteBufCodecs.VAR_INT));

    public static final java.util.function.Supplier<net.minecraft.core.component.DataComponentType<Integer>> DICE_VALUE =
            DATA_COMPONENTS.registerComponentType("dice_value", builder -> builder
                    .persistent(com.mojang.serialization.Codec.INT)
                    .networkSynchronized(net.minecraft.network.codec.ByteBufCodecs.VAR_INT));

    /**
     * §138：技能卡自带的养成数据（等级 + 是否已潜能突破）。
     *
     * <p>放在卡物品的组件上而不是玩家 NBT：卡被取下、放箱子、丢掉再捡回来，数据都跟着卡走。</p>
     *
     * <p>2026-11-17：只剩 {@code (level, potential)}。狐火与收容生物印记已迁出到
     * {@link #ROLE_SEALS}，见 {@link com.besson.dice_game.data.RoleCardData} 的类注释。</p>
     */
    public static final java.util.function.Supplier<net.minecraft.core.component.DataComponentType<com.besson.dice_game.data.RoleCardData>> ROLE_DATA =
            DATA_COMPONENTS.registerComponentType("role_data", builder -> builder
                    .persistent(com.besson.dice_game.data.RoleCardData.CODEC)
                    .networkSynchronized(com.besson.dice_game.data.RoleCardData.STREAM_CODEC));

    /**
     * 2026-11-17：印记层数（<b>方案 B</b>）——一张 {@code Map<String, Integer>}（印记名 → 层数），
     * 挂在<b>技能卡</b>的组件上，所以印记<b>跟随技能卡</b>而不是跟随玩家。
     *
     * <p>为什么另开一个组件而不是塞进 {@link #ROLE_DATA}：印记的名字与数量都是各角色自定的
     * （人身保险 / 龙鳞 / 蓄势 / 优惠券 / 千金坠 / 护盾 / 废品回收 / 狐火……），用 Map 才不用每加一个角色
     * 就改一次 {@code RoleCardData} 的 record 形状与 codec。2026-11-17 已完成统一：
     * {@code RoleCardData} 只剩 {@code (level, potential)}，所有长驻资源都在本组件里。</p>
     *
     * <p>读写统一走 {@link com.besson.dice_game.data.RoleSeals}。</p>
     */
    public static final java.util.function.Supplier<net.minecraft.core.component.DataComponentType<java.util.Map<String, Integer>>> ROLE_SEALS =
            DATA_COMPONENTS.registerComponentType("role_seals", builder -> builder
                    .persistent(com.mojang.serialization.Codec.unboundedMap(
                            com.mojang.serialization.Codec.STRING, com.mojang.serialization.Codec.INT))
                    .networkSynchronized(net.minecraft.network.codec.ByteBufCodecs.map(
                            java.util.HashMap::new,
                            net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8,
                            net.minecraft.network.codec.ByteBufCodecs.VAR_INT)));

    /** 词条数据组件：挂在筹码与效果牌 ItemStack 上，保存槽位上限与已附加词条列表 */
    public static final DeferredHolder<net.minecraft.core.component.DataComponentType<?>,
            net.minecraft.core.component.DataComponentType<com.besson.dice_game.affix.AffixComponent>> AFFIX_DATA =
            DATA_COMPONENTS.registerComponentType("affix_data", builder -> builder
                    .persistent(com.besson.dice_game.affix.AffixComponent.CODEC)
                    .networkSynchronized(com.besson.dice_game.affix.AffixComponent.STREAM_CODEC));


    // ------------------------------------------------------------------
    // 音效（对应 assets/dice_game/sounds.json）
    // ------------------------------------------------------------------

    /** 药水效果 */
    public static final DeferredRegister<net.minecraft.world.effect.MobEffect> MOB_EFFECTS =
            DeferredRegister.create(Registries.MOB_EFFECT, MOD_ID);

    public static final DeferredHolder<net.minecraft.world.effect.MobEffect, net.minecraft.world.effect.MobEffect>
            LIGHTNING_STORM = MOB_EFFECTS.register("lightning_storm",
                    com.besson.dice_game.mobeffect.LightningStormEffect::new);

    public static final DeferredHolder<net.minecraft.world.effect.MobEffect, net.minecraft.world.effect.MobEffect>
            PURSUIT = MOB_EFFECTS.register("pursuit", com.besson.dice_game.mobeffect.PursuitEffect::new);

    /** 改造：倒计时结束造成当前血量的星斗伤害 */
    public static final DeferredHolder<net.minecraft.world.effect.MobEffect, net.minecraft.world.effect.MobEffect>
            MODIFICATION = MOB_EFFECTS.register("modification",
                    com.besson.dice_game.mobeffect.ModificationEffect::new);

    /** 天降神兵：创造飞行 + 伤害免疫 */
    public static final DeferredHolder<net.minecraft.world.effect.MobEffect, net.minecraft.world.effect.MobEffect>
            DIVINE = MOB_EFFECTS.register("divine",
                    com.besson.dice_game.mobeffect.DivineEffect::new);

    /** 岿然不动（效果牌）：护甲 +12，持续 120 秒 */
    public static final DeferredHolder<net.minecraft.world.effect.MobEffect, net.minecraft.world.effect.MobEffect>
            IMMOVABLE = MOB_EFFECTS.register("immovable", () ->
                    new com.besson.dice_game.mobeffect.BuffEffect(
                            net.minecraft.world.effect.MobEffectCategory.BENEFICIAL, 0x8FA7C8)
                            .addAttributeModifier(
                                    net.minecraft.world.entity.ai.attributes.Attributes.ARMOR,
                                    net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                                            MOD_ID, "immovable_armor"),
                                    12.0,
                                    net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE));

    /**
     * 蓄力完毕（G3 事件重做）：攻击力 +5，持续一次攻击（近战命中 或 决斗结束即消耗）。
     *
     * <p>属性加成走效果自带的 {@code addAttributeModifier}，效果一消失原版就自动摘掉，
     * 不需要像 {@link com.besson.dice_game.mobeffect.BuffStacks} 那样自己记账
     * （那是「可叠加多份、每份独立计时」才需要的）。消耗逻辑见
     * {@link com.besson.dice_game.mobeffect.ChargeReady}。</p>
     */
    public static final DeferredHolder<net.minecraft.world.effect.MobEffect, net.minecraft.world.effect.MobEffect>
            CHARGE_READY = MOB_EFFECTS.register("charge_ready", () ->
                    new com.besson.dice_game.mobeffect.BuffEffect(
                            net.minecraft.world.effect.MobEffectCategory.BENEFICIAL, 0xFF5555)
                            .addAttributeModifier(
                                    net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE,
                                    net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                                            MOD_ID, "charge_ready_attack"),
                                    5.0,
                                    net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE));

    /**
     * 狂暴（效果牌）：最多 15 份，<b>每份是一个独立效果</b>（HUD 各占一行、各自倒计时，
     * 名字「狂暴 1」…「狂暴 15」）；属性加成由
     * {@link com.besson.dice_game.mobeffect.BuffStacks} 逐份挂——效果本身不带修饰符（§67）。
     */
    public static final java.util.List<DeferredHolder<net.minecraft.world.effect.MobEffect, net.minecraft.world.effect.MobEffect>>
            RAGE_SLOTS = stackSlots("rage", 0xFF6B6B);

    /** 王之力（效果牌）：最多 15 份，每份独立效果（「王之力 1」…），各自 150 秒（§67） */
    public static final java.util.List<DeferredHolder<net.minecraft.world.effect.MobEffect, net.minecraft.world.effect.MobEffect>>
            KINGS_SLOTS = stackSlots("kings_power", 0xFFD24A);

    /**
     * 浑身是劲（C4 新增，雪糕给的 buff）：最多 9 份，每份独立效果（「浑身是劲」×9）。
     *
     * <p>每份攻击 +2 / 移速 +0.01，由
     * {@link com.besson.dice_game.mobeffect.BuffStacks} 逐份挂——效果本身不带修饰符（与 RAGE / KINGS 同构）。
     * 图标见 {@code textures/mob_effect/vigor.png}，9 个槽位共用同一张。</p>
     */
    public static final java.util.List<DeferredHolder<net.minecraft.world.effect.MobEffect, net.minecraft.world.effect.MobEffect>>
            VIGOR_SLOTS = stackSlots("vigor", 0xC8703A);

    /**
     * 鼓舞（喷溅型力量药水给的 buff）：最多 9 份，每份独立效果（「鼓舞」×9），各自 120 秒。
     *
     * <p>每份攻击 +2，由 {@link com.besson.dice_game.mobeffect.BuffStacks} 逐份挂——效果本身不带修饰符。</p>
     */
    public static final java.util.List<DeferredHolder<net.minecraft.world.effect.MobEffect, net.minecraft.world.effect.MobEffect>>
            INSPIRE_SLOTS = stackSlots("inspire", 0x932423);

    /**
     * 生成一组「可叠加效果」的 15 个占位（§67）。
     *
     * <p>原版一条效果只能显示一个倒计时，层数只能靠 amplifier 变成「ⅠⅡⅢ」。要让每份各占一行、
     * 名字变成「狂暴 1 / 狂暴 2」，就必须是不同的 {@code MobEffect} 条目（游戏名来自注册名）。</p>
     */
    private static java.util.List<DeferredHolder<net.minecraft.world.effect.MobEffect, net.minecraft.world.effect.MobEffect>>
            stackSlots(String base, int color) {
        int max = com.besson.dice_game.mobeffect.BuffStacks.MAX;
        java.util.List<DeferredHolder<net.minecraft.world.effect.MobEffect, net.minecraft.world.effect.MobEffect>> out =
                new java.util.ArrayList<>(max);
        for (int i = 1; i <= max; i++) {
            out.add(MOB_EFFECTS.register(base + "_" + i, () ->
                    new com.besson.dice_game.mobeffect.BuffEffect(
                            net.minecraft.world.effect.MobEffectCategory.BENEFICIAL, color)));
        }
        return java.util.List.copyOf(out);
    }

    /** 是他干的（效果牌）：永久标记，交易声望拉满负面 */
    public static final DeferredHolder<net.minecraft.world.effect.MobEffect, net.minecraft.world.effect.MobEffect>
            FRAMED = MOB_EFFECTS.register("framed", () ->
                    new com.besson.dice_game.mobeffect.BuffEffect(
                            net.minecraft.world.effect.MobEffectCategory.HARMFUL, 0x7A2E2E));

    /** 标记：可叠加层数，每层受到的全部伤害 +1，持续 120 秒（见 Marks） */
    public static final DeferredHolder<net.minecraft.world.effect.MobEffect, net.minecraft.world.effect.MobEffect>
            MARK = MOB_EFFECTS.register("mark", () ->
                    new com.besson.dice_game.mobeffect.BuffEffect(
                            net.minecraft.world.effect.MobEffectCategory.HARMFUL, 0xD9534F));

    /** 悬赏：被击杀时击杀者多得 3 金币，黄光 90 秒（见 Bounty） */
    public static final DeferredHolder<net.minecraft.world.effect.MobEffect, net.minecraft.world.effect.MobEffect>
            BOUNTY = MOB_EFFECTS.register("bounty", () ->
                    new com.besson.dice_game.mobeffect.BuffEffect(
                            net.minecraft.world.effect.MobEffectCategory.HARMFUL, 0xFFC800));

    /**
     * 命定的结局（role_12 占卜少女潜能）：<b>承载「90s 内星斗场最终伤害 +10%、死亡给击杀者一张星愿之力」</b>的状态。
     *
     * <p>它自己不带任何属性修饰符、也不 tick —— 纯粹是一个「当前有命定的结局」的状态标记 + 90s 计时器。
     * 语义对照 {@link #VAMPIRIC_BLOOD}：事实判定（伤害 +10% 乘数 / 死亡给牌）只读它，时长交给原版 tick，
     * 星斗场内由 {@code ArenaFreeze} 续期（用户已确认接受）。见
     * {@link com.besson.dice_game.data.role.FortuneTellerSkillAdapter}。</p>
     */
    public static final DeferredHolder<net.minecraft.world.effect.MobEffect, net.minecraft.world.effect.MobEffect>
            DESTINED_ENDING = MOB_EFFECTS.register("destined_ending",
                    com.besson.dice_game.mobeffect.DestinedEnding::new);

    /** 方向抉择（效果牌）：创造飞行，持续期间可自由飞行，到期收回（见 DivineHandler） */
    public static final DeferredHolder<net.minecraft.world.effect.MobEffect, net.minecraft.world.effect.MobEffect>
            FLIGHT = MOB_EFFECTS.register("flight", () ->
                    new com.besson.dice_game.mobeffect.BuffEffect(
                            net.minecraft.world.effect.MobEffectCategory.BENEFICIAL, 0x7FD8FF));

    /**
     * 福泽（role_21 风水师主动）：<b>承载「120s 福泽」的状态标记 + 计时器</b>（黑紫块图标占位，待用户贴图）。
     *
     * <p>它自己不带属性修饰符、也不 tick —— 纯标记 + 原版 tick 管时长。语义对照
     * {@link #VAMPIRIC_BLOOD} / {@link #DESTINED_ENDING}：事实判定（「目标是否有我的福泽」、
     * 「福泽溢出转攻击」）只读它，时长交给原版。施加者（owner UUID）与溢出累计的攻击力由
     * {@link com.besson.dice_game.data.role.FuzeTracker} 用内存 Map 记，到期/移除时清理。</p>
     *
     * <p>图标：先用 {@code BuffEffect} 的色块占位（{@code 0x5A2A6E} 黑紫），不注册独立贴图，
     * 原版会用默认效果纹理（与 FRAMED / IMMOVABLE 等「临时无贴图」处理一致，后续再给 png）。</p>
     */
    public static final DeferredHolder<net.minecraft.world.effect.MobEffect, net.minecraft.world.effect.MobEffect>
            FUZE = MOB_EFFECTS.register("fuze", () ->
                    new com.besson.dice_game.mobeffect.BuffEffect(
                            net.minecraft.world.effect.MobEffectCategory.BENEFICIAL, 0x5A2A6E));

    /** 金币炸弹（坏事件）：180s 倒计时结束对持有者及周围 6m 生物造成 3 点星斗伤害（见 CoinBombTracker） */
    public static final DeferredHolder<net.minecraft.world.effect.MobEffect, net.minecraft.world.effect.MobEffect>
            COIN_BOMB = MOB_EFFECTS.register("coin_bomb",
                    com.besson.dice_game.mobeffect.CoinBombEffect::new);

    /**
     * 吸血印记（role_04 吸血鬼）：<b>承载「吸血印记持续 90s」的那条效果</b>。
     *
     * <p>它自己不带任何属性修饰符、也不 tick —— 纯粹是一个「现在有吸血」的状态标记 + 计时器。
     * 吸血判定（{@code VampireSkillAdapter#hasVampiricBlood}）只读它，时长由原版 tick 管。</p>
     *
     * <p>为什么不靠 {@code RoleSeals} 的层数计时：印记只存 int，没有「到期时刻」这个概念，
     * 详见 {@code seal/SealDef#VAMPIRIC_BLOOD} 的方案对比。</p>
     *
     * <p>⚠ 星斗场内它会被 {@code ArenaFreeze#onEffectExpired} 续期到 400 tick
     * （{@code ArenaEffects#hold}），这是星斗场「战斗中药水不该掉」的既有规则，
     * 对吸血无影响（判定只看在不在，不看还剩多久）。</p>
     */
    public static final DeferredHolder<net.minecraft.world.effect.MobEffect, net.minecraft.world.effect.MobEffect>
            VAMPIRIC_BLOOD = MOB_EFFECTS.register("vampiric_blood", () ->
                    new com.besson.dice_game.mobeffect.BuffEffect(
                            net.minecraft.world.effect.MobEffectCategory.BENEFICIAL, 0x8B1A1A));

    // ★ 2026-11-20 曾删除排气管的「自定义贴图火焰粒子」——
    //   排气管火星回退原版 ParticleTypes.FLAME / SOUL_FIRE_FLAME（见 entity/YouthMountParticles），
    //   Automobility 的 4 帧火焰贴图改由 client/entity/YouthMountRenderer 画成管口 3D 尾焰立方体。

    /** 粒子类型注册器（自定义粒子）。 */
    public static final DeferredRegister<net.minecraft.core.particles.ParticleType<?>> PARTICLE_TYPES =
            DeferredRegister.create(net.minecraft.core.registries.Registries.PARTICLE_TYPE, MOD_ID);

    /** 增益状态上浮彩色竖条 '|' 粒子（通过 vx/vy/vz 传入 RGB 染色）。 */
    public static final DeferredHolder<net.minecraft.core.particles.ParticleType<?>,
            net.minecraft.core.particles.SimpleParticleType> BUFF_BAR_PARTICLE =
            PARTICLE_TYPES.register("buff_bar",
                    () -> new net.minecraft.core.particles.SimpleParticleType(false));

    /** 回复/美食效果牌绿色 '+' 粒子。 */
    public static final DeferredHolder<net.minecraft.core.particles.ParticleType<?>,
            net.minecraft.core.particles.SimpleParticleType> HEAL_PLUS_PARTICLE =
            PARTICLE_TYPES.register("heal_plus",
                    () -> new net.minecraft.core.particles.SimpleParticleType(false));

    /** 猝死状态（modification）环绕/上浮粒子。 */
    public static final DeferredHolder<net.minecraft.core.particles.ParticleType<?>,
            net.minecraft.core.particles.SimpleParticleType> SUDDEN_DEATH_PARTICLE =
            PARTICLE_TYPES.register("sudden_death",
                    () -> new net.minecraft.core.particles.SimpleParticleType(false));

    /** 实体 */
    public static final DeferredRegister<net.minecraft.world.entity.EntityType<?>> ENTITIES =
            DeferredRegister.create(net.minecraft.core.registries.Registries.ENTITY_TYPE, MOD_ID);

    public static final DeferredHolder<net.minecraft.world.entity.EntityType<?>,
            net.minecraft.world.entity.EntityType<com.besson.dice_game.mob.RaccoonThiefEntity>> RACCOON_THIEF =
            ENTITIES.register("raccoon_thief", () -> net.minecraft.world.entity.EntityType.Builder
                    .of(com.besson.dice_game.mob.RaccoonThiefEntity::new,
                            net.minecraft.world.entity.MobCategory.CREATURE)
                    .sized(0.7F, 0.9F)
                    .clientTrackingRange(10)
                    .build("raccoon_thief"));

    /**
     * 触手（role_27 魔物触手主动召唤的生物）。{@link com.besson.dice_game.mob.TentacleEntity}
     *
     * <p>{@code CREATURE} 分类、{@code 0.9×2.0} 碰撞尺寸、{@code clientTrackingRange(10)}。
     * 固定炮台，不寻路。</p>
     */
    public static final DeferredHolder<net.minecraft.world.entity.EntityType<?>,
            net.minecraft.world.entity.EntityType<com.besson.dice_game.mob.TentacleEntity>> TENTACLE =
            ENTITIES.register("tentacle", () -> net.minecraft.world.entity.EntityType.Builder
                    .of(com.besson.dice_game.mob.TentacleEntity::new,
                            net.minecraft.world.entity.MobCategory.CREATURE)
                    .sized(0.9F, 2.0F)
                    .clientTrackingRange(10)
                    .build("tentacle"));

    /**
     * 青春少女坐骑实体（role_17 主动技能）。{@link com.besson.dice_game.entity.YouthMountEntity}
     *
     * <p>载具：{@code MISC} 分类、尺寸约等于原版矿车（0.98×0.7）、{@code clientTrackingRange(64)}
     * 让远处也能同步，{@code updateInterval(1)} 每 tick 同步位置（载具移动快，间隔大了会「跳」）。
     * 不设 {@code noSave}：万一存档时有残留，重载后 tick 会因「无骑手」自清。</p>
     */
    public static final DeferredHolder<net.minecraft.world.entity.EntityType<?>,
            net.minecraft.world.entity.EntityType<com.besson.dice_game.entity.YouthMountEntity>> YOUTH_MOUNT =
            ENTITIES.register("youth_mount", () -> net.minecraft.world.entity.EntityType.Builder
                    .of(com.besson.dice_game.entity.YouthMountEntity::new,
                            net.minecraft.world.entity.MobCategory.MISC)
                    .sized(1.3F, 1.6F)
                    .clientTrackingRange(64)
                    .updateInterval(1)
                    .build("youth_mount"));

    /** 筹码界面已改为纯数据包驱动（§113），不再注册容器菜单。 */

    /** §135/§138：玩家身上的「已装备技能卡」，走 NeoForge Data Attachment。 */
    public static final DeferredRegister<net.neoforged.neoforge.attachment.AttachmentType<?>> ATTACHMENTS =
            DeferredRegister.create(net.neoforged.neoforge.registries.NeoForgeRegistries.ATTACHMENT_TYPES, MOD_ID);

    /**
     * §138：玩家身上「已装备的技能卡」——直接存整张 {@link net.minecraft.world.item.ItemStack}，
     * 和 Travelers-Backpack 1.21-neoforge 一致；等级等数据挂在卡的 {@link #ROLE_DATA} 组件上。
     *
     * <p>{@code copyOnDeath()} → 死亡不掉；卡本身带组件，所以取下再装回来数据原样。</p>
     */
    public static final java.util.function.Supplier<net.neoforged.neoforge.attachment.AttachmentType<net.minecraft.world.item.ItemStack>> ROLE_CARD =
            ATTACHMENTS.register("role_card", () -> net.neoforged.neoforge.attachment.AttachmentType
                    .builder(() -> net.minecraft.world.item.ItemStack.EMPTY)
                    // 必须用 OPTIONAL_CODEC：CODEC 是「非空」变体，空的 ItemStack
                    // （没装备技能卡时的默认值）会写失败 —— 报
                    // "Item must not be minecraft:air; Value must be within range [1;99]: 0"，
                    // 然后整条附件序列化异常把死亡/重生的数据包也一起带崩（点重生没反应）
                    .serialize(net.minecraft.world.item.ItemStack.OPTIONAL_CODEC)
                    .copyOnDeath()
                    .build());

    public static final DeferredRegister<SoundEvent> SOUNDS =
            DeferredRegister.create(Registries.SOUND_EVENT, MOD_ID);

    /** §135：主动技能冷却结束提示音 */
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_SKILL_READY = sound("skill_ready");
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_INTRO = sound("arena_intro");
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_READY = sound("arena_ready");
    /**
     * 骰子滚动（连续）。
     *
     * <p><b>2026-11-16 用户裁定：音效已删除、只保留路径。</b>{@code sounds.json} 里的
     * {@code arena_dice_roll} 条目与 jar 内的 {@code arena/dice_roll.ogg} 都已删除；
     * 注册与所有 {@code play()} 调用<b>故意保留</b>——{@code SoundEvent} 本身是注册表对象，
     * 与 {@code sounds.json} 无关，缺了客户端音效表只会<b>静默</b>，不会崩。</p>
     *
     * <p>注意 {@code ArenaSound.bindReal()} 里<b>仍然要绑</b>它：不绑会回落到
     * {@code SoundEvents.UI_BUTTON_CLICK}（{@code ArenaSound} 静态块的原版兜底），
     * 那就变成「响一下原版点击声」而不是用户要的「没声音」。</p>
     */
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_DICE_ROLL = sound("arena_dice_roll");
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_KNOCKBACK = sound("arena_knockback");
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_CARD_USE = sound("arena_card_use");
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_RESULT = sound("arena_result");
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_VICTORY = sound("arena_victory");
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_BGM = sound("arena_bgm");
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_DODGE = sound("arena_dodge");
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_DICE_THROW = sound("dice_throw");
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_DICE_RESULT = sound("dice_result");
    /** 金币获得（每 1 金币响一次，客户端排队播放） */
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_COIN_GAIN = sound("coin_gain");
    /** 金币消耗（同样每 1 金币响一次） */
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_COIN_SPEND = sound("coin_spend");
    /** 主世界夜晚 BGM（替换通用 BGM） */
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_BGM_NIGHT = sound("arena_bgm_night");
    /** 末地维度 BGM（替换通用 BGM） */
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_BGM_END = sound("arena_bgm_end");
    /** 下界维度 BGM（替换通用 BGM，素材由用户剪辑版提供） */
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_BGM_NETHER = sound("arena_bgm_nether");
    /** 寒冷群系白天 BGM（2026-11-16 新增，素材 星斗场活动bgm-星斗场下雪bgm.wav） */
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_BGM_SNOW = sound("arena_bgm_snow");

    // ───────────── 星光摩托音效（2026-11-20，素材复制自 Automobility，MIT） ─────────────

    /**
     * 铜引擎循环声（copper_engine）：有人骑就响，pitch 随速度变化。
     * 由 {@code client/entity/YouthMountEngineSound} 作为循环 SoundInstance 管理，
     * 素材 {@code sounds/mount/copper_engine.ogg}（Automobility 原版复制）。
     *
     * <p><b>2026-11-21 用户定稿：引擎音就用铜，不再提供切换。</b>
     * 曾经的「6 选 1」（stone/copper/iron/gold/diamond/creative 六个 SoundEvent +
     * {@code engineSoundFor()} + {@code MountEngineConfig} + 选择器界面里的引擎音条）
     * 已随用户选定 copper 而整体删除，只保留本字段。素材目录里也只留
     * {@code copper_engine.ogg}（其余 5 个已删）。</p>
     */
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_MOUNT_ENGINE = sound("mount_engine");

    private static DeferredHolder<SoundEvent, SoundEvent> sound(String name) {
        return SOUNDS.register(name,
                () -> SoundEvent.createVariableRangeEvent(ResourceLocation.fromNamespaceAndPath(MOD_ID, name)));
    }

    // ------------------------------------------------------------------
    // 示例内容
    // ------------------------------------------------------------------

    /** 骰子：右键掷出 1~10 点，冷却 50 秒 */
    public static final DeferredItem<Item> DICE =
            ITEMS.register("dice", () -> new com.besson.dice_game.dice.DiceItem(
                    new Item.Properties().stacksTo(1)));

    /** 白卡材料：普通物品，最多堆叠 16 张，独立于战斗牌和效果牌注册。 */
    public static final DeferredItem<BlankCardItem> BLANK_CARD =
            ITEMS.register("blank_card", () -> new BlankCardItem(new Item.Properties().stacksTo(16)));

    /** 头骰：沿用骰子行为，单个堆叠。 */
    public static final DeferredItem<HeadDiceItem> HEAD_DICE =
            ITEMS.register("head_dice", () -> new HeadDiceItem(new Item.Properties().stacksTo(1)));

    /** 银行卡：不可堆叠，承载转账界面存入的金币，右键取出并消耗（可被不灭图腾消耗）。 */
    public static final DeferredItem<com.besson.dice_game.item.BankCardItem> BANK_CARD =
            ITEMS.register("bank_card", () -> new com.besson.dice_game.item.BankCardItem(
                    new Item.Properties().stacksTo(1)));

    /** 内部隐藏展示物品：筹码「不死图腾（block_totem）」触发免死时的客户端全屏激活演出图标（不进创造标签页/随机池/标签） */
    public static final DeferredItem<Item> TOTEM_FX_ICON =
            ITEMS.register("totem_fx_icon", () -> new Item(new Item.Properties().stacksTo(1)));

    /** 词条工坊 7 种材料（倾向淬炼、月光之尘精炼、阴影之核开槽） */
    public static final java.util.EnumMap<com.besson.dice_game.affix.AffixMaterial,
            DeferredItem<com.besson.dice_game.affix.AffixMaterialItem>> AFFIX_MATERIALS =
            new java.util.EnumMap<>(com.besson.dice_game.affix.AffixMaterial.class);

    static {
        for (com.besson.dice_game.affix.AffixMaterial mat : com.besson.dice_game.affix.AffixMaterial.values()) {
            AFFIX_MATERIALS.put(mat, ITEMS.register(mat.id(),
                    () -> new com.besson.dice_game.affix.AffixMaterialItem(mat,
                            new Item.Properties().stacksTo(64))));
        }
    }

    public static final DeferredHolder<SoundEvent, SoundEvent> SND_COIN_COST =
            registerSound("coin_cost");

    /** §71：传送格 / 事件「拥挤通道」用「角色出场音效」 */
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_TILE_TELEPORT =
            registerSound("tile_teleport");

    /** §79：地块「突击格」选完目标确认时的音效 */
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_TILE_ASSAULT =
            registerSound("tile_assault");

    /** §79：效果牌在生效目标位置播的音效 */
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_CARD_BRICK =
            registerSound("card_brick");
    /**
     * 效果牌「增益」音效。
     *
     * <p><b>2026-11-16 用户裁定：音效已删除、只保留路径。</b>见 {@link #SND_CARD_HEAL} 的说明。</p>
     */
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_CARD_BUFF =
            registerSound("card_buff");
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_CARD_LASER =
            registerSound("card_laser");
    /** 轨道炮（激光冲击）音效（§127：已确认素材） */
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_CARD_RAILGUN =
            registerSound("card_railgun");
    /**
     * 金币格音效（§127：已确认素材）。
     *
     * <p><b>2026-11-16：保留独立。</b>用户裁定星币格与雷电格<b>不并入</b>「事件出现」统一音效，
     * 仍各用各的素材。</p>
     */
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_TILE_COIN =
            registerSound("tile_coin");
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_CARD_GUIDE =
            registerSound("card_guide");
    /**
     * 效果牌「治疗」音效。
     *
     * <p><b>2026-11-16 用户裁定：音效已删除、只保留路径。</b>{@code sounds.json} 的
     * {@code card_heal} 条目与 {@code card/heal.ogg} 均已删除，{@code playAt} 调用保留——
     * 缺音效表只会静默，不报错、不崩（{@code DeferredHolder.get()} 取的是注册表对象）。</p>
     */
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_CARD_HEAL =
            registerSound("card_heal");
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_CARD_ROADBLOCK =
            registerSound("card_roadblock");
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_CARD_DETERRENCE =
            registerSound("card_deterrence");
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_UI_EVENT_IN =
            registerSound("ui_event_in");
    /**
     * 界面倒计时警告音。
     *
     * <p><b>2026-11-16 用户裁定：音效已删除、只保留路径。</b>见 {@link #SND_CARD_HEAL} 的说明。
     * 调用点在 {@code ShopCountdown} 与 {@code CrossroadScreen}，都保留。</p>
     */
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_UI_TIME_WARNING =
            registerSound("ui_time_warning");
    /** 卡牌商店卡牌出场翻面音效（Kenney UI Pack 2.0 / CC0） */
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_UI_CARD_FLIP =
            registerSound("ui_card_flip");
    /** 筹码商店筹码刷出翻面音效（Kenney UI Pack 2.0 / CC0） */
    public static final DeferredHolder<SoundEvent, SoundEvent> SND_UI_CHIP_FLIP =
            registerSound("ui_chip_flip");

    private static DeferredHolder<SoundEvent, SoundEvent> registerSound(String name) {
        return SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(
                ResourceLocation.fromNamespaceAndPath(MOD_ID, name)));
    }

    // ---- 卡牌（战斗牌 / 效果牌），数据见 CardDefs ----

    /**
     * 全部卡牌物品（裸 id → 物品句柄），顺序即创造页签中的顺序。
     *
     * <p><b>P1 起不再由静态块填充</b>，而是在 {@link #registerContent} 里填充
     * （{@code RegisterEvent}）。理由见该方法 javadoc：静态块在类加载期跑，
     * 与 NeoForge 并行 mod 构造存在竞态。</p>
     */
    public static final java.util.Map<String, DeferredItem<Item>> CARDS = new java.util.LinkedHashMap<>();

    /**
     * 常用内置卡牌的<b>完整 id</b> 常量（{@code CARDS} 的键）。
     *
     * <p>P1-A：{@code CARDS} 的键从裸 path 变成了完整 id，散落在各处的
     * {@code CARDS.get(DiceGameMod.CARDS_KEY_BLAST)} 必须同步。集中成常量而不是散写字符串，
     * 一是避免漏改（漏改只会静默拿到 {@code null}），二是把「内置卡」这件事
     * 显式写进类型系统 —— 附属的同名卡不会命中这些常量。</p>
     */
    public static final String CARDS_KEY_BLAST = "dice_game:blast";
    public static final String CARDS_KEY_ROADBLOCK = "dice_game:roadblock";
    public static final String CARDS_KEY_DETERRENCE = "dice_game:deterrence";
    public static final String CARDS_KEY_FRAMED = "dice_game:framed";
    public static final String CARDS_KEY_RAILGUN = "dice_game:railgun";
    public static final String CARDS_KEY_ATTACK_XL = "dice_game:attack_xl";

    /**
     * 按卡牌 id 取物品句柄；查不到返回 {@code null}。
     *
     * <p>P1-A：{@link #CARDS} 的键是<b>完整 id</b>（{@code "dice_game:attack_mid"}）。
     * 本方法把入参经 {@code CardDef.qualify} 规范化，所以：</p>
     * <ul>
     *   <li>旧代码传裸 path（{@code "attack_mid"}）→ 补成 {@code dice_game:attack_mid}，仍能命中；</li>
     *   <li>新代码传完整 id（{@code "mymod:fireball"}）→ 原样查；</li>
     *   <li>传常量（{@link #CARDS_KEY_BLAST}）→ 原样查。</li>
     * </ul>
     *
     * <p>裸 path 一律补主模组命名空间，这是<b>有意的</b>：裸 path 的语义是「内置卡」，
     * 附属的同名卡必须显式写自己的命名空间才查得到。</p>
     */
    public static DeferredItem<Item> cardItem(String cardId) {
        return cardId == null || cardId.isEmpty()
                ? null : CARDS.get(com.besson.dice_game.card.CardDef.qualify(cardId));
    }

    /**
     * 内容注册：把所有卡牌（内置 36 张 + 附属通过 api 登记的）注册成物品。
     *
     * <h2>为什么在 {@code RegisterEvent} 而不是静态块</h2>
     * <p>静态块在<b>类加载期</b>执行，而 NeoForge 的 mod 构造是<b>并行</b>的 —— 附属模组的
     * 静态块可能在本模组之后才跑完，导致 {@link com.besson.dice_game.card.CardBootstrap#collect()}
     * 收集不到它们的登记，且<b>静默失效</b>（无报错，卡就是不出现）。</p>
     *
     * <p>{@code RegisterEvent} 由 NeoForge <b>串行派发</b>（{@code GameData#postRegisterEvents}
     * → {@code ModLoader.postEventWrapContainerInModOrder}），此时所有 mod 的构造（含静态块）
     * 都已完成，collect 一定能拿到全部 pending 登记。</p>
     *
     * <h2>为什么用 {@code EventPriority.HIGHEST}</h2>
     * <p>本方法要调 {@code ITEMS.register(...)} 往 {@link #ITEMS} 里追加条目，而
     * {@code DeferredRegister.register(IEventBus)} 内部挂的 {@code addEntries} 处理器会：</p>
     * <ol>
     *   <li>遍历当时已有的 entries 并真正写进注册表（<b>快照语义</b>）；</li>
     *   <li>随后置 {@code seenRegisterEvent = true}。</li>
     * </ol>
     * <p>一旦它先跑，之后再调 {@code ITEMS.register(...)} 会直接抛
     * {@code IllegalStateException("Cannot register new entries to DeferredRegister after RegisterEvent has been fired.")}。
     * {@code DeferredRegister} 挂的是默认优先级 {@code NORMAL}，所以本处理器必须以
     * <b>更高的优先级</b>注册才能排在它之前；同时构造器里这一行也放在
     * {@code ITEMS.register(modEventBus)} 之前，双重保险。</p>
     */
    private static void registerContent(net.neoforged.neoforge.registries.RegisterEvent event) {
        // 只处理物品注册表：RegisterEvent 对每个注册表各派发一次
        if (!event.getRegistryKey().equals(Registries.ITEM)) {
            return;
        }
        // ① 先把附属的 pending 翻译成 CardDef（追加进 CardDefs.ALL）
        com.besson.dice_game.card.CardBootstrap.collect();
        // ② 效果实现桥接到 CardEffects（HashMap，早于首次用牌即可）
        com.besson.dice_game.card.CardBootstrap.registerEffects();
        // ③ 再注册所有卡牌物品（内置 36 张 + 附属登记的）
        //
        // P1-A：CARDS 的键是卡牌的【完整 id】（"dice_game:attack_mid" /
        //        "mymod:fireball"），物品的注册 id 走 itemPathOf()：
        //        内置卡 → path（"attack_mid"，与旧 jar 完全一致，贴图/模型不用动）
        //        附属卡 → "<namespace>_<path>"（"mymod_fireball"，避免与内置 path 撞车）
        for (com.besson.dice_game.card.CardDef def : com.besson.dice_game.card.CardDefs.ALL) {
            CARDS.put(def.id(), ITEMS.register(itemPathOf(def),
                    () -> new com.besson.dice_game.card.CardItem(def, new Item.Properties().stacksTo(1))));
        }
    }

    /**
     * 卡牌的<b>物品注册 id</b>（只有 path，不含命名空间）。
     *
     * <h2>为什么物品 id 与卡牌 id 不一致</h2>
     * <p>{@link #ITEMS} 是 {@code DeferredRegister.createItems(MOD_ID)} —— 它<b>绑定</b>
     * {@code dice_game:} 命名空间，且 {@code ResourceLocation} 的 path 不允许 {@code ':'}。
     * 所以附属卡的物品<b>不可能</b>注册到 {@code mymod:} 下（除非附属自己建
     * {@code DeferredRegister}，那要求附属写注册代码、并自己处理创造页签与贴图）。</p>
     *
     * <p><b>三种解法的取舍</b>（本批次选 A）：</p>
     * <table border="1">
     *   <caption>物品 id 方案对比</caption>
     *   <tr><th>方案</th><th>做法</th><th>结果</th></tr>
     *   <tr><td><b>A（采用）</b></td><td>附属卡物品注册到 {@code dice_game:<ns>_<path>}</td>
     *       <td>零附属代码；物品 id 带前缀天然避让冲突</td></tr>
     *   <tr><td>B</td><td>附属自己注册物品，主模组只收卡牌数据</td>
     *       <td>更干净，但要求附属写注册代码 + 自己的创造页签</td></tr>
     *   <tr><td>C</td><td>{@code DeferredRegister.create(..., 附属 modid)} 动态创建</td>
     *       <td>技术上可行，但要跨 mod 拿到 bus 与注册时机，复杂且易崩</td></tr>
     * </table>
     *
     * <p><b>因此</b>：卡牌<b>数据</b> id 用完整命名空间（{@code mymod:fireball}），
     * 卡牌<b>物品</b> id 是 {@code dice_game:mymod_fireball}。
     * 玩家在物品栏里看到的是「骰子游戏的物品」，与「内容归属附属」的语义有一层错位 ——
     * 这是「不让主模组替附属背注册代码」的代价，也是后续批次（方案 B）可以改进的点。</p>
     *
     * <p><b>内置卡为什么返回纯 path</b>：{@code dice_game:attack_mid} 的物品 id
     * 历史上就是 {@code attack_mid}，贴图（{@code textures/item/card/attack_mid.png}）、
     * 模型、tag 全按这个 path 写的。加前缀会一次性打断 36 张卡的全部资源与既有数据，
     * 收益为零 —— 内置卡的 namespace 本来就是 {@code dice_game}，没有歧义。</p>
     */
    public static String itemPathOf(com.besson.dice_game.card.CardDef def) {
        return def == null ? "" : def.itemPath();
    }

    /**
     * 卡牌物品 id（完整 {@code ResourceLocation}）；查不到返回 {@code null}。
     *
     * <p>给需要「物品 id」而不是「物品句柄」的地方用（如 tag 生成、资源路径推导）。</p>
     */
    public static ResourceLocation itemIdOf(com.besson.dice_game.card.CardDef def) {
        if (def == null) {
            return null;
        }
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, itemPathOf(def));
    }

    /** 怪物蛋（小浣熊） */
    public static final DeferredItem<Item> RACCOON_EGG =
            ITEMS.register("raccoon_egg", () -> new com.besson.dice_game.mob.MonsterEggItem(
                    new Item.Properties().stacksTo(16)));

    /** 星币掉落物 */
    public static final DeferredItem<Item> STAR_COIN =
            ITEMS.register("star_coin", () -> new com.besson.dice_game.data.CoinDropItem(
                    new Item.Properties().stacksTo(64)));

    /** 筹码（暂无效果，仅备用） */
    public static final java.util.Map<String, DeferredItem<Item>> CHIPS = new java.util.LinkedHashMap<>();

    static {
        // ★ 时序铁律：联动筹码（如 Create 的「曲柄」）必须先追加进 ChipDefs.ALL，
        //   才能被下面的循环注册成物品。Java 静态块按声明顺序执行，所以这一行
        //   必须放在 for 循环之前 —— 放到构造器里就晚了（静态块先于构造器跑）。
        //   CompatManager 有 registered 标志，构造器里那次调用会提前 return，无副作用。
        com.besson.dice_game.compat.CompatManager.register();
        for (com.besson.dice_game.chip.ChipDef def
                : com.besson.dice_game.chip.ChipDefs.ALL) {
            CHIPS.put(def.id(), ITEMS.register("chip_" + def.id(),
                    () -> new com.besson.dice_game.chip.ChipItem(def,
                            new Item.Properties().stacksTo(1))));
        }
    }

    /** 技能卡：只有物品与贴图，角色数据留待重做 */
    public static final java.util.Map<String, DeferredItem<Item>> ROLE_CARDS =
            new java.util.LinkedHashMap<>();

    static {
        for (int i = 0; i < com.besson.dice_game.data.RoleCards.count(); i++) {
            String id = com.besson.dice_game.data.RoleCards.id(i);
            final int index = i + 1;
            ROLE_CARDS.put(id, ITEMS.register(id,
                    () -> new com.besson.dice_game.item.RoleCardItem(index,
                            new Item.Properties().stacksTo(1))));
        }
    }

    /**
     * 自选卡（抽奖格给玩家的第一张技能卡的替代品，每玩家只生效一次）。
     *
     * <p>右键打开自选界面；确认后由 {@code data.RoleSelectCards#redeem} 校验持有 → 消耗 1 张 →
     * 发放对应的技能卡。贴图只复用技能卡的卡底（{@code textures/item/role/base/role_01}），无物品图标层。</p>
     */
    public static final DeferredItem<Item> ROLE_SELECT_CARD =
            ITEMS.register("role_select_card",
                    () -> new com.besson.dice_game.item.RoleSelectCardItem(
                            new Item.Properties().stacksTo(1)));

    /** 事件物品：右键触发对应随机事件 */
    public static final java.util.Map<String, DeferredItem<Item>> EVENT_ITEMS =
            new java.util.LinkedHashMap<>();

    static {
        for (com.besson.dice_game.event.TileEvents.Type t
                : com.besson.dice_game.event.TileEvents.Type.values()) {
            String id = "event_" + t.name().toLowerCase(java.util.Locale.ROOT);
            // 事件物品不可堆叠：每个事件是「一张凭证」，堆叠会让「右键触发一次」的语义含糊
            EVENT_ITEMS.put(id, ITEMS.register(id,
                    () -> new com.besson.dice_game.event.EventItem(t,
                            new Item.Properties().stacksTo(1))));
        }
    }

    // ------------------------------------------------------------------
    // 创造模式页签：拆成 3 个（筹码 / 卡牌与技能卡 / 骰子与其它）
    // 顺序用 withTabsBefore(ResourceKey) 串起来，保证在物品栏里相邻显示：
    //   筹码 → 卡牌与技能卡 → 骰子与其它（整体排在原版所有页签之后，不抢首位）
    // § chips 不再 withTabsBefore（原版页签），不指定即默认排到原版全部页签之后；
    //   cards / misc 用 withTabsBefore 链到前一个模组页签，三者保持相邻。
    // ------------------------------------------------------------------

    /** 创造模式页签：筹码（54 枚） */
    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> CHIPS_TAB =
            CREATIVE_TABS.register("chips", () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup." + MOD_ID + ".chips"))
                    .icon(() -> new ItemStack(CHIPS.get("mark_sniper").get()))
                    .displayItems((parameters, output) -> {
                        CHIPS.values().forEach(h -> output.accept(h.get()));
                    })
                    .build());

    /** 创造模式页签：卡牌与技能卡（36 张战斗/效果牌 + 30 张技能卡） */
    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> CARDS_TAB =
            CREATIVE_TABS.register("cards", () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup." + MOD_ID + ".cards"))
                    .withTabsBefore(CHIPS_TAB.getKey())
                    .icon(() -> new ItemStack(CARDS.get(DiceGameMod.CARDS_KEY_ATTACK_XL).get()))
                    .displayItems((parameters, output) -> {
                        CARDS.values().forEach(h -> output.accept(h.get()));
                        ROLE_CARDS.values().forEach(h -> output.accept(h.get()));
                        // 自选卡（抽奖格首张技能卡的替代品）
                        output.accept(ROLE_SELECT_CARD.get());
                        output.accept(BLANK_CARD.get());
                    })
                    .build());

    /** 创造模式页签：骰子与其它（骰子 + 方块 + 事件 + 杂项） */
    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> MISC_TAB =
            CREATIVE_TABS.register("misc", () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup." + MOD_ID + ".misc"))
                    .withTabsBefore(CARDS_TAB.getKey())
                    .icon(() -> new ItemStack(DICE.get()))
                    .displayItems((parameters, output) -> {
                        output.accept(DICE.get());
                        output.accept(HEAD_DICE.get());
                        for (DeferredItem<net.minecraft.world.item.BlockItem> bi : DICE_BLOCK_ITEMS) {
                            output.accept(bi.get());
                        }
                        output.accept(BOOKSTORE_ITEM.get());
                        output.accept(SYNTHESIS_HOUSE_ITEM.get());
                        output.accept(REFORGE_TABLE_ITEM.get());
                        output.accept(COIN_BAG_ITEM.get());
                        // 联动方块物品（仅装了 Create 时非 null）
                        com.besson.dice_game.compat.CompatManager
                                .acceptExtraBlockItems(output);
                        output.accept(RACCOON_EGG.get());
                        output.accept(STAR_COIN.get());
                        output.accept(BANK_CARD.get());
                        for (DeferredItem<com.besson.dice_game.affix.AffixMaterialItem> mat : AFFIX_MATERIALS.values()) {
                            output.accept(mat.get());
                        }
                        for (DeferredItem<Item> ev : EVENT_ITEMS.values()) {
                            output.accept(ev.get());
                        }
                    })
                    .build());

    // ------------------------------------------------------------------
    // 构造：挂到模组事件总线
    // ------------------------------------------------------------------

    public DiceGameMod(IEventBus modEventBus, ModContainer modContainer) {
        // ★ 卡牌内容注册必须在 ITEMS.register(modEventBus) 之前挂上，且用 HIGHEST 优先级。
        //   registerContent 里要调 ITEMS.register(...) 追加条目，而 DeferredRegister 自己的
        //   addEntries 处理器（默认 NORMAL 优先级）跑完就会 seenRegisterEvent=true，
        //   之后再 register 直接抛 IllegalStateException。详见 registerContent 的 javadoc。
        modEventBus.addListener(net.neoforged.bus.api.EventPriority.HIGHEST,
                DiceGameMod::registerContent);

        BLOCKS.register(modEventBus);
        BLOCK_ENTITIES.register(modEventBus);
        ITEMS.register(modEventBus);
        CREATIVE_TABS.register(modEventBus);
        SOUNDS.register(modEventBus);
        MOB_EFFECTS.register(modEventBus);
        ENTITIES.register(modEventBus);
        modContainer.registerConfig(net.neoforged.fml.config.ModConfig.Type.COMMON, Config.COMMON_SPEC);
        modContainer.registerConfig(net.neoforged.fml.config.ModConfig.Type.CLIENT, Config.CLIENT_SPEC);
        DATA_COMPONENTS.register(modEventBus);
        ATTACHMENTS.register(modEventBus);
        PARTICLE_TYPES.register(modEventBus);

        modEventBus.addListener(this::commonSetup);
        modEventBus.addListener(DiceGameMod::registerPayloads);

        // §128：所有可调经济数值（价格/刷新/屏蔽/掉率/转账手续费）都从
        // config/dice_game/economy.json 读，改文件即可调整，不需要重编译
        com.besson.dice_game.config.Economy.load();
        // §135：技能卡的等级加成 / 冷却 / 地块概率都从
        // config/dice_game/skills.json 读，改文件即可调整
        com.besson.dice_game.config.Skills.load();

        // A11：模组联动骨架。必须在 RegisterEvent 派发前完成条件内容登记，
        // 所以放在构造器内而不是 FMLCommonSetupEvent。
        com.besson.dice_game.compat.CompatManager.register();

        LOGGER.info("[骰子游戏] 模组已加载（Minecraft 1.21.1 / NeoForge）");
    }


    /**
     * 网络包注册：实现体已整体搬到 {@code net.ModPayloads}，
     * 主类只留一行入口，避免这个类继续膨胀。
     */
    private static void registerPayloads(
            net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent event) {
        com.besson.dice_game.net.ModPayloads.register(event);
    }

    private void commonSetup(final FMLCommonSetupEvent event) {
        // A11：联动目标的通用初始化（事件监听注册等）。构造期已由 CompatManager.register()
        // 完成条件内容登记；这里补「需要事件总线的东西」。
        event.enqueueWork(com.besson.dice_game.compat.CompatManager::commonSetup);
        LOGGER.info("[骰子游戏] 通用初始化完成（卡牌共 {} 张）",
                com.besson.dice_game.card.CardDefs.ALL.size());
    }
}
