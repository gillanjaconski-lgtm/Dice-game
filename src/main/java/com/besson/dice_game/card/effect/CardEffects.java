package com.besson.dice_game.card.effect;

import java.util.HashMap;
import java.util.Map;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.combat.ArenaFreeze;
import com.besson.dice_game.combat.ArenaTargets;
import com.besson.dice_game.combat.TargetSessions;
import com.besson.dice_game.combat.duel.DuelTag;
import com.besson.dice_game.mobeffect.BuffStacks;
import com.besson.dice_game.mobeffect.Marks;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * 效果牌 id → 效果实现的注册表（筹码 {@code ChipAbilities.BY_PHASE} 的同构设计）。
 *
 * <p><b>性能约定</b>：静态块一次性注册，热路径只做一次 {@code HashMap.get}，
 * 不做遍历、不做懒加载（避免首帧卡顿）。预容量 64 覆盖当前 26 张 + 后续扩展。</p>
 *
 * <p>新增一张效果牌 = 这里加一行 {@code register(...)}，不动 {@link EffectCards#apply}
 * 的派发代码、不动 {@code use()} 的结算流程。</p>
 *
 * <p><b>P1-A：键是完整 id</b>。本类的 {@link #register(String, CardEffect)} 与
 * {@link #get(String)} 内部都会把入参经 {@code CardDef.qualify} 规范化，
 * 所以下面静态块里的 {@code register("roadblock", ...)} 裸 path 写法仍然有效
 * （会存成 {@code "dice_game:roadblock"}），而
 * {@code EffectCards.apply} 传进来的完整 id（{@code def.id()}）也能直接命中。</p>
 */
public final class CardEffects {

    /** 预容量 64：当前 26 张，装载因子 0.75 下 48 个才扩容，够用到 48 张牌都不重哈希 */
    private static final Map<String, CardEffect> TABLE = new HashMap<>(64);

    private CardEffects() {
    }

    /**
     * 登记一张效果牌。
     *
     * <p>P1 起由附属模组通过 {@code CardBootstrap.registerEffects()} 桥接调用，
     * 所以这里对「重复 id」不再静默覆盖——覆盖会让「两张牌共用一个 id」这类
     * 错误无声无息，排查时只能靠猜。改为<b>告警但仍覆盖</b>：语义保持不变
     * （后注册的赢），但日志里留痕。</p>
     *
     * <p>P1-A：入参可以是裸 path（补成 {@code dice_game:<path>}）或完整 id。</p>
     */
    public static void register(String cardId, CardEffect effect) {
        if (cardId == null || cardId.isEmpty() || effect == null) {
            return;
        }
        String key = com.besson.dice_game.card.CardDef.qualify(cardId);
        CardEffect prev = TABLE.put(key, effect);
        if (prev != null) {
            DiceGameMod.LOGGER.warn("[效果牌] id 重复登记，后者覆盖前者：{}", key);
        }
    }

    /**
     * 注销一张效果牌（附属模组热重载 / 条件加载用）。
     *
     * @return 被移除的实现；没有则 {@code null}
     */
    public static CardEffect unregister(String cardId) {
        return cardId == null || cardId.isEmpty()
                ? null : TABLE.remove(com.besson.dice_game.card.CardDef.qualify(cardId));
    }

    /** 查表；未注册返回 {@code null}（调用方按「未生效」处理）。 */
    public static CardEffect get(String cardId) {
        return cardId == null || cardId.isEmpty()
                ? null : TABLE.get(com.besson.dice_game.card.CardDef.qualify(cardId));
    }

    /** 已登记张数（仅供调试 / 启动自检，热路径不调用）。 */
    public static int size() {
        return TABLE.size();
    }

    static {
        // ================================================================
        // 一、需要选目标（走 TargetSessions 服务端会话，选完才扣牌）
        // ================================================================

        // 路障：先选 64 格内的玩家（不含自己），再让该玩家必定触发自选地块；
        // 被放者 1~30 点内多次骰点后必定触发。
        // role_26 巨力怪神被动②：自身使用的「路障」效果变为「强化路障（强化拒止）」
        //   → 传 boost=true（下次骰点 +2）。别人仍传 false（普通路障）。
        register("roadblock", (player, stack, defer) ->
                EffectCards.pickBarrier(player, stack, defer,
                        com.besson.dice_game.data.role.TitanSkillAdapter.isTitan(player), 64.0));

        // 强化拒止：同路障，触发后下次骰点 +2
        register("deterrence", (player, stack, defer) ->
                EffectCards.pickBarrier(player, stack, defer, true, 64.0));

        // 遥控骰子：押 1~6，下次骰点固定并必定触发对应地块
        register("dice_point", (player, stack, defer) ->
                EffectCards.pickRemote(player, stack, defer, false));

        // 命运的指引：同遥控骰子 + 清空效果牌冷却
        register("wish", (player, stack, defer) ->
                EffectCards.pickRemote(player, stack, defer, true));

        // 加急加快：下两枚骰子 + 掷双骰时给迅捷 II
        register("extra_dice", (player, stack, defer) ->
                EffectCards.pickPlayerUnlimited(player, stack, defer, "选择目标", true, t -> {
                    com.besson.dice_game.event.EventStatus.setDoubleDice(t, true);
                    // 迅捷 II 不在这里给：玩家要求触发点是「真的骰两枚骰子」的那一刻
                    com.besson.dice_game.tile.DiceMods.setHurryPending(t, true);
                    com.besson.dice_game.chip.layer.ChipLayerSync.push(t);
                }, "附近没有可选的玩家"));

        // 福：全体玩家（含自己），治疗 2 生命，并立刻重置自己的效果牌冷却。
        //
        // ⚠ 重置冷却必须放在 onPick 回调里（选完目标、治疗生效之后）：
        //   heal 是「选目标」牌，牌本身在 commitUse 时才挂冷却（EffectCards#commitUse → startCooldown），
        //   而 commitUse 是在 pickPlayer 回调末尾才调的，所以若在回调里先清、commitUse 又挂上，等于没清。
        //   因此走 EffectCards.clearCdAfterCommit 这条「commitUse 挂完冷却之后立刻清」的现成机制 ——
        //   与「命运的指引」(wish) 同源（见 EffectCards#commitUse :155-158）。这是项目里唯一「重置自身
        //   效果牌冷却」的统一入口，避免与潮涌引擎印记 / 支援口香糖抢闸门。置位由 pickPlayer 的回调负责，
        //   真正清的动作交给 commitUse，保证「挂冷却 → 清冷却」的顺序正确。
        register("heal", (player, stack, defer) ->
                EffectCards.pickPlayerUnlimited(player, stack, defer, "选择治疗目标", true, t -> {
                    t.heal(2f);
                    EffectCards.playAt(t, DiceGameMod.SND_CARD_HEAL);
                    EffectCards.spawnHealPlus(t);
                    // 描述：治疗 2 生命并立刻重置自己的效果牌冷却（重置的是使用者自己，不是目标）
                    EffectCards.requestClearCooldownAfterCommit();
                }, "没有可选的治疗目标"));

        // 祸：16 米内任意生物，1 星斗伤害
        register("damage", (player, stack, defer) ->
                EffectCards.pickEntity(player, stack, defer, "选择目标", 16.0,
                        TargetSessions.KIND_ANY, t -> {
                            EffectCards.hit(player, t, 1);
                            EffectCards.playAt(t, SoundEvents.PLAYER_ATTACK_WEAK);
                        }));

        // 豪华大餐：目标 + 自己 3 米内玩家
        register("feast", (player, stack, defer) ->
                EffectCards.pickPlayerUnlimited(player, stack, defer, "选择开饭位置", true,
                        t -> EffectCards.feast(player, t), "附近没有可选的玩家"));

        // 无中生有：双方各得 1 张手牌（全体玩家含自己）
        register("share_card", (player, stack, defer) ->
                EffectCards.pickPlayerUnlimited(player, stack, defer, "选择交换对象", true, t -> {
                    EffectCards.giveRandomCard(player);
                    if (t != player) {
                        EffectCards.giveRandomCard(t);
                    }
                    // role_16 黑市被动来源 A：「无中生有」双方各得 1 卡 → 黑市是其中一方时 +1 赏金。
                    com.besson.dice_game.data.role.BlackMarketBossAdapter.onShareCardGained(player, t);
                }, "附近没有可选的玩家"));

        // 支援：传送到目标玩家
        // 2026-11-16：改「起 → 延迟 1 秒 → 传送 → 落」，与传送格 / 拥挤通道 / 突袭格一致
        register("warp", (player, stack, defer) ->
                EffectCards.pickPlayerUnlimited(player, stack, defer, "选择传送目标", false, t -> {
                    // 落点按「选人那一刻」算：先校验安全落点（原位或 Y±8 回退），再通过 beforeTeleport
                    // 在 1 秒后复验非决斗/非冻结与落点安全空间，避免把使用者传进墙内、岩浆或虚空。
                    if (DuelTag.isDueling(player) || ArenaFreeze.isFrozen(player.getUUID())) {
                        player.displayClientMessage(Component.literal("§c决斗或冻结状态下无法传送"), true);
                        return;
                    }
                    ServerLevel destLevel = t.serverLevel();
                    Vec3 safePos = findSafeWarpPos(player, destLevel, t.position());
                    if (safePos == null) {
                        player.displayClientMessage(
                                Component.literal(com.besson.dice_game.data.Lang.t("text.dice_game.tileeffects.10")),
                                true);
                        return;
                    }
                    final double destX = safePos.x;
                    final double destY = safePos.y;
                    final double destZ = safePos.z;
                    com.besson.dice_game.tile.TeleportQueue.schedule(player, destLevel,
                            destX, destY, destZ, player.getYRot(), player.getXRot(),
                            (p, dest) -> {
                                if (DuelTag.isDueling(p) || ArenaFreeze.isFrozen(p.getUUID())) {
                                    p.displayClientMessage(Component.literal("§c决斗或冻结状态下已取消传送"), true);
                                    return false;
                                }
                                if (!isSafeWarpPos(p, dest, destX, destY, destZ)) {
                                    p.displayClientMessage(
                                            Component.literal(com.besson.dice_game.data.Lang.t("text.dice_game.tileeffects.10")),
                                            true);
                                    return false;
                                }
                                return true;
                            }, null);
                }, "本维度没有其他玩家"));
        // 对怪板砖：6 米内生物 5 星斗伤害
        register("destroy", (player, stack, defer) ->
                EffectCards.pickEntity(player, stack, defer, "选择目标", 6.0,
                        TargetSessions.KIND_ANY, t -> {
                            EffectCards.hit(player, t, 5);
                            EffectCards.playAt(t, DiceGameMod.SND_CARD_BRICK);
                        }));

        // 对怪激光：10 米内生物 3 星斗伤害（命中处红色信标光柱 + 粗细抖动）
        register("laser", (player, stack, defer) ->
                EffectCards.pickEntity(player, stack, defer, "选择目标", 10.0,
                        TargetSessions.KIND_ANY, t -> {
                            EffectCards.hit(player, t, 3);
                            EffectCards.playAt(t, DiceGameMod.SND_CARD_LASER);
                            EffectCards.spawnLaserBeam(t);
                        }));

        // 轨道炮：8 米内生物 6 星斗伤害（命中处红色信标光柱 + 粗细抖动）
        register("railgun", (player, stack, defer) ->
                EffectCards.pickEntity(player, stack, defer, "选择目标", 8.0,
                        TargetSessions.KIND_ANY, t -> {
                            EffectCards.hit(player, t, 6);
                            EffectCards.playAt(t, DiceGameMod.SND_CARD_RAILGUN);
                            EffectCards.spawnLaserBeam(t);
                        }));

        // TNT（原烟花火箭/定向爆破）：10 米内生物为中心，3 米半径 4 伤害，命中演出为原版 TNT 爆炸粒子与音效（不破坏方块）
        register("demolition", (player, stack, defer) ->
                EffectCards.pickEntity(player, stack, defer, "选择爆心", 10.0,
                        TargetSessions.KIND_ANY, t -> {
                            for (LivingEntity e : t.level().getEntitiesOfClass(LivingEntity.class,
                                    t.getBoundingBox().inflate(3.0),
                                    e -> e != player && e != t && ArenaTargets.isHarmableBy(player, e))) {
                                EffectCards.hit(player, e, 4);
                                if (e instanceof ServerPlayer ep) {
                                    EffectCards.notifyTargetHit(player, ep, "demolition", true);
                                }
                            }
                            if (ArenaTargets.isHarmableBy(player, t)) {
                                EffectCards.hit(player, t, 4);
                                if (t instanceof ServerPlayer tp && tp != player) {
                                    EffectCards.notifyTargetHit(player, tp, "demolition", true);
                                }
                            }
                            EffectCards.playTntExplosion(t);
                        }));

        // 活体书页：(2+技能层数) 伤害 + 1 层标记（8 米）
        register("tome", (player, stack, defer) ->
                EffectCards.pickEntity(player, stack, defer, "选择目标", 8.0,
                        TargetSessions.KIND_ANY, t -> {
                            // 技能层数写在技能卡的 ROLE_DATA 里（不是玩家数据）：没拿这张卡时恒为 0
                            boolean investigator = EffectCards.holdsInvestigator(player);
                            int skill = investigator ? EffectCards.investigatorLayers(player) : 0;
                            EffectCards.hit(player, t, 2 + skill);
                            Marks.add(player, t, 1);
                            EffectCards.playAt(t, SoundEvents.PLAYER_ATTACK_WEAK);
                            if (investigator) {
                                EffectCards.setInvestigatorLayers(player, skill + 1);
                            }
                        }));

        // 碳酸饮料：任意玩家回 2 生命 1 饱食，解除「猝死」，并立刻重置自己的效果牌冷却
        register("soda", (player, stack, defer) ->
                EffectCards.pickPlayerUnlimited(player, stack, defer, "选择目标", true, t -> {
                    t.heal(2f);
                    com.besson.dice_game.data.role.PandaSkillAdapter.foodEat(t, 1, 0.5f);
                    t.removeEffect(DiceGameMod.MODIFICATION);
                    EffectCards.playAt(t, DiceGameMod.SND_CARD_HEAL);
                    EffectCards.spawnHealPlus(t);
                    // 描述：使用后重置效果牌冷却（与「福」「星愿之力」同源，由 commitUse 占闸门并清冷却）
                    EffectCards.requestClearCooldownAfterCommit();
                }, "附近没有可选的玩家"));

        // 雪糕：只对「猝死」中的玩家——续 90 秒 + 90 秒「浑身是劲」（C4 重做）
        register("icecream", (player, stack, defer) ->
                EffectCards.pickPlayerUnlimited(player, stack, defer, "选择猝死中的玩家", true,
                        t -> t.hasEffect(DiceGameMod.MODIFICATION), t -> {
                            MobEffectInstance mod = t.getEffect(DiceGameMod.MODIFICATION);
                            int dur = (mod == null ? 0 : mod.getDuration()) + 90 * 20;
                            t.addEffect(new MobEffectInstance(
                                    DiceGameMod.MODIFICATION, dur, 0, false, false, true));
                            // 恢复 2 饱食度 2 生命：企划原文有，用户重做时没提，保留
                            com.besson.dice_game.data.role.PandaSkillAdapter.foodEat(t, 2, 1.0f);
                            t.heal(2f);
                            // 叠满不再播提示（用牌不播字幕：叠满只是不再加层）
                            BuffStacks.add(t, BuffStacks.KEY_VIGOR, BuffStacks.VIGOR_TICKS);
                            EffectCards.playAt(t, DiceGameMod.SND_CARD_BUFF);
                            EffectCards.spawnHealPlus(t);
                        }, "附近没有猝死中的玩家"));

        // 能量套餐：10 米内任意玩家回 1 生命 + 获得 180 秒「猝死」
        register("energy_combo", (player, stack, defer) ->
                EffectCards.pickPlayer(player, stack, defer, "选择 10 米内的玩家", true, 10.0, t -> {
                    t.heal(1f);
                    com.besson.dice_game.data.role.PandaSkillAdapter.foodEat(t, 0, 0.0f);
                    t.addEffect(new MobEffectInstance(
                            DiceGameMod.MODIFICATION, 180 * 20, 0, false, false, true));
                    EffectCards.playAt(t, DiceGameMod.SND_CARD_BUFF);
                    EffectCards.spawnHealPlus(t);
                }, "10 米内没有可选的玩家"));

        // 狂暴：可对自己；每份攻击 +3 / 受伤 +1，60 秒（可叠 15 份，§66）
        register("rage", (player, stack, defer) ->
                EffectCards.pickPlayer(player, stack, defer, "选择目标（可对自己）", true, t -> {
                    EffectCards.playAt(t, DiceGameMod.SND_CARD_BUFF);
                    // 叠满不再播提示（用牌不播字幕）
                    BuffStacks.add(t, BuffStacks.KEY_RAGE, BuffStacks.RAGE_TICKS);
                }, "附近没有可选的玩家"));

        // 是他干的（罪证指认）：指定 64 米内玩家 2 伤害 + 永久「是他干的」
        register("framed", (player, stack, defer) ->
                EffectCards.pickPlayer(player, stack, defer, "选择栽赃对象", false, 64.0, t -> {
                    EffectCards.hit(player, t, 2);
                    t.addEffect(new MobEffectInstance(DiceGameMod.FRAMED,
                            MobEffectInstance.INFINITE_DURATION, 0, false, true));
                }, "附近没有其他玩家"));

        // ================================================================
        // 二、即点即用（不需要选目标，返回 true = 已生效）
        // ================================================================

        // 饱腹：5 饱食度 + 6.0 饱和度 + 4 生命（与原版面包一致：nutrition 5 / saturationModifier 0.6）
        register("burger", (player, stack, defer) -> {
            com.besson.dice_game.data.role.PandaSkillAdapter.foodEat(player, 5, 0.6f);
            player.heal(4f);
            EffectCards.playAt(player, DiceGameMod.SND_CARD_HEAL);
            EffectCards.spawnHealPlus(player);
            return true;
        });

        // 小食：2 饱食度 + 0.4 饱和度 + 2 生命（与原版曲奇一致：nutrition 2 / saturationModifier 0.1）
        register("donut", (player, stack, defer) -> {
            com.besson.dice_game.data.role.PandaSkillAdapter.foodEat(player, 2, 0.1f);
            player.heal(2f);
            EffectCards.playAt(player, DiceGameMod.SND_CARD_HEAL);
            EffectCards.spawnHealPlus(player);
            return true;
        });

        // 方向抉择：获得「方向抉择」buff（创造飞行 6 秒）
        register("free_choice", (player, stack, defer) -> {
            player.addEffect(new MobEffectInstance(DiceGameMod.FLIGHT, 6 * 20, 0, false, true));
            return true;
        });

        // 以毒攻毒：自伤 4，生命恢复 I 12 秒
        register("poison_heal", (player, stack, defer) -> {
            player.hurt(player.damageSources().magic(), 4f);
            player.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 12 * 20, 0));
            EffectCards.spawnHealPlus(player);
            return true;
        });

        // 岿然不动：护甲 +12，120 秒
        register("immovable", (player, stack, defer) -> {
            player.addEffect(new MobEffectInstance(DiceGameMod.IMMOVABLE, 120 * 20, 0, false, false, true));
            EffectCards.playAt(player, DiceGameMod.SND_CARD_BUFF);
            return true;
        });

        // 王之力：自伤 4；每份伤害 +5，150 秒（可叠 15 份，§66）
        register("kings_power", (player, stack, defer) -> {
            player.hurt(player.damageSources().magic(), 4f);
            EffectCards.playAt(player, DiceGameMod.SND_CARD_BUFF);
            // 叠满不再播提示（用牌不播字幕）
            BuffStacks.add(player, BuffStacks.KEY_KINGS, BuffStacks.KINGS_TICKS);
            return true;
        });

        // 呼啸摩托：对自己使用，召唤 lite 摩托 50s。
        //   若已骑着技能卡摩托(full)或 lite 摩托 → 不新召，改为「现有坐骑剩余时长 +50s」（等量增加）。
        register("howling_moto", (player, stack, defer) ->
                com.besson.dice_game.card.effect.HowlingMotoEffect.apply(player));

        // role_30 锦鲤·主动给的「酒」：即时生效牌（无选目标）。
        // 文案（角色升级文案.txt 锦鲤段）：「酒」：恢复 2 饱食度，2 生命，获得 30s 力量 2 和迅捷 2。
        //   · 饱食度走项目内食物的统一写法 PandaSkillAdapter.foodEat（与 burger/donut 同口径）；
        //   · 生命 player.heal(2)；
        //   · 力量 2 = DAMAGE_BOOST amplifier 1（文案「2」= 等级 II），迅捷 2 = MOVEMENT_SPEED amplifier 1；
        //   · 30s = 600 tick。
        // ⚠ 被动「每次使用『酒』获得 1 层龙鳞」<b>不在这里</b>加：本方法 apply 只算「牌效果」，
        //   「真的用掉这张牌」的唯一汇合点是 EffectCards#commitUse（见其内锦鲤接线），
        //   在那里加层才能保证「获得牌」不加、只有「使用牌」才加。
        register("wine", (player, stack, defer) -> {
            com.besson.dice_game.data.role.PandaSkillAdapter.foodEat(player, 2, 1.0f);
            player.heal(2f);
            player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 30 * 20, 1, false, true, true));
            player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 30 * 20, 1, false, true, true));
            // 酒葫芦/酒：使用后获得 1 层反击，并回复 2 方块值
            com.besson.dice_game.data.Counters.add(player, 1);
            com.besson.dice_game.chip.layer.LayerStore.add(
                    player, com.besson.dice_game.chip.layer.LayerKind.BLOCK, 2);
            com.besson.dice_game.chip.layer.ChipLayerSync.push(player);
            EffectCards.playAt(player, DiceGameMod.SND_CARD_BUFF);
            EffectCards.spawnHealPlus(player);
            return true;
        });

        // 谜之炖菜（美食）：对 64 米内玩家（含自己）使用；使用前生命 <50% 回 5 血否则回 2 血，恢复 6 饱食度/0.6 饱和度（联动好吃熊猫）
        register("suspicious_stew", (player, stack, defer) ->
                EffectCards.pickPlayer(player, stack, defer, "选择目标（64 米内）", true, 64.0, t -> {
                    boolean belowHalf = t.getHealth() * 2.0F < t.getMaxHealth();
                    t.heal(belowHalf ? 5.0F : 2.0F);
                    com.besson.dice_game.data.role.PandaSkillAdapter.foodEat(t, 6, 0.6f);
                    EffectCards.playAt(t, DiceGameMod.SND_CARD_HEAL);
                    EffectCards.spawnHealPlus(t);
                    if (t != player) {
                        com.besson.dice_game.chip.ChipTransfer.onHealOther(player, t);
                    }
                }, "附近没有可选的玩家"));

        // 喷溅型力量药水（增益）：对 64 米内玩家（含自己）使用；使目标 3 米内所有存活玩家获得 120s 鼓舞（+2 攻击，9 槽）
        register("splash_strength", (player, stack, defer) ->
                EffectCards.pickPlayer(player, stack, defer, "选择目标（64 米内）", true, 64.0, t -> {
                    if (t.level() instanceof net.minecraft.server.level.ServerLevel sl) {
                        sl.playSound(null, t.getX(), t.getY(), t.getZ(),
                                net.minecraft.sounds.SoundEvents.SPLASH_POTION_BREAK,
                                net.minecraft.sounds.SoundSource.PLAYERS, 1.0F, 1.0F);
                        for (net.minecraft.server.level.ServerPlayer p : sl.players()) {
                            if (p.isAlive() && p.distanceToSqr(t) <= 9.0D) {
                                BuffStacks.add(p, BuffStacks.KEY_INSPIRE, BuffStacks.INSPIRE_TICKS);
                                EffectCards.playAt(p, DiceGameMod.SND_CARD_BUFF);
                                if (p != player) {
                                    EffectCards.notifyTargetHit(player, p, "splash_strength", true);
                                }
                            }
                        }
                    }
                }, "附近没有可选的玩家"));

        // 定向突击（功能）：对 16 米内生物使用，复用突袭格安全传送与清除 60s 单目标决斗冷却
        register("targeted_assault", (player, stack, defer) ->
                EffectCards.pickEntity(player, stack, defer, "选择目标（16 米内）", 16.0,
                        TargetSessions.KIND_ANY, t -> com.besson.dice_game.tile.TileEffects.assaultEntity(player, t)));
    }

    /** 寻找「支援」牌的安全落点：优先目标原坐标，不安全时在 Y 轴 ±8 格内搜索安全落脚点，均不可用返回 null。 */
    private static Vec3 findSafeWarpPos(ServerPlayer player, ServerLevel level, Vec3 origin) {
        if (origin == null || level == null) {
            return null;
        }
        if (isSafeWarpPos(player, level, origin.x, origin.y, origin.z)) {
            return origin;
        }
        BlockPos center = BlockPos.containing(origin.x, origin.y, origin.z);
        for (int dy = 1; dy <= 8; dy++) {
            BlockPos up = center.above(dy);
            if (isSafeWarpPos(player, level, up.getX() + 0.5D, up.getY(), up.getZ() + 0.5D)) {
                return new Vec3(up.getX() + 0.5D, up.getY(), up.getZ() + 0.5D);
            }
            BlockPos down = center.below(dy);
            if (isSafeWarpPos(player, level, down.getX() + 0.5D, down.getY(), down.getZ() + 0.5D)) {
                return new Vec3(down.getX() + 0.5D, down.getY(), down.getZ() + 0.5D);
            }
        }
        return null;
    }

    /** 校验落点是否已加载、位于世界边界与建筑高度内、无碰撞卡墙、非岩浆且脚下有安全支撑（防虚空）。 */
    private static boolean isSafeWarpPos(ServerPlayer player, ServerLevel level, double x, double y, double z) {
        if (player == null || level == null
                || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return false;
        }
        BlockPos feet = BlockPos.containing(x, y, z);
        if (level.isOutsideBuildHeight(feet) || level.isOutsideBuildHeight(feet.above())
                || !level.hasChunkAt(feet) || !level.isLoaded(feet)
                || !level.getWorldBorder().isWithinBounds(feet)) {
            return false;
        }
        AABB box = player.getDimensions(Pose.STANDING).makeBoundingBox(new Vec3(x, y, z));
        if (!level.noCollision(player, box)) {
            return false;
        }
        if (level.getFluidState(feet).is(FluidTags.LAVA)
                || level.getFluidState(feet.above()).is(FluidTags.LAVA)) {
            return false;
        }
        int minY = Math.max(level.getMinBuildHeight(), feet.getY() - 3);
        for (int cy = feet.getY() - 1; cy >= minY; cy--) {
            BlockPos below = new BlockPos(feet.getX(), cy, feet.getZ());
            if (level.getFluidState(below).is(FluidTags.LAVA)) {
                return false;
            }
            if (!level.getBlockState(below).getCollisionShape(level, below).isEmpty()
                    || level.getFluidState(below).is(FluidTags.WATER)) {
                return true;
            }
        }
        return false;
    }
}
