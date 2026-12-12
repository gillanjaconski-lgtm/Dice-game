package com.besson.dice_game.card;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.affix.AffixComponent;
import com.besson.dice_game.affix.AffixDef;
import com.besson.dice_game.affix.AffixEntry;
import com.besson.dice_game.affix.AffixRegistry;
import com.besson.dice_game.affix.AffixSnapshot;
import com.besson.dice_game.affix.WuxingRules;
import com.besson.dice_game.card.effect.CardEffect;
import com.besson.dice_game.card.effect.CardEffects;
import com.besson.dice_game.chip.ChipDef;
import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.chip.ChipSystem;
import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;
import com.besson.dice_game.combat.ArenaDamage;
import com.besson.dice_game.combat.TargetRule;
import com.besson.dice_game.combat.TargetScopes;
import com.besson.dice_game.combat.TargetSessions;
import com.besson.dice_game.data.Coins;
import com.besson.dice_game.data.RoleEquip;
import com.besson.dice_game.data.RoleSeals;
import com.besson.dice_game.tile.TileEffect;

/**
 * 效果牌（{@link CardDef#isEffect()}）的右键结算。
 *
 * <p>规则依据 {@code 素材\计划文本\企划.txt} 的「效果牌」一节（10-31 版）。</p>
 *
 * <p><b>冷却</b>：走原版物品冷却（{@code ItemCooldowns}，和末影珍珠/紫颂果同一套），
 * 好处是物品栏格子自带原版的「冷却扫描」动画，客户端不需要自己画。原版冷却是按物品算的，
 * 而企划要求「所有效果牌共用 60 秒」，所以使用一次会给**所有**效果牌一起挂冷却。</p>
 *
 * <p><b>使用动画</b>：不再借用不死图腾的举牌动画（实体事件 35，模型是图腾、时长固定），
 * 改成「把用掉的那张牌本身当粒子模型 + 播自己的使用音效」，时长取决​​于粒子寿命（约 0.5 秒）。</p>
 *
 * <p>只做服务端结算：{@link CardItem#use} 里已经判断过 {@code ServerPlayer}，
 * 客户端那边原版会自己走「使用」流程。</p>
 *
 * <p><b>选目标</b>：需要目标的牌一律走 {@link com.besson.dice_game.combat.TargetSessions}
 * 的服务端会话，玩家可以在两种分类（视线 / 平面）之间按设置切换；
 * 选完点确认才扣牌，取消或超时牌留着。</p>
 */
