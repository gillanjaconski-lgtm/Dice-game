package com.besson.dice_game.client.chip;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.component.ChargedProjectiles;

/**
 * 46 枚非方块筹码的零复制原版视觉映射表（仅客户端）。
 *
 * <p>全部图标均直接调用原版 {@link ItemStack}、原版独立 {@link ModelResourceLocation}
 * 或原版状态效果图集，不向模组内复制任何原版贴图/模型，天然兼容玩家材质包。</p>
 */
public final class ChipVisualSpecs {

    /** 原版独立模型：拉满箭矢的弓（无限弓） */
    public static final ModelResourceLocation MODEL_BOW_PULLING_2 =
            ModelResourceLocation.standalone(ResourceLocation.withDefaultNamespace("item/bow_pulling_2"));

    /** 原版独立模型：朝上的投掷器（物资投掷器） */
    public static final ModelResourceLocation MODEL_DROPPER_VERTICAL =
            ModelResourceLocation.standalone(ResourceLocation.withDefaultNamespace("block/dropper_vertical"));

    /** 五行动态底盘独立模型（供已附加五行词条的 5 大体系筹码替换底盘） */
    public static final ModelResourceLocation MODEL_WUXING_FIRE = wuxingModel("fire");
    public static final ModelResourceLocation MODEL_WUXING_WATER = wuxingModel("water");
    public static final ModelResourceLocation MODEL_WUXING_METAL = wuxingModel("metal");
    public static final ModelResourceLocation MODEL_WUXING_WOOD = wuxingModel("wood");
    public static final ModelResourceLocation MODEL_WUXING_EARTH = wuxingModel("earth");

    /** 方块系自定义图标 quad 统一缩放（与原静态模型 2.297143..13.702857 / 16 严格一致） */
    public static final float SCALE_CUSTOM_ICON = 11.405714F / 16.0F;

