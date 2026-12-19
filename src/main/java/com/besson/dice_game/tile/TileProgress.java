package com.besson.dice_game.tile;

import java.util.EnumMap;
import java.util.Map;
import java.util.Random;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

import com.besson.dice_game.DiceGameMod;

/**
 * 骰点 → 地块判定 → 执行效果 → 下发客户端展示。
 */
public final class TileProgress {

    private static final String PREFIX = "dice_game_tile_bonus_";
    private static final Random RNG = new Random();

    /**
     * G4：疾行连锁深度（玩家 → 连续重掷次数）。
     *
     * <p>重掷现在由本类在「队列播完」回调里自己发起，{@code DiceItem.performRoll} 的
     * {@code depth < 100} 那道闸门就绕过了（每轮 depth 都从 1 重新开始）。这里补一个同口径的
     * 硬上限：连续 100 次疾行就停手，防止理论上的无限重掷把服务端拖死。
     * 一旦某次骰点没触发疾行，链条自然结束，条目即刻删除。</p>
     */
    private static final Map<java.util.UUID, Integer> HASTE_CHAIN = new java.util.HashMap<>();
    /** 疾行连锁的硬上限（与 {@code DiceItem.performRoll} 的 depth < 100 同口径） */
    private static final int MAX_HASTE_CHAIN = 100;

    private TileProgress() {
    }

    /** G4：玩家下线时清掉疾行连锁计数，避免重进后残留（由 {@code TileTicker} 调用） */
    public static void forgetHasteChain(java.util.UUID id) {
        HASTE_CHAIN.remove(id);
    }

    public static Map<TileType, Integer> load(Player player) {
        Map<TileType, Integer> map = new EnumMap<>(TileType.class);
        var data = player.getPersistentData();
        for (TileType t : TileType.values()) {
            int v = data.getInt(PREFIX + t.name());
            if (v > 0) {
                map.put(t, v);
            }
        }
        return map;
    }

    public static void save(Player player, Map<TileType, Integer> bonus) {
        var data = player.getPersistentData();
        for (TileType t : TileType.values()) {
            data.remove(PREFIX + t.name());
        }
        for (var e : bonus.entrySet()) {
            data.putInt(PREFIX + e.getKey().name(), e.getValue());
        }
    }