@net.neoforged.fml.common.EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class EffectCards {

    /** 所有效果牌共用冷却兜底值（正式 60 秒 = 1200 tick；实际取 Config.EFFECT_CARD_COOLDOWN_TICKS；测试期曾用 20t=1s） */
    public static final int SHARED_COOLDOWN_TICKS = 1200; // 正式值 60 * 20；测试期曾用 20
    /** 卡牌词条「使用次数无限」施加的独立冷却时长（180 秒 = 3600 tick）。 */
    public static final int INFINITE_USE_COOLDOWN_TICKS = 3600;
    /** 玩家 persistentData 前缀：记录带「使用次数无限」词条卡牌的独立冷却到期 gameTime。 */
    private static final String KEY_INF_CARD_CD_PREFIX = "dice_game_inf_card_cd_";

    /** 未显式指定范围的有限玩家牌使用 64 格基础半径。 */
    private static final double PLAYER_RANGE = 64.0;

    /*
     * 角色索引统一按 {@link com.besson.dice_game.data.RoleCards#id(int)} 的
     * 0 起算口径（索引 0 = role_01），与 RoleState.roleIndex 保持一致。
     */
    /** 「新人调查员」技能卡的 charId（role_19 → 索引 18）。层数存卡上，见 {@code RoleSeals.KEY_INVESTIGATOR} */
    private static final int CHAR_INVESTIGATOR = 18;
    /** 风水师（role_21 → 索引 20）：骰点 6 发「福」、骰点 1 发「祸」 */
    private static final int CHAR_FORTUNE_TELLER = 20;
    /** 麻烦侦探（role_28 → 索引 27）：手里的路障自动变强化拒止 */
    public static final int CHAR_ROUGHHOUSE = 27;

    private EffectCards() {
    }

    /**
     * 单次效果牌结算的线程局部上下文。
     *
     * <p>将原本分散在全局静态字段里的 {@code unsupported}、{@code clearCdAfterCommit}、
     * {@code pandaBeforeEffects} 以及 {@code CURRENT_CARD} 统一收拢到单次调用上下文里，
     * 并在所有同步入口与延迟选目标回调处配对 {@link #pushUseContext}/{@link #popUseContext}
     *（{@code try / finally} 复位），避免并发/异常时跨玩家串状态。</p>
     *
     * <p>{@code awaitingCommitCooldown} 同时解决 A14：在 {@code apply}/{@code onPick}
     *（尚未进入 {@link #commitUse} 的 {@link #startCooldown}）期间，如果筹码/技能（如自适应弹匣
     * {@code mark_magazine}、调查员潜能 {@code investigator_potential} 在 {@code S4E_POST} 中）
     * 调用了 {@link #clearCooldown(ServerPlayer)}，本上下文会记下 {@code clearCdAfterCommit = true}，
     * 等 {@link #commitUse} 挂完共用冷却后立即清掉，不再被 {@code startCooldown} 覆写。</p>
     */
    private static final class UseContext {
        final java.util.UUID playerId;
        final String cardId;
        AffixComponent cardAffix = AffixComponent.EMPTY;
        boolean unsupported;
        boolean clearCdAfterCommit;
        /** 是否为「效果牌自身重置冷却」（福 / 碳酸饮料 / 星愿之力）：commitUse 时须先占最高优先级闸门，避免 S2 筹码/重置印记误触发。 */
        boolean cardSelfResetCooldown;
        boolean awaitingCommitCooldown = true;
        java.util.Set<net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect>> pandaBeforeEffects;
        /** 本次效果牌通过 foodEat 记录的受食玩家与卡牌定义的饱食度恢复量（好吃熊猫被动用）。 */
        final java.util.Map<java.util.UUID, ServerPlayer> foodFedPlayers = new java.util.LinkedHashMap<>();
        final java.util.Map<java.util.UUID, Integer> foodFedNutrition = new java.util.LinkedHashMap<>();
        /** 选目标玩家牌（pickPlayer）的主目标与使用前饱食度快照（兼容未走 foodEat 的附属美食牌）。 */
        ServerPlayer pickedPlayerTarget;
        int targetFoodBefore = -1;

        /** 本次效果牌已发送目标同步动画与聊天栏私人播报的玩家 UUID（防单体入口与 AOE 回调重复触发）。 */
        final java.util.Set<java.util.UUID> notifiedTargets = new java.util.HashSet<>();

        UseContext(java.util.UUID playerId, String cardId) {
            this.playerId = playerId;
            this.cardId = cardId;
        }
    }

    /**
     * 记录当前效果牌结算期间通过 {@code PandaSkillAdapter.foodEat} 进食的玩家与卡牌定义的饱食度回复量。
     */
    public static void recordFoodUse(ServerPlayer target, int nutrition) {
        UseContext ctx = CURRENT_USE.get();
        if (ctx == null || target == null) {
            return;
        }
        java.util.UUID id = target.getUUID();
        ctx.foodFedPlayers.put(id, target);
        ctx.foodFedNutrition.merge(id, Math.max(0, nutrition), Integer::sum);
    }

    /** 当前线程正在结算的效果牌上下文（严格按 try/finally 入栈/出栈，防止残留与串号）。 */
    private static final ThreadLocal<UseContext> CURRENT_USE = new ThreadLocal<>();

    private static UseContext pushUseContext(ServerPlayer player, String cardId) {
        UseContext prev = CURRENT_USE.get();
        CURRENT_USE.set(new UseContext(player == null ? null : player.getUUID(), cardId));
        return prev;
    }

    private static void popUseContext(UseContext prev) {
        if (prev == null) {
            CURRENT_USE.remove();
        } else {
            CURRENT_USE.set(prev);
        }
    }

    private static boolean matchesCard(ItemStack stack, String cardId) {
        return stack != null && !stack.isEmpty()
                && stack.getItem() instanceof CardItem ci
                && cardId.equals(ci.def().id());
    }

    /**
     * 在玩家当前主手 / 副手 / 背包里查找一张匹配 {@code cardId} 的效果牌（不消耗）。
     *
     * <p>优先核验原 {@code preferred} 引用是否仍真实位于玩家自己身上（防止玩家打开选择器后把牌
     * 丢地上或放箱子），若槽位变动则按「主手 → 副手 → 背包」兜底查找。</p>
     */
    private static ItemStack locateCard(ServerPlayer player, ItemStack preferred, String cardId) {
        if (player == null || cardId == null || cardId.isEmpty()) {
            return null;
        }
        var inv = player.getInventory();
        if (preferred != null && !preferred.isEmpty() && matchesCard(preferred, cardId)) {
            if (player.getMainHandItem() == preferred) {
                return preferred;
            }
            if (player.getOffhandItem() == preferred) {
                return preferred;
            }
            for (int i = 0; i < inv.items.size(); i++) {
                if (inv.items.get(i) == preferred) {
                    return preferred;
                }
            }
        }
        ItemStack main = player.getMainHandItem();
        if (matchesCard(main, cardId)) {
            return main;
        }
        ItemStack off = player.getOffhandItem();
        if (matchesCard(off, cardId)) {
            return off;
        }
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack st = inv.items.get(i);
            if (matchesCard(st, cardId)) {
                return st;
            }
        }
        return null;
    }

    /**
     * 在延迟选目标回调中安全校验并扣除 1 张匹配 {@code cardId} 的效果牌。
     *
     * <p>堵死「右键开选择器 → 丢牌/存箱 → 点确认」零消耗白嫖：必须在效果执行前从玩家当前真实持有的
     * 槽位扣除 1 张；找不到则拒绝生效并返回 {@link ItemStack#EMPTY}。</p>
     */
    private static ItemStack consumeCard(ServerPlayer player, ItemStack preferred, String cardId) {
        ItemStack found = locateCard(player, preferred, cardId);
        if (found == null) {
            return ItemStack.EMPTY;
        }
        ItemStack snapshot = found.copyWithCount(1);
        if (!player.getAbilities().instabuild) {
            AffixComponent comp = AffixComponent.of(found);
            if (hasCardAffix(comp, "card_infinite_use")) {
                // 使用次数无限：不扣减卡牌数量，由 commitUse 施加 180s 独立冷却
            } else if (hasCardAffix(comp, "card_next_no_consume")) {
                // 下次使用不消耗：保留卡牌并移除该条一次性词条
                stripNextNoConsume(player, found);
            } else {
                found.shrink(1);
                player.getInventory().setChanged();
            }
        }
        return snapshot;
    }

    /**
     * 右键使用一张效果牌。
     *
     * @return true = 消耗了这张牌
     */
    public static boolean use(ServerPlayer player, ItemStack stack) {
        if (!(stack.getItem() instanceof CardItem card)) {
            return false;
        }
        CardDef def = card.def();
        if (!def.isEffect()) {
            // 战斗牌只能进星斗场里打，这里不消耗
            return false;
        }
        // 冷却中（含无限使用 180s 独立冷却）：静默返回
        if (isCardOnCooldown(player, stack, stack.getItem(), def.id())) {
            return false;
        }
        Defer defer = new Defer();
        UseContext prev = pushUseContext(player, def.id());
        try {
            UseContext ctx = CURRENT_USE.get();
            ctx.cardAffix = sanitizeCopiedCardAffix(AffixComponent.of(stack));
            // 潜能②：immediate 牌在 apply 前采集所有效果基准（含负面；选目标牌在 onPick 前采集，见 pickPlayer/pickEntity）
            ctx.pandaBeforeEffects = com.besson.dice_game.data.role.PandaSkillAdapter
                    .snapshotEffects(player, def.id());
            if (CardCategory.of(def.id()) == CardCategory.FOOD) {
                ctx.targetFoodBefore = player.getFoodData().getFoodLevel();
            }
            if (!apply(player, def.id(), stack, defer)) {
                // 只有「switch 里根本没有这张牌」才算未实装；
                // 「没瞄准目标」这类失败已经由 apply 自己回过提示，不能再盖一条
                if (ctx.unsupported) {
                    player.displayClientMessage(
                            Component.literal(com.besson.dice_game.data.Lang.t("text.dice_game.effectcards.3")), true);
                }
                return false;
            }
            if (defer.value) {
                // 需要选目标：牌先留着，等玩家在界面里点确认才算真正使用
                return true;
            }
            commitUse(player, stack, false);
            return true;
        } finally {
            popUseContext(prev);
        }
    }

    /**
     * 真正结算一张效果牌：扣牌 → 挂共用冷却 → 动画。
     *
     * <p>需要选目标的牌会在选中目标后先通过 {@link #consumeCard} 校验并扣牌，再以
     * {@code alreadyConsumed = true} 调用这里；取消或超时则不调用，牌不扣、不进冷却。</p>
     */
    private static void commitUse(ServerPlayer player, ItemStack stack, boolean alreadyConsumed) {
        UseContext ctx = CURRENT_USE.get();
        if (ctx != null) {
            ctx.awaitingCommitCooldown = false;
        }
        ItemStack fxStack = stack.copy();
        AffixComponent cardAffix = AffixComponent.of(fxStack);
        String usedCardId = cardIdOf(fxStack);
        if (usedCardId.isEmpty() && ctx != null && ctx.cardId != null) {
            usedCardId = ctx.cardId;
        }
        boolean infiniteUse = hasCardAffix(cardAffix, "card_infinite_use");
        boolean nextNoConsume = !infiniteUse && hasCardAffix(cardAffix, "card_next_no_consume");
        startCooldown(player, cardAffix);
        if (infiniteUse && !usedCardId.isEmpty()) {
            startInfiniteUseCooldown(player, usedCardId, fxStack.getItem());
        }
        if (!alreadyConsumed && !player.getAbilities().instabuild) {
            if (infiniteUse) {
                // 使用次数无限：不扣减卡牌数量
            } else if (nextNoConsume) {
                stripNextNoConsume(player, stack);
            } else {
                stack.shrink(1);
                player.getInventory().setChanged();
            }
        }
        playUseFx(player, fxStack, usedCardId);
        // §69：自己也要看到那次“不死图腾”式动画（用的是这张牌）
        syncUseFx(player, usedCardId);
        // 卡牌词条「立刻清除效果牌冷却」：复用最高优先级重置闸门，避免误烧筹码冷却或潮涌重置印记
        if (hasCardAffix(cardAffix, "card_clear_effect_cd")) {
            if (ctx != null) {
                requestClearCooldownAfterCommit();
            } else {
                com.besson.dice_game.chip.ChipHooks.occupyResetGate(player);
                clearCooldown(player);
            }
        }
        if (ctx != null && ctx.clearCdAfterCommit) {
            ctx.clearCdAfterCommit = false;
            if (ctx.cardSelfResetCooldown) {
                ctx.cardSelfResetCooldown = false;
                // 效果牌自身重置冷却优先级最高（Integer.MAX_VALUE），必须在 dispatchCard（美糖/狙击/腰带）
                // 与末尾潮涌引擎/合成器重置印记结算之前占住闸门，避免白扣饱食、白起筹码冷却或误烧印记。
                com.besson.dice_game.chip.ChipHooks.occupyResetGate(player);
            }
            clearCooldown(player);
        }
        AffixComponent sanitizedAffix = sanitizeCopiedCardAffix(cardAffix);
        // §B1 筹码 S2：用牌类能力（美味糖果 +疗愈、回收利用攒金币、用时/张数类效果、古老典籍保留词条）
        com.besson.dice_game.chip.ability.ChipEngine.dispatchCard(player, usedCardId, sanitizedAffix);
        // role_03 忍者被动：每使用 3 次效果牌返还最后使用的效果牌（保留清洗后的原卡词条，满 3 次时连带潜能效果）。
        com.besson.dice_game.data.role.NinjaSkillAdapter.onEffectCardUsed(player, usedCardId, sanitizedAffix);
        // role_08 好吃熊猫被动重做：
        //   · 其他玩家对熊猫使用美食牌 → 仅熊猫获得 1 层反击；
        //   · 熊猫自己对自己使用美食牌 → 获得 1 层反击 + 治疗周围 6 米内玩家 2 生命；若饱食度恢复 >= 8，生命上限 +1；
        //   · 熊猫对他人使用单目标美食牌 → 不触发熊猫自身被动；潜能突破增益扩散照常。
        java.util.Set<net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect>> beforeEffects =
                ctx == null ? null : ctx.pandaBeforeEffects;
        java.util.Map<ServerPlayer, Integer> fedTargets = new java.util.LinkedHashMap<>();
        if (ctx != null) {
            ctx.pandaBeforeEffects = null;   // 用掉即消费，避免残留到下一张牌
            if (!ctx.foodFedPlayers.isEmpty()) {
                for (var entry : ctx.foodFedPlayers.entrySet()) {
                    fedTargets.put(entry.getValue(), ctx.foodFedNutrition.getOrDefault(entry.getKey(), 0));
                }
            } else if (CardCategory.of(usedCardId) == CardCategory.FOOD) {
                // 兜底未调用 PandaSkillAdapter.foodEat 的附属美食牌：按主目标或施法者的实际饱食度差值估算
                ServerPlayer fallbackTarget = ctx.pickedPlayerTarget != null ? ctx.pickedPlayerTarget : player;
                int delta = ctx.targetFoodBefore >= 0
                        ? Math.max(0, fallbackTarget.getFoodData().getFoodLevel() - ctx.targetFoodBefore)
                        : 0;
                fedTargets.put(fallbackTarget, delta);
            }
        }
        com.besson.dice_game.data.role.PandaSkillAdapter.onCardUsed(player, usedCardId, beforeEffects, fedTargets);
        // role_30 锦鲤被动：每次<b>真的使用</b>「酒」→ 龙鳞 +1（上限 4）。
        // 接在 commitUse（唯一的「牌真的被用掉」汇合点）而不是 wine 的 CardEffect.apply / giveCard，
        // 这样「获得牌」（giveCard）不加，只有「用掉牌」才加，与文案「每次使用『酒』」严格一致。
        // isKoi 内部判「当前装备的是不是 role_30」；非锦鲤/非酒时 RoleSeals.add 不做任何事。
        if (com.besson.dice_game.card.CardDefs.NS.concat("wine").equals(usedCardId)
                && com.besson.dice_game.data.RoleSeals.isKoi(player)) {
            com.besson.dice_game.data.RoleSeals.add(player,
                    com.besson.dice_game.data.RoleSeals.KEY_KOI, 1,
                    com.besson.dice_game.data.RoleSeals.KOI_MAX);
            com.besson.dice_game.chip.layer.ChipLayerSync.push(player);
        }
        // 潮涌引擎印记（用户 2026-11-17 改版）：开启主动技能时攒下的 1 层「重置」印记，
        // 在<b>下一次</b>用掉效果牌之后消耗，立刻重置效果牌冷却。
        //
        // 【位置：必须放在 startCooldown 之后】
        //   commitUse 开头（:134）才挂共用冷却。若把这段放到 apply 里或 commitUse 之前，
        //   刚清掉的冷却会立刻被 startCooldown 重新挂上，等于没重置。
        //
        // 【位置：放在忍者被动 onEffectCardUsed 之后】
        //   理由有三，都指向「潮涌引擎放最末」：
        //     · 忍者被动是「用牌次数」的结算（满 3 次返还一张牌，可能连带潜能清技能冷却），
        //       语义上属于「这次使用的记账」，应当在所有记账做完、状态稳定之后再动冷却；
        //     · 忍者的返还走 EffectCards.giveCard → TileEffects.give → 派发筹码 S2
        //       「获得新卡牌」，万一将来那条链上有任何一步重新挂了冷却，潮涌引擎排在它
        //       后面才能把结果清干净（反过来则会被盖住）；
        //     · 潮涌引擎的印记是「玩家主动攒下来的一次性资源」，消耗它必须是本 tick 冷却
        //       状态的最终结论 —— 放在最末，commitUse 里就没有任何后续代码能覆盖它。
        //   两者互不依赖（忍者读技能卡印记、潮涌读玩家身上的筹码印记），谁先谁后
        //   不会算错，这里选「忍者先、潮涌后」纯粹是为了让冷却清除成为最后一步。
        //
        // 【★ 2026-12-03：改为走 ChipHooks 的重置闸门（原先绕过闸门，导致印记被白烧）】
        //
        //   原实现（:318-329 那段旧注释）直接调 clearCooldown，理由是「印记一旦消耗就必须清干净，
        //   不能被同 tick 的狙击枪/弹匣按优先级拦掉」。这个理由只对了一半，真实的 bug 出在
        //   <b>消耗与收益的顺序</b>上：同一次用牌里 S2 筹码（{@code ChipAbilities#registerPhaseS2CardUse}，
        //   顺序按优先级降序 美糖6 → 狙击5 → 腰带4）先跑、潮涌引擎排在 commitUse 最末。于是出现
        //   两种「印记白吃」：
        //
        //     · 更高优先级的筹码（如美糖，饱食满时）先拿下闸门清掉冷却 → 潮涌引擎随后把冷却
        //       再清一次（空集合，无收益），却仍消耗 1 层印记；
        //     · 冷却本来就已经归零（命运的指引 / 福牌 clearCdAfterCommit、或上一个筹码刚清完）
        //       → 潮涌引擎清一次空集合，同样白烧印记。
        //
        //   用户口径（2026-12-03）：<b>严格遵循已有的冷却触发优先级</b>——
        //     ① 更高优先级的冷却类筹码已经清过 / 冷却本来就归零 → <b>不消耗</b>潮涌印记；
        //     ② 反过来，印记（同优先级里的「其他 = 1」）先拿下并清零冷却 → 后续筹码的
        //        {@code canTakeReset} 会 peek 到闸门已被占而放弃，不会重复触发。
        //
        //   实现分两步，全部复用现成机制：
        //     a) {@link com.besson.dice_game.chip.ChipHooks#hasCardCooldown} 判「还有没有冷却可清」
        //        （冷却已归零 → 印记保留）；
        //     b) {@link com.besson.dice_game.chip.ChipHooks#clearCardCooldown} 走闸门：
        //        「重置」印记用 {@link com.besson.dice_game.chip.ChipHooks#RESET_SEAL_CHIP_ID}
        //        参与 {@code priorityOf} 的同一张优先级表（= 1，「其他」档，排在全部冷却类筹码之后），
        //        本 tick 若已被更高优先级占住就返回 false。返回 true 才扣印记。
        //
        //   ⚠ 为什么「有没有冷却」这一步必须在这里做、不能搬进闸门本身：
        //     {@code mark_magazine}（S4E_POST）与调查员潜能跑在 {@code startCooldown} <b>之前</b>，
        //     冷却本来就是 0，它们靠 {@code clearCdAfterCommit} 向前生效；把这条判定塞进
        //     {@code canTakeReset}/{@code clearCardCooldown} 会让那两个筹码彻底失效。
        //     本段是 commitUse 的最后一步、冷却已挂上，判「有没有」在此处才是有意义的。
        //
        // 【与 clearCdAfterCommit（命运的指引 / 福）的关系 —— 行为变化，刻意为新口径】
        //   那两张牌在 commitUse 里先 {@code clearCooldown}（:262），轮到本段时已无冷却可清，
        //   于是 (a) 直接判「冷却已归零」→ <b>印记保留</b>，留给下一次用牌。
        //   这正是用户第 1 条要的「冷却已归零就不要同时消耗印记」。
        //
        // 【为什么不再判 equippedIds.contains】不变：印记跟随玩家，
        //   「装潮涌引擎 → 开技能攒印记 → 卸下 → 用牌仍能重置」仍是刻意允许的路径；
        //   消耗只判印记存在 + 闸门结果。
        int resetSeals = com.besson.dice_game.chip.ChipSeals.get(player,
                com.besson.dice_game.chip.ChipSeals.KEY_RESET);
        if (resetSeals > 0) {
            // ① 共用冷却已归零（排除仅由无限使用词条保留的 180s 独立冷却）→ 印记保留，绝不白烧。
            if (!hasSharedCardCooldown(player)) {
                DiceGameMod.LOGGER.info(
                        "[筹码] 潮涌引擎：{} 用牌后效果牌冷却已为 0（本 tick 已被更高优先级的重置清过），"
                                + "「重置」印记保留 {} 层",
                        player.getName().getString(), resetSeals);
            } else if (com.besson.dice_game.chip.ChipHooks.clearCardCooldown(player,
                    com.besson.dice_game.chip.ChipHooks.RESET_SEAL_CHIP_ID)) {
                // ② 印记真的拿下闸门且冷却被清 → 才扣印记
                com.besson.dice_game.chip.ChipSeals.clear(player,
                        com.besson.dice_game.chip.ChipSeals.KEY_RESET);
                // 印记被消耗 → 推给客户端，否则 HUD 上的「重置」图标不会消失。
                com.besson.dice_game.chip.layer.ChipLayerSync.push(player);
                DiceGameMod.LOGGER.info(
                        "[筹码] 潮涌引擎：{} 用牌后消耗「重置」印记（{} → 0），效果牌冷却已重置",
                        player.getName().getString(), resetSeals);
            } else {
                // ③ 闸门本 tick 已被更高优先级的冷却类筹码占住（美糖 6 / 狙击 5 / 腰带 4 / 弹匣 3 / 潜能 2）
                //    → 不重复触发、不消耗印记。用户第 1 条的核心场景。
                DiceGameMod.LOGGER.info(
                        "[筹码] 潮涌引擎：{} 本 tick 已有更高优先级的重置生效，跳过并保留「重置」印记 {} 层",
                        player.getName().getString(), resetSeals);
            }
        }
        // 结算卡牌自身用后词条（主动技能冷却清零 / 赏金 / 疗愈 / 方块值 / 充能 / 回复生命 / 随机事件）
        applyCardPostAffixes(player, cardAffix);
    }

    /**
     * 调用链上的「是否已转成选目标」标记（每次使用一个，不跳线程）。
     *
     * <p>A7：由 {@code private} 改为 {@code public}——{@code card.effect.CardEffect} 的
     * 方法签名需要它（跨包，包可见不够用）。字段仍由本类写，外部只透传。</p>
     */
    public static final class Defer {
        boolean value;
    }

    /** 给所有效果牌挂上共用冷却（叠加本次使用卡牌的 {@code card_cd_pct} 冷却缩减，不缩短其它卡正在走的无限使用 180s 独立冷却）。 */
    private static void startCooldown(ServerPlayer player, AffixComponent cardAffix) {
        int ticks = sharedCooldownTicks(player);
        double cardCdPct = Math.max(0.0D, Math.min(0.95D, sumCardAffixDouble(cardAffix, "card_cd_pct")));
        if (cardCdPct > 0.0D) {
            int minTicks = Math.min(ticks, 20);
            ticks = Math.max(minTicks, (int) Math.round(ticks * (1.0D - cardCdPct)));
        }
        for (Item item : cardItems()) {
            int applyTicks = ticks;
            if (item instanceof CardItem ci) {
                int infRemain = infiniteUseRemainTicks(player, ci.def().id());
                if (infRemain > applyTicks) {
                    applyTicks = infRemain;
                }
            }
            player.getCooldowns().addCooldown(item, applyTicks);
        }
    }

    /**
     * 本玩家的共用牌冷却（§B1 猎人腰带 -50% + 筹码词条效果牌冷却缩减，下限安全保底 ≥ 20t）。
     *
     * <p>返回的是**实际挂到物品冷却上的 tick 数**，提示文案也用这个值，
     * 否则会出现「显示还有 3 秒、实际 1.5 秒就好了」。</p>
     */
    public static int sharedCooldownTicks(ServerPlayer player) {
        var ids = com.besson.dice_game.chip.ChipLoadout.equippedIds(player);
        double mult = 1.0D;
        if (ids.contains("gen_belt")) {
            mult *= 0.5D;
        }
        double affixReduce = player != null
                ? Math.max(0.0D, Math.min(0.95D, AffixSnapshot.effectCardCdReducePct(player)))
                : 0.0D;
        if (affixReduce > 0.0D) {
            mult *= (1.0D - affixReduce);
        }
        // 正式冷却取配置（默认 1200t=60s，测试期可在配置里改小）
        int baseTicks = com.besson.dice_game.Config.i(
                com.besson.dice_game.Config.EFFECT_CARD_COOLDOWN_TICKS, SHARED_COOLDOWN_TICKS);
        int minTicks = Math.min(Math.max(1, baseTicks), 20);
        return Math.max(minTicks, (int) Math.round(baseTicks * mult));
    }

    /**
     * 效果牌标签：{@code data/dice_game/tags/item/effect_cards.json}。
     *
     * <p>用标签而不是遍历 {@code DiceGameMod.CARDS}：冷却范围变成「数据定义」，
     * 以后新增/停用效果牌只改 json，另外别的模组也能把自家物品加进这个标签获得同一套冷却。</p>
     */
    public static final TagKey<Item> EFFECT_CARDS_TAG = TagKey.create(Registries.ITEM,
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "effect_cards"));

    /** 效果牌物品集合缓存（由 {@link CardDefs#ALL} 中全部效果牌 ∪ {@link #EFFECT_CARDS_TAG} 合并而成；{@link #onTagsUpdated} 时自动失效）。 */
    private static volatile List<Item> cardItemsCache;

    @net.neoforged.bus.api.SubscribeEvent
    public static void onTagsUpdated(net.neoforged.neoforge.event.TagsUpdatedEvent event) {
        cardItemsCache = null;
    }

    /**
     * 效果牌物品列表（自动合并内置 {@code CardDefs.ALL} 全部 {@link CardKind#EFFECT} 卡牌 ∪ {@link #EFFECT_CARDS_TAG} 外部标签追加物品，去重保序）。
     *
     * <p>2026-12-03：由 {@code private} 改为 {@code public}——{@code ChipHooks#hasCardCooldown}
     * 要用它判断「此刻有没有牌在冷却中」。两者必须用<b>同一个</b>列表，否则会出现
     * 「判定说有冷却、清的时候却清不到这一张」，重置就白做了（潮涌引擎的印记会白烧）。</p>
     */
    public static List<Item> cardItems() {
        List<Item> cached = cardItemsCache;
        if (cached == null) {
            java.util.LinkedHashSet<Item> set = new java.util.LinkedHashSet<>();
            for (CardDef def : CardDefs.ALL) {
                if (def.isEffect()) {
                    var holder = DiceGameMod.CARDS.get(def.id());
                    if (holder != null && holder.isBound()) {
                        set.add(holder.get());
                    }
                }
            }
            BuiltInRegistries.ITEM.getTag(EFFECT_CARDS_TAG)
                    .ifPresent(tagSet -> tagSet.forEach(h -> set.add(h.value())));
            cached = List.copyOf(set);
            cardItemsCache = cached;
        }
        return cached;
    }

    /**
     * 用完这张牌的动画：牌本身当粒子模型散开 + 自己的使用音效。
     *
     * @param cardId 这次真正用掉的那张牌的完整 id（由 {@link #commitUse} 算好）；
     *               个别牌要单独换音效时只读它，不影响其他效果牌
     */
    private static void playUseFx(ServerPlayer player, ItemStack used, String cardId) {
        if (!(player.level() instanceof ServerLevel level)) {
            return;
        }
        // 「可食用」药剂（dice_game:poison_heal）：单独改用原版玻璃方块破坏音效，
        // 其余效果牌仍播模组自带的使用音效（§71）。
        if (CardDefs.NS.concat("poison_heal").equals(cardId)) {
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                    net.minecraft.sounds.SoundEvents.GLASS_BREAK, SoundSource.PLAYERS, 1.0f, 1.0f);
            return;
        }
        // §71：去掉粒子，只留「使用效果牌音效」
        level.playSound(null, player.getX(), player.getY(), player.getZ(),
                DiceGameMod.SND_CARD_USE.get(), SoundSource.PLAYERS, 0.9f, 1.0f);
    }

    /**
     * 请求「这张牌结算提交（commitUse）后立刻清掉效果牌冷却」（效果牌自身重置专用）。
     *
     * <p>供「福」「碳酸饮料」「星愿之力」等效果牌自身在 {@code onPick}/{@code apply} 阶段预约清冷却使用：
     * 回调末尾才 {@code commitUse → startCooldown}，置位后 {@code commitUse} 会在挂完冷却的下一步
     * 先占住最高优先级重置闸门（{@code occupyResetGate}）再统一清冷却，既保证「挂冷却 → 清冷却」
     * 顺序正确，也防止同 tick 的美糖/狙击枪/猎人腰带或合成器「重置」印记重复触发。</p>
     */
    public static void requestClearCooldownAfterCommit() {
        UseContext ctx = CURRENT_USE.get();
        if (ctx != null) {
            ctx.clearCdAfterCommit = true;
            ctx.cardSelfResetCooldown = true;
        }
    }

    /**
     * 清空自己的效果牌冷却（支援口香糖 / 命运的指引 / 福牌 / 筹码重置等）。
     *
     * <p><b>A14 修复</b>：若此时正处于该玩家一次效果牌结算的前半段（{@code apply}/{@code onPick}，
     * 尚未执行 {@link #commitUse} 里的 {@link #startCooldown}），顺手在 {@link #CURRENT_USE} 上登记
     * {@code clearCdAfterCommit = true}——确保自适应弹匣（{@code mark_magazine}）与调查员潜能
     * 在 {@code S4E_POST} 阶段触发的清冷却，不会被紧随其后的 {@code startCooldown()} 覆写回 60 秒。</p>
     */
    public static void clearCooldown(ServerPlayer player) {
        if (player == null) {
            return;
        }
        for (Item item : cardItems()) {
            player.getCooldowns().removeCooldown(item);
            // 保留「使用次数无限」卡牌自身的 180s 独立冷却，不被共用冷却重置清空
            if (item instanceof CardItem ci) {
                int infRemain = infiniteUseRemainTicks(player, ci.def().id());
                if (infRemain > 0) {
                    player.getCooldowns().addCooldown(item, infRemain);
                }
            }
        }
        UseContext ctx = CURRENT_USE.get();
        if (ctx != null && ctx.awaitingCommitCooldown && ctx.playerId != null
                && ctx.playerId.equals(player.getUUID())) {
            ctx.clearCdAfterCommit = true;
        }
    }

    // ------------------------------------------------------------------ 卡牌词条辅助

    private static boolean hasCardAffix(AffixComponent comp, String affixId) {
        if (comp == null || comp.isEmpty() || affixId == null) {
            return false;
        }
        for (AffixEntry e : comp.entries()) {
            if (affixId.equals(e.affixId())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasCardAffix(ItemStack stack, String affixId) {
        return stack != null && !stack.isEmpty() && hasCardAffix(AffixComponent.of(stack), affixId);
    }

    private static double sumCardAffixDouble(AffixComponent comp, String affixId) {
        if (comp == null || comp.isEmpty() || affixId == null) {
            return 0.0D;
        }
        AffixDef def = AffixRegistry.byId(affixId);
        if (def == null) {
            return 0.0D;
        }
        double sum = 0.0D;
        for (AffixEntry e : comp.entries()) {
            if (affixId.equals(e.affixId())) {
                sum += def.eval(e.tier(), e.roll());
            }
        }
        return sum;
    }

    private static int sumCardAffixInt(AffixComponent comp, String affixId) {
        if (comp == null || comp.isEmpty() || affixId == null) {
            return 0;
        }
        AffixDef def = AffixRegistry.byId(affixId);
        if (def == null) {
            return 0;
        }
        int sum = 0;
        for (AffixEntry e : comp.entries()) {
            if (affixId.equals(e.affixId())) {
                sum += def.evalInt(e.tier(), e.roll());
            }
        }
        return sum;
    }

    /** 移除原手牌栈上的 1 条 {@code card_next_no_consume}（若堆叠数 > 1 则拆出 1 张移除并返还，避免波及同堆其余卡）。 */
    private static void stripNextNoConsume(ServerPlayer player, ItemStack stack) {
        if (player == null || stack == null || stack.isEmpty()) {
            return;
        }
        AffixComponent comp = AffixComponent.of(stack);
        if (comp.isEmpty()) {
            return;
        }
        List<AffixEntry> remaining = new ArrayList<>(comp.entries().size());
        boolean removed = false;
        for (AffixEntry e : comp.entries()) {
            if (!removed && "card_next_no_consume".equals(e.affixId())) {
                removed = true;
                continue;
            }
            remaining.add(e);
        }
        if (!removed) {
            return;
        }
        AffixComponent updated = new AffixComponent(comp.maxSlots(), remaining);
        if (stack.getCount() <= 1) {
            AffixComponent.set(stack, updated);
            player.getInventory().setChanged();
        } else {
            ItemStack single = stack.split(1);
            AffixComponent.set(single, updated);
            player.getInventory().setChanged();
            com.besson.dice_game.tile.TileEffects.give(player, single);
        }
    }

    private static int infiniteUseRemainTicks(ServerPlayer player, String cardId) {
        if (player == null || cardId == null || cardId.isEmpty()) {
            return 0;
        }
        long expire = player.getPersistentData().getLong(KEY_INF_CARD_CD_PREFIX + cardId);
        if (expire <= 0L) {
            return 0;
        }
        long remain = expire - player.serverLevel().getGameTime();
        if (remain <= 0L) {
            player.getPersistentData().remove(KEY_INF_CARD_CD_PREFIX + cardId);
            return 0;
        }
        return (int) Math.min(Integer.MAX_VALUE, remain);
    }

    private static void startInfiniteUseCooldown(ServerPlayer player, String cardId, Item cardItem) {
        if (player == null || cardId == null || cardId.isEmpty() || cardItem == null) {
            return;
        }
        long expire = player.serverLevel().getGameTime() + INFINITE_USE_COOLDOWN_TICKS;
        player.getPersistentData().putLong(KEY_INF_CARD_CD_PREFIX + cardId, expire);
        player.getCooldowns().addCooldown(cardItem, INFINITE_USE_COOLDOWN_TICKS);
    }

    private static boolean isCardOnCooldown(ServerPlayer player, ItemStack stack, Item cardItem, String cardId) {
        if (player == null || cardItem == null) {
            return false;
        }
        if (player.getCooldowns().isOnCooldown(cardItem)) {
            return true;
        }
        if (stack != null && !stack.isEmpty() && hasCardAffix(stack, "card_infinite_use")) {
            int remain = infiniteUseRemainTicks(player, cardId);
            if (remain > 0) {
                player.getCooldowns().addCooldown(cardItem, remain);
                return true;
            }
        }
        return false;
    }

    /** 是否存在非「无限使用独立冷却」的共用效果牌冷却（避免潮涌引擎重置印记被无限使用卡误烧）。 */
    private static boolean hasSharedCardCooldown(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        for (Item item : cardItems()) {
            if (!player.getCooldowns().isOnCooldown(item)) {
                continue;
            }
            String id = item instanceof CardItem ci ? ci.def().id() : "";
            if (!id.isEmpty() && infiniteUseRemainTicks(player, id) > 0) {
                continue;
            }
            return true;
        }
        return false;
    }

    /** 结算卡牌自身的用后词条效果（仅对效果牌有效）。 */
    private static void applyCardPostAffixes(ServerPlayer player, AffixComponent cardAffix) {
        if (player == null || cardAffix == null || cardAffix.isEmpty()
                || !player.isAlive() || player.isRemoved()) {
            return;
        }
        if (hasCardAffix(cardAffix, "card_clear_skill_cd")) {
            com.besson.dice_game.combat.RoleSkills.clearCooldown(player);
        }
        if (hasCardAffix(cardAffix, "card_gain_bounty")) {
            int bounty = sumCardAffixInt(cardAffix, "card_gain_bounty");
            int gain = bounty > 0 ? bounty : 1;
            if (RoleEquip.isEquipped(player)) {
                // ① 依附在当前装备的任意技能卡上（随卡走，绝不写玩家 NBT）
                int curBounty = LayerStore.get(player, LayerKind.BOUNTY);
                int effectiveGain = gain;
                if (WuxingRules.hasWoodOverEarth(player)) {
                    int healCap = Math.max(curBounty, LayerStore.get(player, LayerKind.HEAL));
                    effectiveGain = Math.max(0, Math.min(gain, healCap - curBounty));
                }
                int room = Math.max(0, LayerStore.SOFT_CAP - curBounty);
                int addSeal = Math.min(effectiveGain, room);
                if (addSeal > 0) {
                    RoleSeals.add(player, RoleSeals.KEY_AFFIX_BOUNTY, addSeal, LayerStore.SOFT_CAP);
                    LayerStore.clampChargeToCap(player);
                    com.besson.dice_game.chip.ability.ChipEngine.dispatch(
                            com.besson.dice_game.chip.ability.ChipPhase.S7_LAYER, player, null);
                    com.besson.dice_game.chip.layer.ChipLayerSync.push(player);
                }
            } else {
                // ② 否则依附在赏金体系筹码上（走内存 BountySessionStore，不写玩家 NBT）
                boolean hasBountyChip = false;
                for (ChipDef def : ChipLoadout.equipped(player)) {
                    if (def.system() == ChipSystem.BOUNTY) {
                        hasBountyChip = true;
                        break;
                    }
                }
                if (hasBountyChip) {
                    LayerStore.add(player, LayerKind.BOUNTY, gain);
                }
                // ③ 既未装技能卡也未装赏金体系筹码：跳过不生效
            }
        }
        int healLayers = sumCardAffixInt(cardAffix, "card_gain_heal_layers");
        if (healLayers > 0) {
            LayerStore.add(player, LayerKind.HEAL, healLayers);
        }
        int blockVal = sumCardAffixInt(cardAffix, "card_gain_block_val");
        if (blockVal > 0) {
            LayerStore.add(player, LayerKind.BLOCK, blockVal);
        }
        int chargeGain = sumCardAffixInt(cardAffix, "card_gain_charge");
        if (chargeGain > 0) {
            LayerStore.add(player, LayerKind.CHARGE, chargeGain);
        }
        double flatHeal = Math.max(0.0D, sumCardAffixDouble(cardAffix, "card_heal_flat"));
        double pctHeal = Math.max(0.0D, sumCardAffixDouble(cardAffix, "card_heal_pct"));
        float totalHeal = (float) (flatHeal + pctHeal * player.getMaxHealth());
        if (totalHeal > 0.0F) {
            player.heal(totalHeal);
            spawnHealPlus(player);
        }
        if (hasCardAffix(cardAffix, "card_random_event")) {
            com.besson.dice_game.event.TileEvents.trigger(player);
        }
    }

    // ------------------------------------------------------------------ 单张牌

    /**
     * 效果牌伤害统一出口：先算筹码加成 → 落地 → 回读实际伤害 → 派发筹码 S4e。
     *
     * <p>A7：改为 {@code public static}，供 {@code card.effect.CardEffects} 的 lambda 调用。</p>
     *
     * <p>A12：cardId 从 {@link #CURRENT_USE}（本次使用区间内设置）读取，不再读全局字段，
     * 避免跨玩家/跨牌串号。</p>
     */
    public static int hit(ServerPlayer player, LivingEntity target, int base) {
        UseContext ctx = CURRENT_USE.get();
        int affixBonus = player != null ? Math.max(0, AffixSnapshot.effectCardDamageBonus(player)) : 0;
        return com.besson.dice_game.chip.ChipHooks.cardDamage(
                player, target, base + affixBonus,
                ctx == null ? null : ctx.cardId,
                ctx == null ? AffixComponent.EMPTY : ctx.cardAffix);
    }

    /**
     * 单张牌的效果；返回 false = 没生效（可能是没实装，也可能是没瞄准目标）。
     *
     * <p>A7：26 个 {@code case} 的巨型 switch 已搬到 {@code card.effect.CardEffects} 的
     * 静态登记表里。这里只留「查一次表 → 调一次」，与筹码
     * {@code ChipAbilities.BY_PHASE} 的派发方式同构：新增一张效果牌 = 新增一行
     * {@code register(...)}，不动本方法。</p>
     */
    private static boolean apply(ServerPlayer player, String id, ItemStack stack, Defer defer) {
        CardEffect effect = CardEffects.get(id);
        if (effect == null) {
            // 只有「表里根本没有这张牌」才算未实装；
            // 「没瞄准目标」这类失败已经由 pickXxx 自己回过提示
            UseContext ctx = CURRENT_USE.get();
            if (ctx != null) {
                ctx.unsupported = true;
            }
            return false;
        }
        return effect.apply(player, stack, defer);
    }

    /**
     * 效果牌射程的统一算法（N4）：激光瞄具抬升 → 筹码加成 → 按服务端模拟距离截断。
     *
     * <p>三处候选检索（{@link #pickPlayer} / {@link #pickEntity} / {@link #pickBarrier}）
     * 全部走这里，避免三份口径各自漂移。</p>
     *
     * <p><b>① 激光瞄具</b>：原始基础射程 ≤10 的牌抬升到 16
     * （{@link com.besson.dice_game.chip.ChipHooks#laserSightFloor}，语义是「抬升」不是加法）。</p>
     *
     * <p><b>② 无限距离</b>：{@code rawRange <= 0} 的牌（「福」「支援」这类写着「任意玩家」的）
     * 不参与加成、也不参与截断 —— 它们本来就该扫全服。</p>
     *
     * <p><b>③ 筹码加成</b>：狙击枪 / 僚机 / 标记瞄具 / 破甲弹的加法加成
     * （{@link com.besson.dice_game.chip.ChipHooks#cardRangeBonus}）。</p>
     *
     * <p><b>④ 服务端截断</b>：上限 = {@code simulationDistance} × 16 格。
     * 用模拟距离而不是视距：视距之外的区块服务端不 tick、实体也不在活跃集合里，
     * 检索到了也点不动。与其让玩家在列表里看到一个点不动的目标，不如一开始就不列出来。
     * 服务端拿不到时兜底 10 区块（160 格），与「以 10 区块为标准」的设计一致。</p>
     *
     * @param player   使用者（服务端玩家）
     * @param rawRange 牌的原始基础射程（格）；{@code <= 0} = 不限距离
     * @return 最终参与候选筛选的半径（格）
     *
     * <p>A2：改为 {@code public static} —— 技能卡（如占卜少女选目标）也复用同一射程口径，
     * 避免自己另写一份距离算法再次出现「单位错/口径漂移」。</p>
     */
    public static double effectiveRange(ServerPlayer player, double rawRange) {
        // ① 激光瞄具：原始基础射程 ≤10 → 抬升到 16
        double base = com.besson.dice_game.chip.ChipHooks.laserSightFloor(player, rawRange);
        // ② 无限距离牌（rawRange <= 0）不参与加成和截断
        if (rawRange <= 0) {
            return base;      // == 0，表示不限距离
        }
        // ③ 筹码射程加成 + 筹码词条射程加成
        double affixBonus = player != null ? Math.max(0.0D, AffixSnapshot.effectCardRangeBonus(player)) : 0.0D;
        double eff = base + com.besson.dice_game.chip.ChipHooks.cardRangeBonus(player) + affixBonus;
        // ④ 截断到服务端模拟距离（不是视距）
        int simChunks = player.getServer() != null
                ? player.getServer().getPlayerList().getSimulationDistance()
                : 10;         // 兜底 10 区块 = 160 格
        return Math.min(eff, simChunks * 16.0);
    }

    /** 效果牌射程（在 {@link #effectiveRange} 基础上叠加本次卡牌自身的 {@code card_range_flat} 词条）。 */
    private static double effectiveRangeForCard(ServerPlayer player, double rawRange, ItemStack stack) {
        double base = com.besson.dice_game.chip.ChipHooks.laserSightFloor(player, rawRange);
        if (rawRange <= 0) {
            return base;
        }
        double chipAffixBonus = player != null ? Math.max(0.0D, AffixSnapshot.effectCardRangeBonus(player)) : 0.0D;
        double cardAffixBonus = stack != null && !stack.isEmpty()
                ? Math.max(0.0D, sumCardAffixDouble(AffixComponent.of(stack), "card_range_flat"))
                : 0.0D;
        double eff = base + com.besson.dice_game.chip.ChipHooks.cardRangeBonus(player) + chipAffixBonus + cardAffixBonus;
        int simChunks = player.getServer() != null
                ? player.getServer().getPlayerList().getSimulationDistance()
                : 10;
        return Math.min(eff, simChunks * 16.0);
    }

    /**
     * 让玩家从「附近玩家」里点一个目标（走服务端会话，见 {@link TargetSessions}）。
     *
     * <p>返回 {@code true} 表示「请求已发出」；通过 defer 延后扣牌与冷却，
     * 只有确认时通过实时资格、冷却与持卡检查才结算。</p>
     *
     * @param title       界面标题
     * @param includeSelf 候选里是否包含自己（狂暴、豪华大餐这类可以对自己用）
     * @param onPick      选中之后的效果
     * @param none        一个候选都没有时的提示
     *
     * <p>A7：改为 {@code public static}，供 {@code card.effect.CardEffects} 的 lambda 调用。</p>
     */
    public static boolean pickPlayer(ServerPlayer player, ItemStack stack, Defer defer, String title,
            boolean includeSelf, java.util.function.Consumer<ServerPlayer> onPick, String none) {
        return pickPlayer(player, stack, defer, title, includeSelf, PLAYER_RANGE, onPick, none);
    }

    /**
     * 同 {@link #pickPlayer(ServerPlayer, ItemStack, Defer, String, boolean, java.util.function.Consumer, String)}，
     * 但多一个跨维度开关（I3）。
     *
     * <p>{@code crossDimension} 放在<b>最后</b>：前面那个 7 参重载只有 3 个尾部参数，
     * 8 参版本多一个 {@code boolean}，编译期不会撞车，既有调用点一律不受影响。</p>
     *
     * @param crossDimension {@code true} = 候选不限维度（「任意玩家」字样的牌：支援、大餐、雪糕……）
     */
    public static boolean pickPlayer(ServerPlayer player, ItemStack stack, Defer defer, String title,
            boolean includeSelf, java.util.function.Consumer<ServerPlayer> onPick, String none,
            boolean crossDimension) {
        return pickPlayer(player, stack, defer, title, includeSelf, PLAYER_RANGE, onPick, none, crossDimension);
    }

    /**
     * 同 {@link #pickPlayer(ServerPlayer, ItemStack, Defer, String, boolean, java.util.function.Consumer, String)}，
     * 但自己定候选半径。
     *
     * <p>A7：改为 {@code public static}，供 {@code card.effect.CardEffects} 的 lambda 调用。</p>
     *
     * @param range 有限候选基础半径（格），必须为正有限数；无限牌使用 {@link #pickPlayerUnlimited}
     */
    public static boolean pickPlayer(ServerPlayer player, ItemStack stack, Defer defer, String title,
            boolean includeSelf, double range, java.util.function.Consumer<ServerPlayer> onPick, String none) {
        return pickPlayer(player, stack, defer, title, includeSelf, range, p -> true, onPick, none);
    }

    /**
     * 同 {@link #pickPlayer(ServerPlayer, ItemStack, Defer, String, boolean, double, java.util.function.Consumer, String)}，
     * 但多一个跨维度开关（I3）。
     *
     * @param crossDimension {@code true} = 候选不限维度
     */
    public static boolean pickPlayer(ServerPlayer player, ItemStack stack, Defer defer, String title,
            boolean includeSelf, double range, java.util.function.Consumer<ServerPlayer> onPick, String none,
            boolean crossDimension) {
        return pickPlayer(player, stack, defer, title, includeSelf, range, p -> true, onPick, none, crossDimension);
    }

    /**
     * 同 {@link #pickPlayer(ServerPlayer, ItemStack, Defer, String, boolean, double, java.util.function.Consumer, String)}，
     * 但候选还要过一层 {@code filter}（能量补充棒只列「正在改造」的玩家）。
     *
     * <p>A7：改为 {@code public static}，供 {@code card.effect.CardEffects} 的 lambda 调用。</p>
     */
    public static boolean pickPlayer(ServerPlayer player, ItemStack stack, Defer defer, String title,
            boolean includeSelf, double range, java.util.function.Predicate<ServerPlayer> filter,
            java.util.function.Consumer<ServerPlayer> onPick, String none) {
        return pickPlayer(player, stack, defer, title, includeSelf, range, filter, onPick, none, false);
    }

    /** 有限玩家牌：保留筹码射程加成与模拟距离截断（若带 {@code card_infinite_range} 则直接走无限三集合），过滤器在请求与确认时实时执行。 */
    public static boolean pickPlayer(ServerPlayer player, ItemStack stack, Defer defer, String title,
            boolean includeSelf, double range, java.util.function.Predicate<ServerPlayer> filter,
            java.util.function.Consumer<ServerPlayer> onPick, String none, boolean crossDimension) {
        if (!Double.isFinite(range) || range <= 0.0D) {
            throw new IllegalArgumentException("Finite player-card range must be positive and finite");
        }
        java.util.Objects.requireNonNull(filter, "filter");
        if (hasCardAffix(stack, "card_infinite_range")) {
            return pickPlayerUnlimited(player, stack, defer, title, includeSelf, filter, onPick, none);
        }
        double eff = effectiveRangeForCard(player, range, stack);
        int kind = includeSelf ? TargetSessions.KIND_PLAYER_SELF : TargetSessions.KIND_PLAYER;
        TargetRule rule = TargetRule.finite(eff * eff, kind, crossDimension,
                (sp, target) -> target instanceof ServerPlayer tp && filter.test(tp));
        return pickPlayerWithRule(player, stack, defer, title, rule, onPick);
    }

    /** 明确无限的玩家牌，允许跨维度，是否含自己由 includeSelf 决定。 */
    public static boolean pickPlayerUnlimited(ServerPlayer player, ItemStack stack, Defer defer, String title,
            boolean includeSelf, java.util.function.Consumer<ServerPlayer> onPick, String none) {
        return pickPlayerUnlimited(player, stack, defer, title, includeSelf, p -> true, onPick, none);
    }

    /** 无限玩家牌的业务过滤器随规则保存，确认失效时不扣牌、不触发冷却。 */
    public static boolean pickPlayerUnlimited(ServerPlayer player, ItemStack stack, Defer defer, String title,
            boolean includeSelf, java.util.function.Predicate<ServerPlayer> filter,
            java.util.function.Consumer<ServerPlayer> onPick, String none) {
        java.util.Objects.requireNonNull(filter, "filter");
        int kind = includeSelf ? TargetSessions.KIND_PLAYER_SELF : TargetSessions.KIND_PLAYER;
        TargetRule rule = TargetRule.unlimited(kind,
                (sp, target) -> target instanceof ServerPlayer tp && filter.test(tp));
        return pickPlayerWithRule(player, stack, defer, title, rule, onPick);
    }

    /** 有限与无限玩家牌共用原有延迟消费/效果/提交链。 */
    private static boolean pickPlayerWithRule(ServerPlayer player, ItemStack stack, Defer defer, String title,
            TargetRule rule, java.util.function.Consumer<ServerPlayer> onPick) {
        // 候选为空也照样开会话：视线选择器靠「会话开着」接管右键，0 个候选只是「现在没东西可指」
        defer.value = true;
        final String cardId = cardIdOf(stack);
        final Item cardItem = stack.getItem();
        String source = "card:" + cardId;
        TargetSessions.request(player, title, rule, source, (sp, target) -> {
            if (target instanceof ServerPlayer tp) {
                // 与请求使用同一规则；尤其雪糕的猝死状态必须在扣牌前再次成立。
                if (!sp.isAlive() || sp.isRemoved() || !TargetScopes.matchesNow(sp, tp, rule)) {
                    return;
                }
                // 延迟回调重验冷却，防止「开两张选择器 / 期间用另一张牌」绕过共用冷却或无限使用冷却
                if (isCardOnCooldown(sp, locateCard(sp, stack, cardId), cardItem, cardId)) {
                    return;
                }
                // 延迟回调必须先在玩家当前背包/手持里真实找到并扣除 1 张牌，再结算效果
                ItemStack consumed = consumeCard(sp, stack, cardId);
                if (consumed.isEmpty()) {
                    com.besson.dice_game.util.Notify.to(
                            sp, "notice.dice_game.card_gone", 0xFFFF7A7A);
                    return;
                }
                UseContext prev = pushUseContext(sp, cardId);
                try {
                    UseContext ctx = CURRENT_USE.get();
                    ctx.cardAffix = sanitizeCopiedCardAffix(AffixComponent.of(consumed));
                    ctx.pickedPlayerTarget = tp;
                    if (CardCategory.of(cardId) == CardCategory.FOOD) {
                        ctx.targetFoodBefore = tp.getFoodData().getFoodLevel();
                    }
                    // 潜能②：选目标牌在效果结算前采集所有效果基准（含负面；immediate 牌在 use() 里采集）
                    ctx.pandaBeforeEffects = com.besson.dice_game.data.role.PandaSkillAdapter
                            .snapshotEffects(sp, cardId);
                    onPick.accept(tp);
                    // 第 4 条 + #5：给别人用的牌，在被施加者屏幕上重播一次使用动画并发送聊天栏私人播报（内部按目标去重）
                    if (tp != sp) {
                        notifyTargetHit(sp, tp, cardId, false);
                    }
                    commitUse(sp, consumed, true);
                } finally {
                    popUseContext(prev);
                }
            }
        });
        return true;
    }

    /**
     * 让玩家点一个<b>生物</b>目标（祸、对怪板砖、定向爆破这类）。
     *
     * <p>候选按 {@code range} 米筛，走的是同一套 {@link TargetSessions} 会话，
     * 所以视线与平面两种分类都能用——之前这几张牌只吃准星，等于绕过了选择器。</p>
     *
     * <p>{@code kind} 由调用方指定目标类型（{@code 祸}、{@code 高升炮} 写的是「生物」，含玩家）。</p>
     *
     * @param range 候选半径（米）
     */
    public static boolean pickEntity(ServerPlayer player, ItemStack stack, Defer defer, String title,
            double range, int kind, java.util.function.Consumer<LivingEntity> onPick) {
        // 同上：空候选也要开会话，让视线选择器能立刻进入选目标状态
        defer.value = true;
        final String cardId = cardIdOf(stack);
        final Item cardItem = stack.getItem();
        final boolean infiniteRange = hasCardAffix(stack, "card_infinite_range");
        if (infiniteRange) {
            // 无限射程词条：走模组统一三集合（本维模拟距离 + 跨维已加载悬赏目标 + 全部在线玩家）
            TargetRule rule = TargetRule.unlimited(kind, (sp, target) -> true);
            TargetSessions.request(player, title, rule, "card:" + cardId, (sp, target) -> {
                if (!sp.isAlive() || sp.isRemoved() || !TargetScopes.matchesNow(sp, target, rule)) {
                    return;
                }
                if (isCardOnCooldown(sp, locateCard(sp, stack, cardId), cardItem, cardId)) {
                    return;
                }
                ItemStack consumed = consumeCard(sp, stack, cardId);
                if (consumed.isEmpty()) {
                    com.besson.dice_game.util.Notify.to(
                            sp, "notice.dice_game.card_gone", 0xFFFF7A7A);
                    return;
                }
                UseContext prev = pushUseContext(sp, cardId);
                try {
                    UseContext ctx = CURRENT_USE.get();
                    ctx.cardAffix = sanitizeCopiedCardAffix(AffixComponent.of(consumed));
                    ctx.pandaBeforeEffects = com.besson.dice_game.data.role.PandaSkillAdapter
                            .snapshotEffects(sp, cardId);
                    onPick.accept(target);
                    if (target instanceof ServerPlayer tp && tp != sp) {
                        notifyTargetHit(sp, tp, cardId, false);
                    }
                    commitUse(sp, consumed, true);
                } finally {
                    popUseContext(prev);
                }
            });
            return true;
        }
        // 筹码射程加成 + 筹码/卡牌词条射程加成 + 激光瞄具抬升 + 服务端模拟距离截断
        double eff = effectiveRangeForCard(player, range, stack);
        double limit = eff * eff;
        java.util.List<LivingEntity> cands = player.serverLevel().getEntitiesOfClass(LivingEntity.class,
                player.getBoundingBox().inflate(eff),
                e -> e != player && e.isAlive() && e.distanceToSqr(player) <= limit);
        TargetSessions.request(player, title, cands, limit, kind, "card:" + cardId, (sp, target) -> {
            if (!sp.isAlive() || sp.isRemoved()) {
                return;
            }
            if (isCardOnCooldown(sp, locateCard(sp, stack, cardId), cardItem, cardId)) {
                return;
            }
            ItemStack consumed = consumeCard(sp, stack, cardId);
            if (consumed.isEmpty()) {
                com.besson.dice_game.util.Notify.to(
                        sp, "notice.dice_game.card_gone", 0xFFFF7A7A);
                return;
            }
            UseContext prev = pushUseContext(sp, cardId);
            try {
                UseContext ctx = CURRENT_USE.get();
                ctx.cardAffix = sanitizeCopiedCardAffix(AffixComponent.of(consumed));
                ctx.pandaBeforeEffects = com.besson.dice_game.data.role.PandaSkillAdapter
                        .snapshotEffects(sp, cardId);
                onPick.accept(target);
                if (target instanceof ServerPlayer tp && tp != sp) {
                    notifyTargetHit(sp, tp, cardId, false);
                }
                commitUse(sp, consumed, true);
            } finally {
                popUseContext(prev);
            }
        });
        return true;
    }

    /**
     * 会弹出选择器的效果牌（配置界面「效果牌」父级下的子项）。
     *
     * <p>加了新选择器牌就往这里添一条，配置界面自动多一行。</p>
     *
     * <p>P1-A：用<b>完整 id</b>（{@code CardDefs.NS} 拼），因为
     * {@code TargetConfig.cardKey} 的值要进 {@code target_views.txt} 配置文件，
     * 而附属卡也可能有同名 path —— 用裸 path 会让两者的配置互相覆盖。</p>
     */
    public static final java.util.List<String> SELECTOR_CARDS = java.util.List.of(
            CardDefs.NS + "roadblock", CardDefs.NS + "deterrence", CardDefs.NS + "extra_dice",
            CardDefs.NS + "heal", CardDefs.NS + "damage", CardDefs.NS + "feast",
            CardDefs.NS + "share_card", CardDefs.NS + "warp",
            CardDefs.NS + "destroy", CardDefs.NS + "laser", CardDefs.NS + "railgun",
            CardDefs.NS + "demolition", CardDefs.NS + "tome",
            CardDefs.NS + "rage", CardDefs.NS + "framed");

    /**
     * §79：在指定实体的位置播一个音效（附近玩家都听得到）。
     *
     * <p>用的是 {@code Level#playSound} 的坐标重载，所以没必要先把目标
     * 转成玩家；传 {@code null} 作为“除外者”表示所有人都听。</p>
     *
     * <p>A7：改为 {@code public static}，供 {@code card.effect.CardEffects} 的 lambda 调用。</p>
     */
    public static void playAt(net.minecraft.world.entity.Entity at,
            net.minecraft.core.Holder<net.minecraft.sounds.SoundEvent> snd) {
        if (at == null || at.level().isClientSide()) {
            return;
        }
        at.level().playSound(null, at.getX(), at.getY(), at.getZ(), snd,
                net.minecraft.sounds.SoundSource.PLAYERS, 1.0f, 1.0f);
    }

    /** 在指定实体的位置播一个原版直传 {@link net.minecraft.sounds.SoundEvent} 音效。 */
    public static void playAt(net.minecraft.world.entity.Entity at,
            net.minecraft.sounds.SoundEvent snd) {
        if (at == null || snd == null || at.level().isClientSide()) {
            return;
        }
        at.level().playSound(null, at.getX(), at.getY(), at.getZ(), snd,
                net.minecraft.sounds.SoundSource.PLAYERS, 1.0f, 1.0f);
    }

    /**
     * 二踢脚（定向爆破）的伤害特效 + 音效：<b>原版彩色烟花爆炸</b>。
     *
     * <p><b>特效</b>：服务端只负责广播一个 {@code WorldVfxPayload(KIND_FIREWORK_BURST)}，
     * 客户端收到后撒<b>原版烟花粒子</b>（{@code ParticleTypes.FIREWORK} 烟花火星 + 闪光），
     * 颜色随机取自一整套染料烟花色，视觉上是一发彩色烟花爆炸。
     * 客户端实现见 {@code DuelRingRenderer#spawnFireworkBurst}。</p>
     *
     * <p><b>音效</b>：改用原版烟花爆炸声 {@code SoundEvents.FIREWORK_ROCKET_LARGE_BLAST}
     * （原版烟花自己的爆声），不再播模组自带的 {@code SND_CARD_EXPLOSION}。</p>
     *
     * <p>⚠ 客户端那条路径<b>故意不用</b> {@code ClientLevel#createFireworks}：它内部的
     * {@code FireworkParticles.Starter} 会在生成瞬间自己再播一条本地烟花爆声，与服务端这条叠成两条。
     * 所以音效只由服务端统一发一次，全服听到的是同一条原版烟花爆炸声。</p>
     */
    /**
     * TNT 效果牌（原定向爆破/烟花火箭）命中演出：原版 TNT 爆炸粒子与爆炸音效（不破坏方块）。
     */
    public static void playTntExplosion(net.minecraft.world.entity.Entity at) {
        if (at == null || at.level().isClientSide()) {
            return;
        }
        double x = at.getX();
        double y = at.getY() + at.getBbHeight() * 0.5D;
        double z = at.getZ();
        if (at.level() instanceof ServerLevel level) {
            level.sendParticles(net.minecraft.core.particles.ParticleTypes.EXPLOSION_EMITTER,
                    x, y, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
            level.sendParticles(net.minecraft.core.particles.ParticleTypes.EXPLOSION,
                    x, y, z, 8, 1.2D, 0.8D, 1.2D, 0.0D);
            level.sendParticles(net.minecraft.core.particles.ParticleTypes.LARGE_SMOKE,
                    x, y, z, 14, 1.2D, 0.8D, 1.2D, 0.08D);
            level.playSound(null, x, y, z,
                    net.minecraft.sounds.SoundEvents.GENERIC_EXPLODE,
                    net.minecraft.sounds.SoundSource.PLAYERS, 1.0f, 1.0f);
        }
    }

    public static void playFireworkBurst(net.minecraft.world.entity.Entity at) {
        if (at == null || at.level().isClientSide()) {
            return;
        }
        // 1) 音效：原版烟花爆炸（SoundEvent 直传，不是 Holder）
        at.level().playSound(null, at.getX(), at.getY() + 0.6, at.getZ(),
                net.minecraft.sounds.SoundEvents.FIREWORK_ROCKET_LARGE_BLAST,
                net.minecraft.sounds.SoundSource.PLAYERS, 1.0f, 1.0f);
        // 2) 特效：广播给附近玩家，由客户端生成原版彩色烟花
        if (at.level() instanceof ServerLevel level) {
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayersNear(level, null,
                    at.getX(), at.getY(), at.getZ(), 48.0,
                    new com.besson.dice_game.net.WorldVfxPayload(
                            com.besson.dice_game.net.WorldVfxPayload.KIND_FIREWORK_BURST,
                            at.getId(), at.getX(), at.getY() + at.getBbHeight() * 0.5, at.getZ()));
        }
    }

    /**
     * 激光类伤害牌（对怪激光 / 轨道炮）的伤害特效：<b>红色信标光柱</b>（带粗细缩放抖动）。
     *
     * <p>渲染参考原版 {@code BeaconRenderer#renderBeaconBeam}：同一个
     * {@code RenderType.beaconBeam(BEAM_LOCATION, ...)} + 原版 {@code beacon_beam.png} 贴图 +
     * 十字交叉四片面片，只是颜色改成红色、半径按「高频正弦 + 随机」快速抖动来模仿激光冲击。
     * 客户端实现见 {@code DuelRingRenderer#renderLaserBeams}。</p>
     */
    public static void spawnLaserBeam(net.minecraft.world.entity.Entity at) {
        if (at == null || at.level().isClientSide()
                || !(at.level() instanceof ServerLevel level)) {
            return;
        }
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayersNear(level, null,
                at.getX(), at.getY(), at.getZ(), 48.0,
                new com.besson.dice_game.net.WorldVfxPayload(
                        com.besson.dice_game.net.WorldVfxPayload.KIND_LASER_BEAM,
                        at.getId(), at.getX(), at.getY(), at.getZ()));
    }

    /**
     * 这张牌在注册表里的 id（动画同步用）；不是卡牌返回空串。
     *
     * <p>P1-A：返回的是<b>完整 id</b>（{@code "dice_game:feast"}），
     * 与 {@code DiceGameMod.CARDS} 的键同源，所以 {@code CardFx.show} 能直接查到。</p>
     */
    private static String cardIdOf(ItemStack stack) {
        return stack.getItem() instanceof CardItem c ? c.def().id() : "";
    }

    /**
     * 第 4 条：把「有人对我用了这张牌」的动画发到该玩家客户端。
     *
     * <p>没有强制提示文本——只在对方屏幕上飘一张牌，符合「使用效果牌时不要有字幕」。</p>
     */
    public static void syncUseFx(ServerPlayer viewer, String cardId) {
        if (viewer == null || cardId == null || cardId.isEmpty()) {
            return;
        }
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(viewer,
                new com.besson.dice_game.net.CardFxPayload(cardId));
    }

    /** 取卡牌显示名称组件（优先读 {@link CardDef#cnKey()}，兜底 {@code card.dice_game.<path>.name}）。 */
    private static Component cardNameComponent(String cardId) {
        CardDef def = CardDefs.byId(cardId);
        if (def != null && def.cnKey() != null && !def.cnKey().isEmpty()) {
            return def.literalText() ? Component.literal(def.cnKey()) : Component.translatable(def.cnKey());
        }
        return Component.translatable("card.dice_game." + CardDef.pathOf(cardId) + ".name");
    }

    /**
     * #5：效果牌作用于其他玩家目标（{@code target != caster}）时的统一通知：
     * 同步播放卡牌使用动画 + 发送聊天栏私人播报（同一次用牌按目标 UUID 自动去重，避免 AOE 与选目标入口重复触发）。
     *
     * @param aoe {@code true} 使用范围波及文案 {@code msg.dice_game.card_aoe_hit}；
     *            {@code false} 使用单体目标文案 {@code msg.dice_game.card_target_hit}
     */
    public static void notifyTargetHit(ServerPlayer caster, ServerPlayer target, String cardId, boolean aoe) {
        if (caster == null || target == null || target == caster || cardId == null || cardId.isEmpty()) {
            return;
        }
        UseContext ctx = CURRENT_USE.get();
        if (ctx != null && !ctx.notifiedTargets.add(target.getUUID())) {
            return;
        }
        syncUseFx(target, CardDef.qualify(cardId));
        String msgKey = aoe ? "msg.dice_game.card_aoe_hit" : "msg.dice_game.card_target_hit";
        target.sendSystemMessage(Component.translatable(msgKey, caster.getDisplayName(), cardNameComponent(cardId))
                .withStyle(net.minecraft.ChatFormatting.YELLOW));
    }

    /**
     * 路障 / 强化拒止：先选玩家，再选一个地块效果（走两段服务端会话）。
     *
     * <p>企划：「对 100 米内的玩家使用，使用者自选任意格子效果并立刻进行一次判定：
     * 从 1-30 中随机抽取一个数字，之后每次使用骰子都会根据骰点等量降低该数字。
     * 数字为 0 时，骰点判定结果中必定增加该项地块效果。」</p>
     *
     * <p><b>N1（用户 2026-11-15）</b>：改成「检索范围内玩家 → 选择对该玩家使用」。
     * 第一段候选按 {@code range} 格筛（调用方传 64），<b>允许选择自己</b>，
     * 同维度、不跨维度。射程走的是和其他「对玩家」牌一样的口径
     * （{@link #effectiveRange}：激光瞄具抬升 + 筹码加成 + 服务端模拟距离截断），
     * 所以狙击枪这类射程筹码照样生效。</p>
     *
     * <p><b>两段会话的扣牌时机</b>：牌只在<b>第二段（地块）</b>选完才 {@link #commitUse}。
     * 所以不能改用 {@link #pickPlayer}——它的回调末尾会立刻 commit，等于「刚选完玩家就扣牌」，
     * 玩家再取消地块选择就白扣一张。这里保持「自己拼候选 + 自己 request」的写法，
     * 第一段不 commit、不播使用动画，第二段选完才 commit（第二段取消 = 牌留着）。</p>
     *
     * <p>A7：改为 {@code public static}，供 {@code card.effect.CardEffects} 的 lambda 调用。</p>
     *
     * @param range 第一段「选玩家」的候选半径（格）；N1 起由调用方显式传 64
     */
    public static boolean pickBarrier(ServerPlayer player, ItemStack stack, Defer defer, boolean boost,
            double range) {
        final String cardId = cardIdOf(stack);
        final Item cardItem = stack.getItem();
        defer.value = true;
        TargetSessions.Pick stage1Pick = (sp, target) -> {
            if (!(target instanceof ServerPlayer tp) || !sp.isAlive() || sp.isRemoved()) {
                return;
            }
            // 第一段确认时先验冷却与持有状态，牌已丢弃时不再弹第二段界面
            if (isCardOnCooldown(sp, locateCard(sp, stack, cardId), cardItem, cardId)) {
                return;
            }
            if (locateCard(sp, stack, cardId) == null) {
                com.besson.dice_game.util.Notify.to(
                        sp, "notice.dice_game.card_gone", 0xFFFF7A7A);
                return;
            }
            java.util.List<TileEffect> effects = new ArrayList<>();
            java.util.List<String> labels = new ArrayList<>();
            for (TileEffect e : TileEffect.all()) {
                effects.add(e);
                labels.add(e.label() + (e.implemented() ? "" : "（未实装）"));
            }
            TargetSessions.requestOptions(sp,
                    "让「" + tp.getScoreboardName() + "」必定触发的地块", labels,
                    (picker, index) -> {
                        if (index < 0 || index >= effects.size()
                                || !picker.isAlive() || picker.isRemoved()) {
                            return;
                        }
                        if (!tp.isAlive() || tp.isRemoved() || tp.hasDisconnected()) {
                            return;
                        }
                        if (isCardOnCooldown(picker, locateCard(picker, stack, cardId), cardItem, cardId)) {
                            return;
                        }
                        ItemStack consumed = consumeCard(picker, stack, cardId);
                        if (consumed.isEmpty()) {
                            com.besson.dice_game.util.Notify.to(
                                    picker, "notice.dice_game.card_gone", 0xFFFF7A7A);
                            return;
                        }
                        UseContext prev = pushUseContext(picker, cardId);
                        try {
                            UseContext ctx = CURRENT_USE.get();
                            ctx.cardAffix = sanitizeCopiedCardAffix(AffixComponent.of(consumed));
                            // role_26 巨力怪神新增被动 B：使用「路障」或「强化路障」效果牌后立刻重置效果牌冷却（复用最高优先级闸门）
                            if (com.besson.dice_game.data.role.TitanSkillAdapter.isTitan(picker)) {
                                requestClearCooldownAfterCommit();
                            }
                            TileEffect effect = effects.get(index);
                            // 第 3 条：1~30 里已被记录成「别的地块」的点位跳过，
                            // 免得同一处既算路障又算定骰记下的地块
                            java.util.List<Integer> free = com.besson.dice_game.tile.DiceMods
                                    .freeBarrierPoints(tp, effect);
                            if (free.isEmpty()) {
                                // 已经没有可用的数字（整段都被记录占满）：这张牌白用
                                commitUse(picker, consumed, true);
                                return;
                            }
                            int left = free.get(picker.getRandom().nextInt(free.size()));
                            boolean placed = com.besson.dice_game.tile.DiceMods
                                    .addBarrier(tp, effect, left, boost);
                            if (!placed) {
                                // 同一数字点位已经被别的路障占着：按「这张牌白用」处理
                                commitUse(picker, consumed, true);
                                return;
                            }
                            playAt(tp, boost ? DiceGameMod.SND_CARD_DETERRENCE
                                    : DiceGameMod.SND_CARD_ROADBLOCK);
                            if (tp != picker) {
                                syncUseFx(tp, boost ? CardDefs.NS + "deterrence" : CardDefs.NS + "roadblock");
                                tp.sendSystemMessage(Component.translatable(
                                        "msg.dice_game.card_barrier_placed",
                                        picker.getDisplayName(),
                                        effect.label(),
                                        Component.translatable(boost
                                                ? "card.dice_game.deterrence.name"
                                                : "card.dice_game.roadblock.name"))
                                        .withStyle(net.minecraft.ChatFormatting.YELLOW));
                            }
                            commitUse(picker, consumed, true);
                        } finally {
                            popUseContext(prev);
                        }
                    });
        };
        if (hasCardAffix(stack, "card_infinite_range")) {
            // 无限射程词条：走无限三集合（KIND_PLAYER_SELF 允许自己、含跨维全部在线玩家）
            TargetRule rule = TargetRule.unlimited(TargetSessions.KIND_PLAYER_SELF,
                    (sp, target) -> target instanceof ServerPlayer);
            TargetSessions.request(player, "选择目标玩家", rule, "card:" + cardId, stage1Pick);
        } else {
            // N1：候选 = 同维度 range 格内玩家（允许自己）
            // N4：射程与其它牌同一口径（激光瞄具抬升 + 筹码/词条加成 + 模拟距离截断）
            double eff = effectiveRangeForCard(player, range, stack);
            java.util.List<ServerPlayer> cands = playersNear(player, true, eff);
            TargetSessions.request(player, "选择目标玩家", cands, eff * eff,
                    TargetSessions.KIND_PLAYER_SELF, "card:" + cardId, stage1Pick);
        }
        return true;
    }

    /**
     * 遥控骰子 / 命运的指引：押 1~6 中的一个点数，每个点数对应一个随机地块（一起显示）。
     *
     * <p>企划：「从 1-6 中选择一个，每个数字对应一个随机地块效果（显示），下次骰点结果为该数字
     * 且必定触发相应地块（此次骰点跳过 12345 项目判定）。」</p>
     *
     * <p>A7：改为 {@code public static}，供 {@code card.effect.CardEffects} 的 lambda 调用。</p>
     */
    public static boolean pickRemote(ServerPlayer player, ItemStack stack, Defer defer, boolean clearCd) {
        java.util.List<TileEffect> effects = new ArrayList<>();
        java.util.List<String> labels = new ArrayList<>();
        // 定向骰点 / 星愿之力最大点数统一为 DiceMods.REMOTE_MAX（6）
        int maxPoints = com.besson.dice_game.tile.DiceMods.REMOTE_MAX;
        // TileEffect.random 用的是 java.util.Random，这里从实体的 RandomSource 借一个种子
        java.util.Random rng = new java.util.Random(player.getRandom().nextLong());
        // 已经记录过的点数沿用旧地块，只有空位才新抽：
        // 否则在下次骰点前反复打开界面，每次都会重掷一遍，看到的 1~6 映射就一直在变
        java.util.Map<Integer, TileEffect> recorded = com.besson.dice_game.tile.DiceMods.table(player);
        // G5：6 个选项之间去重——先把已有记录收进 used，新抽的空位只从没用过的地块里挑。
        // TileEffect 有 12 种、REMOTE_MAX 只有 6，正常情况下一定凑得齐互不相同的地块
        java.util.Set<TileEffect> used = new java.util.HashSet<>();
        for (int i = 1; i <= maxPoints; i++) {
            TileEffect old = recorded.get(i);
            if (old != null) {
                used.add(old);
            }
        }
        for (int i = 0; i < maxPoints; i++) {
            TileEffect e = recorded.get(i + 1);
            if (e == null) {
                e = pickUnused(rng, used);
                recorded.put(i + 1, e);
            }
            effects.add(e);
            used.add(e);
            labels.add((i + 1) + " 点 · " + e.label());
        }
        // 第 3 条：界面一打开就把 1~6 的映射写进玩家数据——取消用牌也不撤销，
        // 之后自然骰点、路障的点位挑选都会认这份记录
        com.besson.dice_game.tile.DiceMods.saveTable(player, effects);
        // 补充裁定：这份记录只吃用于「下一次骰点」，用完即清
        com.besson.dice_game.tile.DiceMods.markTablePending(player);
        final String cardId = cardIdOf(stack);
        final Item cardItem = stack.getItem();
        defer.value = true;
        TargetSessions.requestOptions(player, "选择点数", labels, (sp, index) -> {
            if (index < 0 || index >= effects.size() || !sp.isAlive() || sp.isRemoved()) {
                return;
            }
            if (isCardOnCooldown(sp, locateCard(sp, stack, cardId), cardItem, cardId)) {
                return;
            }
            ItemStack consumed = consumeCard(sp, stack, cardId);
            if (consumed.isEmpty()) {
                com.besson.dice_game.util.Notify.to(
                        sp, "notice.dice_game.card_gone", 0xFFFF7A7A);
                return;
            }
            UseContext prev = pushUseContext(sp, cardId);
            try {
                UseContext ctx = CURRENT_USE.get();
                ctx.cardAffix = sanitizeCopiedCardAffix(AffixComponent.of(consumed));
                int value = index + 1;
                TileEffect effect = effects.get(index);
                com.besson.dice_game.tile.DiceMods.setRemote(sp, value, effect);
                if (clearCd) {
                    playAt(sp, DiceGameMod.SND_CARD_GUIDE);
                    net.neoforged.neoforge.network.PacketDistributor.sendToPlayersTrackingEntityAndSelf(sp,
                            new com.besson.dice_game.net.WorldVfxPayload(
                                    com.besson.dice_game.net.WorldVfxPayload.KIND_WISH_SPIRAL,
                                    sp.getId(), sp.getX(), sp.getY(), sp.getZ()));
                }
                com.besson.dice_game.tile.DiceMods.recordPoint(sp, value, effect);
                if (clearCd) {
                    // ★ 用户 2026-11-17：效果牌自身的重置优先级最高，**必须在 commitUse 之前**占闸门，
                    //   同时预约 commitUse 挂完冷却后立即清零（与「福」「碳酸饮料」同源），
                    //   确保 S2 筹码（美糖/狙击/腰带）与末尾合成器「重置」印记都不会重复触发或误烧。
                    com.besson.dice_game.chip.ChipHooks.occupyResetGate(sp);
                    requestClearCooldownAfterCommit();
                }
                commitUse(sp, consumed, true);
                if (clearCd) {
                    // 兜底幂等清除效果牌冷却 + §162 星愿之力同时清空技能卡主动技能冷却
                    clearCooldown(sp);
                    com.besson.dice_game.combat.RoleSkills.clearCooldown(sp);
                }
            } finally {
                popUseContext(prev);
            }
        });
        return true;
    }

    /**
     * 从所有地块里挑一个还没用过的；全用过则退化为普通随机。
     *
     * <p>G5：{@link TileEffect} 共 12 种，{@code DiceMods.REMOTE_MAX} 只有 6，
     * 所以正常流程下不会走到「全用过」那条兜底分支；它只是防止将来地块种类变少时抛异常。</p>
     */
    private static TileEffect pickUnused(java.util.Random rng, java.util.Set<TileEffect> used) {
        java.util.List<TileEffect> avail = new java.util.ArrayList<>();
        for (TileEffect e : TileEffect.all()) {
            if (!used.contains(e)) {
                avail.add(e);
            }
        }
        if (avail.isEmpty()) {
            return TileEffect.random(rng);
        }
        return avail.get(rng.nextInt(avail.size()));
    }

    /**
     * 已装备的「新人调查员」技能卡（role_19 → 索引 18），没有则 {@link ItemStack#EMPTY}。
     *
     * <p>读的是 {@link com.besson.dice_game.data.RoleEquip#stack}（玩家身上的
     * {@code ROLE_CARD} 附件），也就是「真正装备着的那张卡」——不是背包里随便一张。
     * 卡上带着 {@code ROLE_DATA} 组件，所以养成数据跟着卡走。</p>
     */
    private static ItemStack investigatorCard(ServerPlayer player) {
        if (player == null || equippedCharId(player) != CHAR_INVESTIGATOR) {
            return ItemStack.EMPTY;
        }
        ItemStack card = com.besson.dice_game.data.RoleEquip.stack(player);
        return card == null ? ItemStack.EMPTY : card;
    }

    /**
     * 手上技能卡的 charId；没拿技能卡返回 -1（多数角色被动都靠它判断）。
     *
     * <p><b>口径：0 起算</b>，与 {@link #CHAR_INVESTIGATOR} 等常量、以及
     * {@link com.besson.dice_game.data.RoleCards#id(int)} 一致（0 = {@code role_01}）。</p>
     *
     * <p>{@link com.besson.dice_game.data.RoleEquip#equipped} 返回的是<b>1 起算</b>的编号
     * （0 = 未装备），所以这里减一转换：未装备时 0 → -1，role_01 时 1 → 0。
     * 调用方一律按「0 = role_01」比较，别再写 1 起算的字面量。</p>
     */
    public static int equippedCharId(ServerPlayer player) {
        if (player == null) {
            return -1;
        }
        int equipped = com.besson.dice_game.data.RoleEquip.equipped(player);
        return equipped <= 0 ? -1 : equipped - 1;
    }

    /** 是否装备着「新人调查员」技能卡（= 已装备那张卡的 charId 命中索引 18）。 */
    public static boolean holdsInvestigator(ServerPlayer player) {
        return !investigatorCard(player).isEmpty();
    }

    /**
     * 「新人调查员」技能层数（存在<b>调查员那张技能卡</b>的印记组件上）。
     *
     * <p><b>2026-11-17 迁移完成</b>：旧实现写在玩家 {@code persistentData} 的
     * {@code dice_game_investigator_layers}（跟着人走），现在委托
     * {@link com.besson.dice_game.data.RoleSeals#investigatorLayers}，
     * 层数<b>跟着技能卡走</b>（用户要求「印记跟随技能卡」）。</p>
     *
     * <p><b>方法签名保持不变</b>：{@code card.effect.CardEffects} 的两处调用点
     * （{@code tome} 分支的读与写）零改动。</p>
     *
     * <p>语义：没装备卡时 {@code RoleSeals.get} 返回 0，与旧实现「没这张卡就不加伤」
     * 的判定一致（调用方还额外用 {@link #holdsInvestigator} 兜了一层）。</p>
     */
    public static int investigatorLayers(ServerPlayer player) {
        if (player == null) {
            return 0;
        }
        return com.besson.dice_game.data.RoleSeals.investigatorLayers(player);
    }

    /** 写「新人调查员」技能层数（写回技能卡；没装备卡时静默忽略）。 */
    public static void setInvestigatorLayers(ServerPlayer player, int layers) {
        if (player == null) {
            return;
        }
        com.besson.dice_game.data.RoleSeals.setInvestigatorLayers(player, layers);
    }

    /** 附近的玩家（可选是否含自己），按距离上限筛 */
    private static java.util.List<ServerPlayer> playersNear(ServerPlayer player, boolean includeSelf,
            double range) {
        return com.besson.dice_game.util.Targeting.nearPlayers(player, range, includeSelf);
    }

    // ------------------------------------------------------------------ 选目标

    /**
     * 视线落点（从眼睛沿视线射出，最远 {@code range} 格；打中方块取命中点，否则取最远点）。
     *
     * <p>「彩羽」这类按朝向传送的牌用它；role_20 机械师潜能「传送到视线落点」也复用它
     * （2026-11-19 由 private 改 public，消除机械师侧重复的 clip 实现）。</p>
     */
    public static Vec3 eyeLook(ServerPlayer player, double range) {
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle();
        var hit = player.level().clip(new net.minecraft.world.level.ClipContext(eye,
                eye.add(look.scale(range)), net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE, player));
        return hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS
                ? eye.add(look.scale(range)) : hit.getLocation();
    }

    // ------------------------------------------------------------------ 小工具

    public static void msg(ServerPlayer player, String text) {
        player.displayClientMessage(Component.literal("§d" + text), true);
    }

    /**
     * 豪华大餐：使用者 + 目标 + 使用者 3 米内所有玩家（A7 起供 {@code CardEffects} 调用）。
     */
    public static void feast(ServerPlayer user, ServerPlayer target) {
        // 企划：「对玩家及自身 3 米内玩家」——半径只从使用者身上量，别把目标周围的友军也带上
        List<ServerPlayer> hit = new ArrayList<>();
        hit.add(user);
        if (target != user) {
            hit.add(target);
        }
        for (ServerPlayer p : user.server.getPlayerList().getPlayers()) {
            if (p.distanceToSqr(user) <= 9.0 && !hit.contains(p)) {
                hit.add(p);
            }
        }
        for (ServerPlayer p : hit) {
            com.besson.dice_game.data.role.PandaSkillAdapter.foodEat(p, 6, 0.6f);
            p.heal(4f);
            playAt(p, DiceGameMod.SND_CARD_HEAL);
            spawnHealPlus(p);
            // 新增：生效目标也重播一次这张牌的使用动画并发送聊天栏私人播报（AOE 波及，目标为自己跳过）
            if (p != user) {
                notifyTargetHit(user, p, CardDefs.NS + "feast", true);
                // 握手协议：群体治疗也算「治疗其他玩家」
                com.besson.dice_game.chip.ChipTransfer.onHealOther(user, p);
            }
        }
    }

    /** 在目标周围播撒零碎上浮的绿色 '+' 治疗粒子（回复/美食类效果牌共用）。 */
    public static void spawnHealPlus(net.minecraft.world.entity.LivingEntity target) {
        if (target != null && target.level() instanceof ServerLevel level) {
            level.sendParticles(DiceGameMod.HEAL_PLUS_PARTICLE.get(),
                    target.getX(), target.getY() + target.getBbHeight() * 0.55, target.getZ(),
                    12, target.getBbWidth() * 0.55, target.getBbHeight() * 0.35, target.getBbWidth() * 0.55,
                    0.04);
        }
    }

    /** 随机给一张效果牌或战斗牌（「随机手牌」按全卡池抽，排除 NO_RANDOM） */
    /** 对外入口：筹码「智能手表-对讲机」用 */
    public static void giveRandomPublic(ServerPlayer player) {
        giveRandomCard(player);
    }

    /**
     * 随机发一张效果牌或战斗牌给玩家（A7 起供 {@code CardEffects} 调用）。
     *
     * <p>{@link #giveRandomPublic} 是同一个方法的对外别名，保留给筹码侧不改动。</p>
     */
    public static void giveRandomCard(ServerPlayer player) {
        List<CardDef> pool = CardDefs.randomPool();
        if (pool.isEmpty()) {
            return;
        }
        CardDef def = pool.get(player.getRandom().nextInt(pool.size()));
        giveCard(player, def.id());
    }

    /**
     * 发一张指定 id 的牌；怪力乱神（role_28）手里的路障自动换成强化拒止。
     *
     * <p>P1-A：{@code cardId} <b>可以是裸 path 也可以是完整 id</b>。</p>
     * <ul>
     *   <li>完整 id（{@code "mymod:fireball"} / {@code "dice_game:heal"}）→ 原样查；</li>
     *   <li>裸 path（{@code "heal"}）→ 先按内置卡查（补 {@code dice_game:}）；
     *       内置没有这张 path 时，再按 {@link CardDefs#byPath(String)} 跨命名空间找，
     *       唯一命中就用它 —— 这让附属卡也能被「只写 path」的历史调用点发出来。</li>
     * </ul>
     *
     * <p><b>容错</b>：查不到就静默返回（不抛异常）。客户端/服务端卡牌集合不一致时
     * （附属只在服务端装了、或热重载中），旧行为是拿到 {@code null} 直接 NPE；
     * 现在只是这张牌发不出来。</p>
     */
    /**
     * 清洗被复制卡牌的词条：保留所有原词条条目及槽位上限，但剥离
     * {@code card_next_no_consume}（下次使用不消耗）和 {@code card_infinite_use}（使用次数无限）两条防无限刷词条。
     */
    public static AffixComponent sanitizeCopiedCardAffix(@Nullable AffixComponent raw) {
        if (raw == null || raw.isEmpty()) {
            return raw == null ? AffixComponent.EMPTY : raw;
        }
        List<AffixEntry> kept = new ArrayList<>(raw.entries().size());
        boolean changed = false;
        for (AffixEntry e : raw.entries()) {
            if ("card_next_no_consume".equals(e.affixId()) || "card_infinite_use".equals(e.affixId())) {
                changed = true;
                continue;
            }
            kept.add(e);
        }
        if (!changed) {
            return raw;
        }
        if (kept.isEmpty() && raw.maxSlots() == AffixComponent.DEFAULT_MAX_SLOTS) {
            return AffixComponent.EMPTY;
        }
        return new AffixComponent(raw.maxSlots(), kept);
    }

    public static void giveCard(ServerPlayer player, String cardId) {
        giveCard(player, cardId, AffixComponent.EMPTY);
    }

    /** 发一张指定 id 的牌并写入清洗后的词条组件（供忍者 / 古老典籍 / 备用子弹复制保留原卡词条）。 */
    public static void giveCard(ServerPlayer player, String cardId, @Nullable AffixComponent affix) {
        if (player == null || cardId == null || cardId.isEmpty()) {
            return;
        }
        String id = cardId;
        var holder = DiceGameMod.cardItem(id);
        if (holder == null) {
            // 裸 path 兜底：跨命名空间唯一时用那一张（内置优先已在 cardItem 里试过）
            CardDef def = CardDefs.byPath(CardDef.pathOf(id));
            if (def != null) {
                holder = DiceGameMod.cardItem(def.id());
            }
        }
        if (holder == null) {
            // 客户端与服务端卡牌集合不一致 / 附属已卸载：这张牌发不出来，不崩
            DiceGameMod.LOGGER.debug("[效果牌] 发牌失败，未知卡牌 id：{}", id);
            return;
        }
        ItemStack stack = new ItemStack(holder.get());
        AffixComponent sanitized = sanitizeCopiedCardAffix(affix);
        if (sanitized != null && (!sanitized.isEmpty() || sanitized.maxSlots() > AffixComponent.DEFAULT_MAX_SLOTS)) {
            AffixComponent.set(stack, sanitized);
        }
        // K2：统一走加固后的发物品方法（copy + 检查剩余量 + 清除拾取延迟）
        com.besson.dice_game.tile.TileEffects.give(player, stack);
        // §B1 筹码 S2「获得新卡牌」：健康胶囊（+1 疗愈）、古老典籍（印记）等
        com.besson.dice_game.chip.ability.ChipEngine.dispatch(
                com.besson.dice_game.chip.ability.ChipPhase.S2_CARD_GAIN, player, null);
        // ⚠ role_16 黑市被动不在这里触发：赏金只来自「无中生有」(share_card) 与「购买黑市商店卡」两种事件，
        //   分别由 CardEffects 的 share_card 分支与 ShopManager#buy 显式回调，避免「任何获得卡牌都 +1」。
    }

    /**
     * 骰点结算：风水师（role_21 → 索引 20）的两层骰点被动。
     *
     * <p>企划 153 行注明「骰点包括星斗场第一轮骰点和骰子骰点」，所以：
     * <ul>
     *   <li>地块骰 —— {@code DiceItem#performRoll} 调（双骰两枚都算）；</li>
     *   <li>决斗攻方骰 —— {@code ArenaBattle#rollAttacker} 调；</li>
     *   <li>决斗守方骰 —— {@code ArenaBattle#rollDefender} 调。</li>
     * </ul>
     * 攻守双方骰点都进本入口，潜能「福泽目标的攻守骰都算」才能成立。</p>
     *
     * <p><b>① 被动（骰点者本人是风水师）</b>：骰 6 → 得一张「福」(heal)，骰 1 → 得一张「祸」(damage)。</p>
     *
     * <p><b>② 潜能（骰点者是风水师福泽的目标）</b>：若骰点者 B 持有 A 施加的「福泽」，
     * 且 A 装风水师卡、已突破潜能，则 B 骰 6 → A 得「福」、B 骰 1 → A 得「祸」。
     * owner 查询走 {@link com.besson.dice_game.data.role.FuzeTracker#ownerOf}。</p>
     */
    public static void onDicePoint(ServerPlayer player, int value) {
        if (player == null) {
            return;
        }
        if (value != 6 && value != 1) {
            // 只有 1 / 6 触发（被动与潜能两层都只认这两个点）
            return;
        }

        // ① 被动：骰点者本人装备风水师。
        if (equippedCharId(player) == CHAR_FORTUNE_TELLER) {
            if (value == 6) {
                giveCard(player, CardDefs.NS + "heal");
                msg(player, "风水师 · 骰点 6，获得一张「福」");
            } else if (value == 1) {
                giveCard(player, CardDefs.NS + "damage");
                msg(player, "风水师 · 骰点 1，获得一张「祸」");
            }
        }

        // ①b role_29 收容生物潜能：骰点为 1 时获得 1 层印记（上限 1）。攻守骰 / 地块骰都经本入口。
        if (value == 1) {
            com.besson.dice_game.data.role.ContainmentSkillAdapter.onDicePoint(player, value);
        }

        // ② 潜能：骰点者持有他人施加的福泽 → 给施加者发牌。
        if (value == 6 || value == 1) {
            java.util.UUID ownerId = com.besson.dice_game.data.role.FuzeTracker.ownerOf(player.getUUID());
            if (ownerId != null && player.getServer() != null) {
                ServerPlayer owner = player.getServer().getPlayerList().getPlayer(ownerId);
                // 施加者须装风水师卡（0 起算 index 20）且已突破潜能；施加者不能是骰点者自己
                if (owner != null && owner != player
                        && equippedCharId(owner) == CHAR_FORTUNE_TELLER
                        && com.besson.dice_game.data.RoleState.potential(owner)) {
                    if (value == 6) {
                        giveCard(owner, CardDefs.NS + "heal");
                        msg(owner, "风水师 · 福泽目标骰点 6，获得一张「福」");
                    } else {
                        giveCard(owner, CardDefs.NS + "damage");
                        msg(owner, "风水师 · 福泽目标骰点 1，获得一张「祸」");
                    }
                }
            }
        }
    }
}