    private static ModelResourceLocation wuxingModel(String element) {
        return ModelResourceLocation.standalone(
                ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "item/chip_base_wuxing_" + element));
    }

    @Nullable
    public static ModelResourceLocation wuxingBaseModel(@Nullable String elementKey) {
        if (elementKey == null) {
            return null;
        }
        return switch (elementKey) {
            case "fire" -> MODEL_WUXING_FIRE;
            case "water" -> MODEL_WUXING_WATER;
            case "metal" -> MODEL_WUXING_METAL;
            case "wood" -> MODEL_WUXING_WOOD;
            case "earth" -> MODEL_WUXING_EARTH;
            default -> null;
        };
    }

    /** 2D 图标按友情蛋糕外角不超触边新底盘最外黑描边内侧标准统一缩放（12.8 / 16；r_cake@0.80 = 7.155 <= 7.160，完整保留最外黑描边且不超框边） */
    public static final float SCALE_2D = 12.8F / 16.0F;

    /** 标准 3D 方块物品在 GUI 等轴测下的统一缩放（与触边底盘 8/7 同源缩比） */
    public static final float SCALE_BLOCK_3D = 0.80F;

    public enum Kind {
        /** 普通 / 动态 / 染色 / 可控附魔光 2D 原版物品 */
        ITEM_2D,
        /** 原版独立 2D 模型（如 bow_pulling_2）+ 自定义物品栈（含附魔光） */
        STANDALONE_2D,
        /** 原版 3D 方块物品 / 箱子（需 3D 光照与双面防穿模浮雕） */
        BLOCK_3D,
        /** 原版独立 3D 方块模型（如 block/dropper_vertical） */
        STANDALONE_BLOCK_3D,
        /** 原版 3D 盾牌（BEWLR，平光，双面防穿模浮雕） */
        SHIELD_3D,
        /** 三个竖向堆叠的原版泥土方块（3D 光照与双面防穿模浮雕） */
        THREE_DIRT,
        /** 原版状态效果「村庄英雄」图标（直接取 MobEffectTextureManager 图集） */
        HERO_EFFECT,
        /** 模组自定义图标筹码（方块系 7 枚 + Create 联动 2 枚）：无五行时用原静态模型，附加五行时切换动态底盘并叠加自定义图标 */
        CUSTOM_ICON
    }

    public static final class Spec {
        private final Kind kind;
        private final Supplier<ItemStack> stackFactory;
        @Nullable
        private final ModelResourceLocation standaloneModel;
        @Nullable
        private final ResourceLocation customIconSprite;
        private final float scaleXY;
        private final float yOffset;
        private final boolean dynamic;
        private final boolean uses3DLight;
        @Nullable
        private ItemStack cachedStack;

        private Spec(Kind kind, Supplier<ItemStack> stackFactory,
                     @Nullable ModelResourceLocation standaloneModel,
                     float scaleXY, float yOffset, boolean dynamic, boolean uses3DLight) {
            this(kind, stackFactory, standaloneModel, null, scaleXY, yOffset, dynamic, uses3DLight);
        }

        private Spec(Kind kind, Supplier<ItemStack> stackFactory,
                     @Nullable ModelResourceLocation standaloneModel,
                     @Nullable ResourceLocation customIconSprite,
                     float scaleXY, float yOffset, boolean dynamic, boolean uses3DLight) {
            this.kind = kind;
            this.stackFactory = stackFactory;
            this.standaloneModel = standaloneModel;
            this.customIconSprite = customIconSprite;
            this.scaleXY = scaleXY;
            this.yOffset = yOffset;
            this.dynamic = dynamic;
            this.uses3DLight = uses3DLight;
        }

        public Kind kind() {
            return kind;
        }

        @Nullable
        public ModelResourceLocation standaloneModel() {
            return standaloneModel;
        }

        @Nullable
        public ResourceLocation customIconSprite() {
            return customIconSprite;
        }

        public float scaleXY() {
            return scaleXY;
        }

        public float yOffset() {
            return yOffset;
        }

        public boolean dynamic() {
            return dynamic;
        }

        public boolean uses3DLight() {
            return uses3DLight;
        }

        /** 懒加载并复用只读原版物品栈，避免类加载期过早访问数据组件。 */
        public ItemStack stack() {
            if (cachedStack == null) {
                cachedStack = stackFactory.get();
            }
            return cachedStack;
        }

        void clearCache() {
            cachedStack = null;
        }
    }

    private static final Map<String, Spec> SPECS = buildSpecs();

    private ChipVisualSpecs() {
    }

    public static boolean hasSpec(String chipId) {
        return SPECS.containsKey(chipId);
    }

    @Nullable
    public static Spec get(String chipId) {
        return SPECS.get(chipId);
    }

    public static Set<String> allIds() {
        return Collections.unmodifiableSet(SPECS.keySet());
    }

    public static void clearStackCaches() {
        for (Spec spec : SPECS.values()) {
            spec.clearCache();
        }
    }

    private static Map<String, Spec> buildSpecs() {
        Map<String, Spec> m = new LinkedHashMap<>(64);

        // ---- 疗愈（9）----
        m.put("heal_bandage", item2d(Items.CARROT));
        m.put("heal_medkit", item2d(Items.GOLDEN_CARROT));
        m.put("heal_stance", shield3d());
        m.put("heal_soup", item2d(Items.CAMPFIRE));
        m.put("heal_capsule", item2d(Items.CHORUS_FRUIT));
        m.put("heal_candy", item2d(Items.GLOW_BERRIES));
        m.put("heal_handshake", item2d(Items.CAKE));
        m.put("heal_tonic_ten", item2d(Items.ENCHANTED_GOLDEN_APPLE));
        m.put("heal_tonic_nine", item2d(Items.GOLDEN_APPLE));

        // ---- 标记（7）----
        m.put("mark_sight", item2d(() -> PotionContents.createItemStack(Items.TIPPED_ARROW, Potions.HEALING), false));
        m.put("mark_danger", item2d(Items.BELL));
        m.put("mark_laser", item2d(() -> new ItemStack(Items.COMPASS), true));
        m.put("mark_sniper", item2d(() -> {
            ItemStack st = new ItemStack(Items.CROSSBOW);
            st.set(DataComponents.CHARGED_PROJECTILES, ChargedProjectiles.of(new ItemStack(Items.ARROW)));
            return st;
        }, false));
        m.put("mark_knife", item2d(() -> {
            ItemStack st = new ItemStack(Items.ENCHANTED_BOOK);
            st.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, false);
            return st;
        }, false));
        m.put("mark_blade", item2d(() -> {
            ItemStack st = new ItemStack(Items.ENCHANTED_BOOK);
            st.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            return st;
        }, false));
        m.put("mark_bullet", new Spec(Kind.STANDALONE_2D, () -> {
            ItemStack st = new ItemStack(Items.BOW);
            st.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            return st;
        }, MODEL_BOW_PULLING_2, SCALE_2D, 0.0F, false, false));

        // ---- 通用（14）----
        m.put("gen_knuckle2", item2d(Items.WOODEN_SWORD));
        m.put("gen_knuckle3", item2d(Items.IRON_SWORD));
        m.put("gen_knuckle4", item2d(Items.DIAMOND_SWORD));
        m.put("gen_mouthguard", block3d(Items.OAK_TRAPDOOR, 0.83F, 0.112F));
        m.put("gen_radio", new Spec(Kind.STANDALONE_BLOCK_3D, () -> new ItemStack(Items.DROPPER),
                MODEL_DROPPER_VERTICAL, SCALE_BLOCK_3D, 0.0F, false, true));
        m.put("gen_tome", item2d(Items.WRITABLE_BOOK));
        m.put("gen_recycle", block3d(Items.COMPOSTER, SCALE_BLOCK_3D, 0.0F));
        m.put("gen_belt", block3d(Items.CHEST, SCALE_BLOCK_3D, 0.0F));
        m.put("gen_hourglass", item2d(() -> new ItemStack(Items.CLOCK), true));
        m.put("gen_vip", item2d(Items.EMERALD));
        m.put("gen_wingman", block3d(Items.DISPENSER, SCALE_BLOCK_3D, 0.0F));
        m.put("gen_pierce", item2d(() -> {
            ItemStack st = new ItemStack(Items.CROSSBOW);
            st.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            return st;
        }, false));
        m.put("gen_adrenaline", new Spec(Kind.THREE_DIRT, () -> new ItemStack(Items.DIRT),
                null, 0.242F, 0.0F, false, true));
        m.put("gen_muzzle", item2d(Items.ARROW));

        // ---- 赏金（9）----
        m.put("bounty_mask_hero", item2d(Items.GOLDEN_SWORD));
        m.put("bounty_mask_raid", item2d(Items.GOLDEN_HELMET));
        m.put("bounty_coin_bag", item2d(Items.GOLDEN_AXE));
        m.put("bounty_terminal", new Spec(Kind.HERO_EFFECT, () -> ItemStack.EMPTY,
                null, SCALE_2D, 0.0F, false, false));
        m.put("bounty_treadmill", block3d(Items.LIGHT_WEIGHTED_PRESSURE_PLATE, 0.83F, 0.138F));
        m.put("bounty_wanted", item2d(Items.SPECTRAL_ARROW));
        m.put("bounty_small", item2d(Items.GOLD_NUGGET));
        m.put("bounty_big", item2d(Items.GOLD_INGOT));
        m.put("bounty_gold_block", block3d(Items.GOLD_BLOCK, SCALE_BLOCK_3D, 0.0F));

        // ---- 充能（7）----
        m.put("tech_generator", block3d(Items.DAYLIGHT_DETECTOR, 0.82F, 0.069F));
        m.put("tech_crank", item2d(Items.REDSTONE_TORCH));
        m.put("tech_wheel", item2d(Items.POWERED_RAIL));
        m.put("tech_baton", block3d(Items.TNT, SCALE_BLOCK_3D, 0.0F));
        m.put("tech_tesla", item2d(Items.ARMOR_STAND));
        m.put("tech_surge", block3d(Items.OBSERVER, SCALE_BLOCK_3D, 0.0F));
        m.put("tech_battery", item2d(Items.REPEATER));

        // ---- 方块（7）+ Create 联动方块系（2）：附加水属性五行词条时切为动态水底盘并叠加各自自定义图标 ----
        m.put("block_furnace", customIcon("block_furnace"));
        m.put("block_shoes", customIcon("block_shoes"));
        m.put("block_elytra", customIcon("block_elytra"));
        m.put("block_totem", customIcon("block_totem"));
        m.put("block_undying", customIcon("block_undying"));
        m.put("block_bench", customIcon("block_bench"));
        m.put("block_tool", customIcon("block_tool"));
        m.put("create_crank", customIcon("create_crank"));
        m.put("create_maid", customIcon("create_maid"));

        return Collections.unmodifiableMap(m);
    }

    private static Spec customIcon(String iconName) {
        return new Spec(
                Kind.CUSTOM_ICON,
                () -> ItemStack.EMPTY,
                null,
                ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "item/chip/icon/" + iconName),
                SCALE_CUSTOM_ICON,
                0.0F,
                false,
                false);
    }

    private static Spec item2d(Item item) {
        return item2d(() -> new ItemStack(item), false);
    }

    private static Spec item2d(Supplier<ItemStack> factory, boolean dynamic) {
        return new Spec(Kind.ITEM_2D, factory, null, SCALE_2D, 0.0F, dynamic, false);
    }

    private static Spec block3d(Item item, float scaleXY, float yOffset) {
        return new Spec(Kind.BLOCK_3D, () -> new ItemStack(item), null, scaleXY, yOffset, false, true);
    }

    private static Spec shield3d() {
        // 原版 shield.json 的 display.gui 已内置旋转与偏移，按统一缩比微调确保不超筹码外圆。
        return new Spec(Kind.SHIELD_3D, () -> new ItemStack(Items.SHIELD), null, 0.83F, -0.017F, false, false);
    }
}