    /**
     * 执行一次判定。
     *
     * <p>G4：疾行重掷**不再由调用方处理**。以前这里返回 true，由
     * {@code DiceItem.performRoll} 立刻调 {@code rerollAfterApply} 轮询等队列空——
     * 轮询有 15 轮（6 秒）上限，最后几格是商店/筹码时玩家挑货挑久了，重掷就会在
     * 「地块图片还在播」的时候插进来。现在改成：本方法自己用
     * {@link TileApplyQueue#whenDrained} 挂一个回调，等这一批**全部播完 + 效果全部执行完**
     * 才重掷，与岔路支线 {@code CrossroadSession.advance} 的顺序完全一致。</p>
     *
     * @return 恒为 {@code false}（疾行重掷已在内部排队，调用方不需要再掷）
     */
    public static boolean resolveAndSend(ServerPlayer player, int dice) {
        Map<TileType, Integer> bonus = load(player);
        // ---- 骰点链修正：路障 / 强化拒止 / 定骰 ----
        TileEffect barrierEffect = null;
        boolean barrierHit = false;
        boolean barrierBoost = false;
        int barrierAt = 0;
        java.util.List<DiceMods.Spot> spots = DiceMods.barriers(player);
        if (!spots.isEmpty()) {
            // 所有路障等量递减（差值不变，所以不会互相越过）；先归零的那个生效
            DiceMods.Spot fired = null;
            for (DiceMods.Spot s : spots) {
                if (s.left() - dice <= 0 && (fired == null || s.left() < fired.left())) {
                    fired = s;
                }
            }
            java.util.List<DiceMods.Spot> survivors = new java.util.ArrayList<>();
            for (DiceMods.Spot s : spots) {
                if (s == fired) {
                    continue;
                }
                int left = s.left() - dice;
                if (left <= 0) {
                    // 同一骰点里被先归零者截断：留到下一次骰点的第一格
                    left = 1;
                }
                if (left != s.left()) {
                    // 记录点跟着搬（旧点删掉、新点写上）
                    if (DiceMods.tableEffect(player, s.left()) == s.effect()) {
                        DiceMods.removePoint(player, s.left());
                    }
                    DiceMods.recordPoint(player, left, s.effect());
                }
                survivors.add(new DiceMods.Spot(left, s.effect(), s.boost()));
            }
            DiceMods.storeBarriers(player, survivors);
            if (fired != null) {
                barrierHit = true;
                barrierAt = fired.left();
                barrierEffect = fired.effect();
                barrierBoost = fired.boost()
                        || com.besson.dice_game.data.role.TitanSkillAdapter.isTitan(player);
                if (DiceMods.tableEffect(player, barrierAt) == barrierEffect) {
                    DiceMods.removePoint(player, barrierAt);
                }
                if (barrierBoost) {
                    // 强化拒止：触发之后的下一次骰点点数 +2（普通路障不给）
                    DiceMods.addRollBonus(player, DiceMods.BOOST_BONUS);
                    // 怪力乱神被动：自己触发强化拒止时获得 90 秒迅捷 I + 力量 I
                    // equippedCharId 是 0 起算（0 = role_01），所以比常量而不是比 role_28
                    if (com.besson.dice_game.card.EffectCards.equippedCharId(player)
                            == com.besson.dice_game.card.EffectCards.CHAR_ROUGHHOUSE) {
                        player.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                                net.minecraft.world.effect.MobEffects.MOVEMENT_SPEED, 90 * 20, 0));
                        player.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                                net.minecraft.world.effect.MobEffects.DAMAGE_BOOST, 90 * 20, 0));
                    }
                    // 巨力怪神被动：自身触发强化路障时获得 +2 攻击力 / +2 护甲值持续 60s（1200 tick）
                    if (com.besson.dice_game.data.role.TitanSkillAdapter.isTitan(player)) {
                        com.besson.dice_game.data.role.TitanSkillAdapter.onBarrierBoostTriggered(player);
                    }
                }
                // 第 4 条：路障地块触发时，在玩家自己屏幕上播一次对应的牌
                com.besson.dice_game.card.EffectCards.syncUseFx(player,
                        barrierBoost ? DiceGameMod.CARDS_KEY_DETERRENCE : DiceGameMod.CARDS_KEY_ROADBLOCK);
                    player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                            barrierBoost ? DiceGameMod.SND_CARD_DETERRENCE
                                    : DiceGameMod.SND_CARD_ROADBLOCK,
                            net.minecraft.sounds.SoundSource.PLAYERS, 1.0f, 1.0f);
            }
        }
        TileEffect remoteEffect = DiceMods.remoteEffect(player);
        if (remoteEffect != null) {
            // 无论这次是它生效还是被路障顶掉，遥控骰子都只作用一次
            DiceMods.clearRemote(player);
        }
        // 新骰点开始前取消上一批结算和交互，避免旧目标或岔路会话阻塞本次路径。
        TileApplyQueue.clear(player.getUUID());
        com.besson.dice_game.combat.TargetSessions.cancel(player);
        CrossroadSession.clear(player.getUUID());
        TileResolver.Path path = TileResolver.build(player, dice, RNG);
        TileResolver.Result result = path.result();
        // role_16 黑市掌权人：本次是用「强制商店」标记掷的 → 掷完消费一次（清零），只影响一次骰点。
        if (player.getPersistentData().getInt(
                com.besson.dice_game.data.role.BlackMarketBossAdapter.KEY_FORCE_SHOP) > 0) {
            player.getPersistentData().remove(
                    com.besson.dice_game.data.role.BlackMarketBossAdapter.KEY_FORCE_SHOP);
            DiceGameMod.LOGGER.info("[地块] 黑市掌权人强制商店：{} 本次骰点末格已置为商店（标记消费）",
                    player.getName().getString());
        }
        // C2（Bug 6）：路障把主线截断在 barrierAt 时置位 —— 岔路点必然落在截断之后，这次不再出岔路
        boolean barrierCut = false;
        if (barrierHit && barrierEffect != null && barrierAt >= 1 && barrierAt <= result.hits().size()) {
            // 路障归零：把它自己那个点数换成路障地块，这一格之后的地块全部取消
            java.util.List<TileResolver.Hit> hits = new java.util.ArrayList<>(result.hits());
            hits.set(barrierAt - 1, new TileResolver.Hit(TileType.RANDOM, barrierEffect, false, 0));
            if (hits.size() > barrierAt) {
                hits = hits.subList(0, barrierAt);
            }
            result = new TileResolver.Result(hits, false, 0);
            barrierCut = true;
            DiceGameMod.LOGGER.info("[地块] 路障生效：{}（第 {} 点）", barrierEffect.label(), barrierAt);
        }
        save(player, bonus);

        StringBuilder display = new StringBuilder();
        java.util.List<TileApplyQueue.Pending> pending = new java.util.ArrayList<>();
        boolean reroll = false;

        // C2（Bug 6）：岔路发生时主线地块**一格都不执行**，执行权全部交给岔路支线。
        // 以前主线整条（含岔路点那一格）照常进 pending，岔路支线又单独结算一遍，
        // 于是同一批骰点触发两次（日志实证：[地块] 待结算 1/3 格：问号格 + 岔路选择后 [地块] 触发 问号格）。
        TileResolver.Fork fork = path.fork();
        java.util.List<TileResolver.Hit> hits = result.hits();
        /** 主线里「要展示图片」的格数 */
        int mainShow = hits.size();
        /** 主线地块是否执行效果（出岔路时为 false：只展示，不执行） */
        boolean mainExec = true;
        if (fork != null) {
            if (barrierCut && fork.at() >= hits.size()) {
                // 路障把主线截断在岔路点之前：这一趟根本走不到岔路口，岔路作废
                DiceGameMod.LOGGER.info("[地块] 路障截断在岔路点之前（第 {} 点），本次岔路作废", fork.at());
                fork = null;
            } else {
                // 主线截断到「岔路点之前」：岔路点那一格本身也不结算（它被支线取代）
                mainShow = Math.max(0, fork.at() - 1);
                mainExec = false;
                DiceGameMod.LOGGER.info("[地块] 岔路在第 {} 格 → 主线截断为前 {} 格且不执行，执行权交给支线",
                        fork.at(), mainShow);
            }
        }
        TileResolver.Fork crossroad = fork;
        // 路障截断后只记有效主线。存在岔路时由选路回调提交选中的支线。
        if (mainExec) {
            TileResolver.recordPath(player, hits.stream().map(TileResolver.Hit::effect).toList());
        }

        for (int i = 0; i < hits.size(); i++) {
            TileResolver.Hit hit = hits.get(i);
            String label;
            if (hit.type() == TileType.RANDOM) {
                label = hit.effect().label();
                // G4：只有**真正会触发**的格才播图片。
                // - 最后一格 / 交互类（商店、筹码、抽奖）→ 播图片，图片消失后执行效果；
                // - 其余中途格 → 什么都不做（不播图片、不执行），和岔路支线过滤后「画出来的一定触发」一致；
                // - 岔路作废的格 → 同样不进队列。
                if (i < mainShow && mainExec) {
                    boolean last = i == hits.size() - 1;
                    if (last || isInteractive(hit.effect())) {
                        // 延迟到动画出现之后再执行；fromRandom 供商店格判断「是不是随机地块触发的」
                        pending.add(new TileApplyQueue.Pending(hit.effect(), true));
                        reroll |= hit.effect() == TileEffect.HASTE;
                    }
                }
            } else {
                label = hit.type().label();
            }
            if (display.length() > 0) {
                display.append('\n');
            }
            display.append(label);
            if (hit.fromCrossroad()) {
                display.append("〔岔路 ").append(hit.pass() + 1).append("〕");
            }
        }

        // §84 诊断：这里打一行「会执行 / 共几格」方便核对（G4 起不再有「只展示」的格）
        StringBuilder willRun = new StringBuilder();
        for (TileApplyQueue.Pending p : pending) {
            if (willRun.length() > 0) {
                willRun.append(" | ");
            }
            willRun.append(p.effect().label());
        }
        DiceGameMod.LOGGER.info("[地块] 待结算 执行[{}] / 共 {} 格（G4：中途格不播图片）",
                willRun.length() == 0 ? "无" : willRun.toString(),
                hits.size());

        // 记录表按骰点数字滚动消耗：整次骰点固定消耗 dice 条。
        // （C2：保障点停留逻辑已删，不再有「只消耗到保障点那一格」的分支）
        DiceMods.consumeTable(player, dice);

        // 先排队（§85：排队即开始逐格结算，每格单独下发图标，界面上没关掉就会停住等）
        // §86：骰点产生的批次要等骰子演出播完才开始结算
        if (!pending.isEmpty()) {
            TileApplyQueue.queuePending(player, pending, true);
        }

        DiceGameMod.LOGGER.info("[地块] 骰点 {} → {}", dice, display.toString().replace("\n", " | "));

        // G4：疾行重掷挂在「队列播完」回调上 —— 与支线 CrossroadSession.advance 同序：
        // 播图片 → 图片消失 → 执行效果 → 队列清空后才重掷。
        // 岔路那一批的执行权在支线，支线自己的 advance 会处理它自己的疾行格，这里不重掷。
        if (reroll && crossroad == null) {
            java.util.UUID id = player.getUUID();
            int chain = HASTE_CHAIN.getOrDefault(id, 0);
            if (chain >= MAX_HASTE_CHAIN) {
                DiceGameMod.LOGGER.warn("[地块] 疾行连锁已达上限 {} 次，停止重掷", MAX_HASTE_CHAIN);
                HASTE_CHAIN.remove(id);
            } else {
                HASTE_CHAIN.put(id, chain + 1);
                DiceGameMod.LOGGER.info("[地块] 疾行：已排队，等这一批地块全部播完并执行完再重掷（连锁 {}）",
                        chain + 1);
                TileApplyQueue.whenDrained(player,
                        () -> com.besson.dice_game.dice.DiceItem.rerollAfterApply(player, 1, 0));
            }
        } else {
            // 这一次没触发疾行：连锁结束
            HASTE_CHAIN.remove(player.getUUID());
        }

        // 岔路口：等这批地块动画播完再弹选择界面（§82）
        // C2（Bug 6）：岔路时主线一格都不执行，执行权全部交给支线，同一批骰点不会再触发两次
        if (crossroad != null) {
            TileResolver.Fork opt = crossroad;
            TileApplyQueue.whenIdle(player, () -> CrossroadSession.start(player, opt.options()));
        }
        // 城镇小钱袋：每次地块骰结算完毕触发本维度已加载且归属该玩家的小钱袋产币与经验成长
        com.besson.dice_game.block.CoinBagEvents.onPlayerDiceRoll(player);
        // G4：疾行重掷已经在这里排好队，调用方（DiceItem）不需要再掷一次
        return false;
    }

    /**
     * 中途格也允许触发的「交互类」地块（§84）。
     *
     * <p>三种都要玩家做点什么：商店/筹码要选货、抽奖格要开抽奖界面。
     * 其余地块（治疗、星币、传送、闪电、卡牌、怪物、突击、问号、疾行）只在最后一格生效。</p>
     *
     * <p>§88：岔路支线也用同一套判定——支线里除了最后一格，同样只有这三种会真正触发。</p>
     *
     * <p>C2：抽奖格（原「保障点」）不再有「停留 / 继续移动」询问，它只是普通的界面类地块。</p>
     */
    public static boolean isInteractive(TileEffect effect) {
        return effect == TileEffect.SHOP
                || effect == TileEffect.CHIP
                || effect == TileEffect.LOTTERY;
    }

    /**
     * 立即触发玩家身上最近的一个路障 / 强化路障地块效果（供 role_26 巨力怪神主动技能新增被动 A 调用）。
     *
     * <p>与 {@link #resolveAndSend} 路障触发分支完全同源：消耗最近路障与对应记录点、
     * 结算强化路障加成（含巨力怪神 60s +2 攻/+2 甲及黄圆同步）、播放路障/强化路障牌动画与音效，
     * 并立刻排入 {@link TileApplyQueue}（{@code waitDice = false}，不等骰子演出）。</p>
     *
     * @return 存在路障并已触发则返回 {@code true}
     */
    public static boolean triggerNearestBarrierNow(ServerPlayer player) {
        if (player == null || !player.isAlive() || player.isRemoved()) {
            return false;
        }
        DiceMods.Spot spot = DiceMods.nearestBarrier(player);
        if (spot == null) {
            return false;
        }
        DiceMods.removeBarrier(player, spot);
        if (DiceMods.tableEffect(player, spot.left()) == spot.effect()) {
            DiceMods.removePoint(player, spot.left());
        }
        boolean boost = spot.boost()
                || com.besson.dice_game.data.role.TitanSkillAdapter.isTitan(player);
        if (boost) {
            DiceMods.addRollBonus(player, DiceMods.BOOST_BONUS);
            if (com.besson.dice_game.card.EffectCards.equippedCharId(player)
                    == com.besson.dice_game.card.EffectCards.CHAR_ROUGHHOUSE) {
                player.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                        net.minecraft.world.effect.MobEffects.MOVEMENT_SPEED, 90 * 20, 0));
                player.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                        net.minecraft.world.effect.MobEffects.DAMAGE_BOOST, 90 * 20, 0));
            }
            if (com.besson.dice_game.data.role.TitanSkillAdapter.isTitan(player)) {
                com.besson.dice_game.data.role.TitanSkillAdapter.onBarrierBoostTriggered(player);
            }
        }
        com.besson.dice_game.card.EffectCards.syncUseFx(player,
                boost ? DiceGameMod.CARDS_KEY_DETERRENCE : DiceGameMod.CARDS_KEY_ROADBLOCK);
        player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                boost ? DiceGameMod.SND_CARD_DETERRENCE : DiceGameMod.SND_CARD_ROADBLOCK,
                net.minecraft.sounds.SoundSource.PLAYERS, 1.0f, 1.0f);
        TileApplyQueue.queuePending(player,
                java.util.List.of(new TileApplyQueue.Pending(spot.effect(), true)), false);
        DiceGameMod.LOGGER.info("[地块] 立刻触发路障：{} → {}（原剩余 {} 点，强化={}）",
                player.getName().getString(), spot.effect().label(), spot.left(), boost);
        return true;
    }
}
