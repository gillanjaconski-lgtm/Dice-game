package com.besson.dice_game.card;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

/**
 * 一张卡牌（战斗牌 / 效果牌）。
 *
 * <p>目前只有数据与提示，具体效果在战斗/使用逻辑里按 {@link CardDef} 解释。</p>
 */
public class CardItem extends Item {

    /** tooltip 折行宽度（像素）：原版 tooltip 不会自动换行，长描述必须自己切 */
    private static final int DESC_WRAP_PX = 200;

    private final CardDef def;

    public CardItem(CardDef def, Properties properties) {
        super(properties);
        this.def = def;
    }

    public CardDef def() {
        return def;
    }

    /**
     * 右键使用：交给 {@link EffectCards} 结算。
     *
     * <p>战斗牌在星斗场里由界面打出去，不吃这条路径，所以这里只处理效果牌、只在服务端结算。</p>
     */
    @Override
    public net.minecraft.world.InteractionResultHolder<ItemStack> use(
            net.minecraft.world.level.Level level, net.minecraft.world.entity.player.Player player,
            net.minecraft.world.InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!def.isEffect() || !(player instanceof net.minecraft.server.level.ServerPlayer sp)) {
            return net.minecraft.world.InteractionResultHolder.pass(stack);
        }
        EffectCards.use(sp, stack);
        return net.minecraft.world.InteractionResultHolder.success(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        // P1：CardKind 是类不是 enum，switch 不再成立，改按语义判定 + if 链。
        // 分支顺序与旧 switch 一致（ATTACK → DEFENSE → EFFECT → default）。
        if (def.isAttack()) {
            tooltip.add(Component.translatable("card.dice_game.type.attack").withStyle(ChatFormatting.RED));
            int cost = com.besson.dice_game.data.RoleBonuses.battleCardCost(null, def);
            var costLine = Component.translatable("card.dice_game.hint.cost", cost);
            tooltip.add(cost < def.cost() ? costLine.withStyle(ChatFormatting.GREEN) : costLine);
            tooltip.add(Component.translatable("card.dice_game.hint.attack", bonus()));
        } else if (def.isDefense()) {
            tooltip.add(Component.translatable("card.dice_game.type.defense").withStyle(ChatFormatting.AQUA));
            int cost = com.besson.dice_game.data.RoleBonuses.battleCardCost(null, def);
            var costLine = Component.translatable("card.dice_game.hint.cost", cost);
            tooltip.add(cost < def.cost() ? costLine.withStyle(ChatFormatting.GREEN) : costLine);
            tooltip.add(Component.translatable("card.dice_game.hint.defense", bonus()));
        } else if (def.isEffect()) {
            tooltip.add(Component.translatable("card.dice_game.type.effect").withStyle(ChatFormatting.LIGHT_PURPLE));
            // 「公共冷却」提示行已按用户要求清空（lang 值为 ""），无条件 add 会在 tooltip 里留一行空白，
            // 故不再添加（需要恢复时改回 translatable("card.dice_game.hint.shared_cd")）。
            // B3：效果描述（lang: card.dice_game.<id>.desc），放在数值/类型之后
            appendDesc(tooltip);
        } else {
            // UNKNOWN 与附属模组自定义类型（如「陷阱牌」）都落这里：
            // 未知类型的数值语义由附属自己决定，主模组只显示类型名 + 通用数值。
            tooltip.add(Component.translatable("card.dice_game.hint.undefined").withStyle(ChatFormatting.DARK_GRAY));
            tooltip.add(Component.translatable("card.dice_game.hint.kind", def.type().name()));
            if (def.min() != 0 || def.max() != 0) {
                tooltip.add(Component.translatable("card.dice_game.hint.value", bonus()));
            }
            appendDesc(tooltip);
        }
        // P1-A：id 是完整命名空间串（"dice_game:charge"），旧写法
        // "charge".equals(id) 永远为 false。改用 isBuiltin(path)：既修正比较，
        // 又避免附属的 mymod:charge 吃到内置「蓄力」的文案。
        if (def.isBuiltin("charge")) {
            tooltip.add(Component.translatable("card.dice_game.hint.charge"));
        } else if (def.isBuiltin("blast")) {
            tooltip.add(Component.translatable("card.dice_game.hint.blast"));
        } else if (def.isBuiltin("shadow_kill")) {
            tooltip.add(Component.translatable("card.dice_game.hint.shadow_kill"));
        } else if (def.isBuiltin("dodge_counter")) {
            tooltip.add(Component.translatable("card.dice_game.hint.dodge_counter"));
        }
        // 词条与词条槽提示（蓝/紫/金彩色）
        com.besson.dice_game.affix.AffixComponent affix = com.besson.dice_game.affix.AffixComponent.of(stack);
        if (!affix.isEmpty() || affix.maxSlots() > com.besson.dice_game.affix.AffixComponent.DEFAULT_MAX_SLOTS) {
            tooltip.addAll(affix.buildTooltipLines());
        }
    }

    /**
     * 把效果描述按灰度折行塞进 tooltip。
     *
     * <p>缺 lang 时 {@link CardDef#desc()} 返回空串，这里什么也不加——避免像 B3 之前那样
     * 直接把 {@code card.dice_game.xxx.desc} 这种原始 key 露给玩家。</p>
     *
     * <p>折行要用客户端的 {@code font.split}，所以整段包在 dist 判断里：
     * 专用服务器上 {@code appendHoverText} 理论上也可能被调用，不能无条件碰客户端类。</p>
     */
    private void appendDesc(List<Component> tooltip) {
        String desc = def.desc();
        if (desc.isEmpty()) {
            return;
        }
        if (net.neoforged.fml.loading.FMLEnvironment.dist != net.neoforged.api.distmarker.Dist.CLIENT) {
            tooltip.add(Component.literal(desc).withStyle(ChatFormatting.GRAY));
            return;
        }
        ClientTooltipHelper.appendWrappedDesc(tooltip, desc, DESC_WRAP_PX);
    }

    /** 仅在客户端加载的 tooltip 折行桥接，避免专用服务器字节码校验直接引用 Minecraft 客户端类。 */
    private static final class ClientTooltipHelper {
        private ClientTooltipHelper() {
        }

        static void appendWrappedDesc(List<Component> tooltip, String desc, int wrapPx) {
            for (var line : net.minecraft.client.Minecraft.getInstance().font
                    .split(Component.literal(desc), wrapPx)) {
                tooltip.add(Component.literal(plain(line)).withStyle(ChatFormatting.GRAY));
            }
        }

        /** {@code FormattedCharSequence} → 纯文本（tooltip 要的是 {@link Component}，这里只取字符）。 */
        private static String plain(net.minecraft.util.FormattedCharSequence seq) {
            StringBuilder sb = new StringBuilder();
            seq.accept((index, style, codePoint) -> {
                sb.appendCodePoint(codePoint);
                return true;
            });
            return sb.toString();
        }
    }

    private String bonus() {
        if (def.min() == def.max()) {
            return "+" + def.min();
        }
        return def.min() + " ~ " + def.max();
    }
}
