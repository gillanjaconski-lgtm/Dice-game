package com.besson.dice_game.dice;

import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import com.besson.dice_game.DiceGameMod;

/**
 * 骰子：右键掷出 1~10 点，冷却 60 秒。
 *
 * <p>点数通过数据组件 {@code dice_game:dice_value} 保存在物品上，
 * 供后续地块判定（商店 / 岔路 / 筹码 / 保障点 / 随机地块）读取。</p>
 */
public class DiceItem extends Item {

    /** 冷却兜底值：正式 60 秒 = 1200 tick（实际取 Config.DICE_COOLDOWN_TICKS；测试期曾用 20t=1s） */
    public static final int COOLDOWN_TICKS = 1200;
    /** 点数范围 */
    public static final int MIN_VALUE = 1;
    public static final int MAX_VALUE = 10;

    // ---- B4 取证用的只读键名 ----
    // DiceMods 里这两个键是 private，这里按字面量再写一份，**只用于日志打印原始 NBT**，
    // 不参与任何业务判断（业务读值一律走 DiceMods 的公开方法）。
    /** 与 {@code DiceMods.KEY_REMOTE_VALUE} 同名 */
    private static final String DBG_KEY_REMOTE_VALUE = "dice_game_remote_value";
    /** 与 {@code DiceMods.KEY_ROLL_BONUS} 同名 */
    private static final String DBG_KEY_ROLL_BONUS = "dice_game_roll_bonus";

    /**
     * B4 取证：本次会话第几次 {@link #performRoll(ServerPlayer, InteractionHand, boolean, int)}。
     *
     * <p>「定 5 得 3」这种「数字变小」不可能是 +2 造成的，最可能是**一次右键被结算了两次**
     * （疾行格 / 岔路支线里的疾行格 → {@link #rerollAfterApply} 再掷一次，而那时定骰已被
     * {@code TileProgress} 清掉，第二次是普通随机骰）。有了这个序号，日志里一眼就能看出
     * 「5 和 3 是两次不同的骰点」还是「同一次骰点里被改小了」。</p>
     */
    private static final java.util.concurrent.atomic.AtomicLong ROLL_SEQ =
            new java.util.concurrent.atomic.AtomicLong();
    // 疾行和岔路的延时回调按当前玩家实体恢复上一次掷骰的手别。
    private static final java.util.Map<ServerPlayer, InteractionHand> LAST_ROLL_HAND = new java.util.WeakHashMap<>();

    public DiceItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (hasSharedCooldown(player)) {
            return InteractionResultHolder.fail(stack);
        }
        if (level.isClientSide) {
            return InteractionResultHolder.sidedSuccess(stack, true);
        }

        if (player instanceof ServerPlayer sp) {
            performRoll(sp, hand, true, 0);
        }
        return InteractionResultHolder.success(stack);
    }

    private static boolean hasSharedCooldown(Player player) {
        var cooldowns = player.getCooldowns();
        for (Item item : BuiltInRegistries.ITEM) {
            if (item instanceof DiceItem && cooldowns.isOnCooldown(item)) {
                return true;
            }
        }
        return player instanceof ServerPlayer sp && SharedItemCooldowns.restoreDice(sp);
    }

    private static void addSharedCooldown(ServerPlayer sp) {
        int ticks = com.besson.dice_game.Config.i(
                com.besson.dice_game.Config.DICE_COOLDOWN_TICKS, COOLDOWN_TICKS);
        SharedItemCooldowns.startDice(sp, ticks);
    }

    /** 沿用主手语义的掷骰入口。 */
    public static void performRoll(ServerPlayer sp, boolean withCooldown, int depth) {
        performRoll(sp, InteractionHand.MAIN_HAND, withCooldown, depth);
    }

    /**
     * 执行一次完整的掷骰：写点数 → 下发演出 → 地块判定。
     *
     * @param hand         掷骰所用的手
     * @param withCooldown 是否检查并写入冷却（疾行重掷跳过冷却）
     * @param depth        疾行连锁深度（防栈溢出）
     */
    public static void performRoll(ServerPlayer sp, InteractionHand hand,
                                   boolean withCooldown, int depth) {
        if (withCooldown && hasSharedCooldown(sp)) {
            return;
        }

        ItemStack held = sp.getItemInHand(hand);
        LAST_ROLL_HAND.put(sp, hand);
        long seq = ROLL_SEQ.incrementAndGet();
        int value;
        int second = 0;
        boolean remote = com.besson.dice_game.tile.DiceMods.hasRemote(sp);
        DiceGameMod.LOGGER.info("[骰子-开始] #{} 玩家={} 冷却写入={} 连锁深度={} 有定骰={}",
                seq, sp.getName().getString(), withCooldown, depth, remote);
        if (remote) {
            // 遥控骰子：点数固定为押注值，这次不再掷。
            // 「加急加快」的双骰不丢弃——它被存起来留给下一次普通掷骰（用户裁定：
            // 两者同时存在时遥控骰子优先，双骰顺延一次，最多存一份）。
            value = com.besson.dice_game.tile.DiceMods.remoteValue(sp);
            // B4 取证：定骰分支把「读到的值」和「NBT 里躺着的原值」一起打出来。
            // 两者不一致 ⇒ 范围检查把它吃成 0（越界），可以直接定位到 setRemote 写错值。
            int raw = sp.getPersistentData().getInt(DBG_KEY_REMOTE_VALUE);
            DiceGameMod.LOGGER.info("[骰子-定骰] 玩家={} 定骰原始值={} 是否有定骰={} NBT原值={}",
                    sp.getName().getString(), value, remote, raw);
            if (value <= 0) {
                DiceGameMod.LOGGER.warn(
                        "[骰子-定骰] 定骰值越界：NBT={}，合法范围 {}~{}，本次按 0 点继续结算",
                        raw, com.besson.dice_game.tile.DiceMods.REMOTE_MIN,
                        com.besson.dice_game.tile.DiceMods.REMOTE_MAX);
            }
        } else {
            value = roll(sp.getRandom());
            // 急行 / 加急加快：本次使用两枚骰子（点数相加）
            if (com.besson.dice_game.event.EventStatus.hasDoubleDice(sp)) {
                second = roll(sp.getRandom());
                com.besson.dice_game.event.EventStatus.setDoubleDice(sp, false);
                // 加急加快：真正掷出两枚骰子时才给迅捷 II（第 2 条）
                if (com.besson.dice_game.tile.DiceMods.consumeHurryPending(sp)) {
                    sp.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                            net.minecraft.world.effect.MobEffects.MOVEMENT_SPEED, 200, 1));
                }
                com.besson.dice_game.chip.layer.ChipLayerSync.push(sp);
            }
        }
        int total = second > 0 ? value + second : value;
        // B4 取证：所有加成之前的基础值快照（定骰时 value 应等于押注值，second 必为 0）
        DiceGameMod.LOGGER.info("[骰子-中间] 基础值={} 第二骰={} total={} remote={}",
                value, second, total, remote);
        // §135：技能卡的「骰点结果 +N」（定骰不吃这个加成，用户 m13863）
        // 演出单独保留升级词条的原值，不能用封顶后的 total 反推，也不混入主动技能和路障。
        int skillBonus = 0;
        if (!remote) {
            int role = com.besson.dice_game.data.RoleState.roleIndex(sp);
            if (role > 0) {
                int level = com.besson.dice_game.data.RoleState.level(sp);
                int extra = com.besson.dice_game.config.Skills
                        .totals(com.besson.dice_game.config.Skills.kindOf(role), level).diceBonus();
                if (extra > 0) {
                    skillBonus = extra;
                    total = Math.min(MAX_VALUE, total + extra);
                    DiceGameMod.LOGGER.info("[骰子-中间] 技能骰点 +{}（role={} lv={}）→ total={}",
                            extra, role, level, total);
                }
            }
            int sweeperBonus = com.besson.dice_game.data.role.SweeperSkillAdapter.activeDiceBonus(sp);
            if (sweeperBonus > 0) {
                total = Math.min(MAX_VALUE, total + sweeperBonus);
                DiceGameMod.LOGGER.info("[骰子-中间] 清扫机器人主动骰点 +{} → total={}",
                        sweeperBonus, total);
            }
        }
        // 强化拒止：触发之后的下一次骰点点数 +2。
        // B4：定骰同样不吃这个加成（11-08 文档 §8-6：「若用了定骰……最终点数固定为定骰值，不吃 +2」）。
        // 注意 consumeRollBonus 是**消费型**调用，所以整个调用一起放进 !remote：
        // 定骰这一次不消费，那个 +2 原封不动留到下一次普通骰点（顺延语义，
        // 见 Sprint0-1 修复记录 §81.7「+2 的次数类顺延」——那里记为待办，本次落实）。
        if (!remote) {
            int bonus = com.besson.dice_game.tile.DiceMods.consumeRollBonus(sp);
            if (bonus > 0) {
                total = Math.min(MAX_VALUE, total + bonus);
                DiceGameMod.LOGGER.info("[骰子-中间] 强化拒止 +{} → total={}", bonus, total);
            }
        } else {
            // 定骰分支：只读不消费，把「本来会吃掉多少」打出来，方便确认 +2 确实被留下了
            int pending = sp.getPersistentData().getInt(DBG_KEY_ROLL_BONUS);
            if (pending > 0) {
                DiceGameMod.LOGGER.info(
                        "[骰子-中间] 定骰不吃强化拒止 +{}（不消费，留到下次普通骰点）", pending);
            }
        }

        if (held.getItem() instanceof DiceItem) {
            DiceData.setValue(held, Math.min(MAX_VALUE, total));
            if (withCooldown) {
                addSharedCooldown(sp);
            }
            // B4 取证：写进物品组件的值（提示框/Tooltip 显示的就是它，可能与 total 不同）
            DiceGameMod.LOGGER.info("[骰子-中间] #{} 写入物品点数={} total={}",
                    seq, DiceData.getValue(held), total);
        } else {
            DiceGameMod.LOGGER.warn("[骰子-中间] #{} 掷骰手别={}，持有物品（{}）不是骰子，点数组件未写入，total={}",
                    seq, hand, held.getItem(), total);
        }

        ItemStack visualDice = held.getItem() instanceof DiceItem ? held.copyWithCount(1) : ItemStack.EMPTY;
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(sp,
                new DiceRollPayload(value, second, visualDice, skillBonus, total));
        if (second > 0) {
            int sum = value + second;
            var message = Component.translatable("text.dice_game.double_dice", value, second, sum);
            if (total != sum) {
                message.append(Component.literal(" → " + total).withStyle(ChatFormatting.GOLD));
            }
            sp.displayClientMessage(message, true);
        }
        sp.serverLevel().playSound(null, sp.blockPosition(), DiceGameMod.SND_DICE_THROW.get(),
                SoundSource.PLAYERS, 0.9f, 1.0f);
        DiceGameMod.LOGGER.info("[骰子] {} 骰出了 {} 点", sp.getName().getString(), total);
        // 风水师被动：骰点 6 发「福」、骰点 1 发「祸」（企划 153 行，双骰时两枚都算）
        com.besson.dice_game.card.EffectCards.onDicePoint(sp, value);
        // 筹码 S1_DICE（测重压力板 / 动力铁轨）：统一传入最终地块骰点 total（含双骰、技能卡、清扫机器人、强化拒止 +2 及定骰；双骰只派发一次，避免重复累计）
        com.besson.dice_game.chip.ability.ChipEngine.dispatchDice(sp, null, total);
        // role_12 占卜少女被动：地块骰<b>最终点数</b> == 6 → 6 金币（受赏金加成）。
        // ⚠ 判定口径：用 total（含定骰、技能骰点 +N、强化拒止 +2 之后的最终显示值），
        //   即「玩家看到的那个数」。定骰定为 6 也算（字面「骰子点数为 6」）。见适配器类注释。
        if (total == 6) {
            com.besson.dice_game.data.role.FortuneTellerSkillAdapter.onDiceSix(sp);
        }
        if (second > 0) {
            com.besson.dice_game.card.EffectCards.onDicePoint(sp, second);
        }

        boolean reroll = com.besson.dice_game.tile.TileProgress.resolveAndSend(sp, total);
        // B4 取证：疾行会再掷一次，那时定骰已被 TileProgress 清掉 → 第二次是普通随机骰。
        // 用户看到的「定 5 得 3」若正好是两次骰点，这里的两条 [骰子] 日志就是证据。
        DiceGameMod.LOGGER.info("[骰子-中间] #{} 地块判定用点数={} 需要重掷={} 连锁深度={}",
                seq, total, reroll, depth);
        if (reroll && depth < 100) {
            // 疾行重掷：等这一批地块动画的回执结算完再掷。
            // （以前固定 10 tick 就重掷，两批混在队列里会被步号校验挡住，表现就是「重掷后没任何地块效果」）
            rerollAfterApply(sp, hand, depth + 1, 0);
        }
    }

    /**
     * 疾行重掷的延时入口：每 10 tick 看一次，等该玩家的地块批次结算完再掷。
     *
     * <p>为什么要等：地块效果是「先下发动画、等客户端回执、再结算」的队列，
     * 两批混在一起时后一批的步号对不上队首，回执会被丢弃。</p>
     */
    public static void rerollAfterApply(ServerPlayer sp, int depth, int tries) {
        rerollAfterApply(sp, LAST_ROLL_HAND.getOrDefault(sp, InteractionHand.MAIN_HAND), depth, tries);
    }

    private static void rerollAfterApply(ServerPlayer sp, InteractionHand hand, int depth, int tries) {
        // 用户要求：20 tick 看一次，最多等 6 秒（15 轮），超时就不再等、直接掷
        // A12b：这里**确实会重排**，但重排次数有硬上限（tries < 15，约 6 秒后必掷），
        // 队列一定会空，不属于编码规范禁止的「未到期就无限重排」；真正的无界递归已在本批
        // 从 TileApplyQueue 移除（改为截止时间 + tick 巡检）。
        sp.server.tell(new net.minecraft.server.TickTask(20, () -> {
            if (com.besson.dice_game.tile.TileApplyQueue.hasPending(sp) && tries < 15) {
                rerollAfterApply(sp, hand, depth, tries + 1);
                return;
            }
            performRoll(sp, hand, false, depth);
        }));
    }

    /** 掷点：1~10（README/计划文档规定范围） */
    public static int roll(RandomSource random) {
        return MIN_VALUE + random.nextInt(MAX_VALUE - MIN_VALUE + 1);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        int value = DiceData.getValue(stack);
        if (value > 0) {
            tooltip.add(Component.translatable("tooltip.dice_game.dice_value", value)
                    .withStyle(ChatFormatting.GOLD));
        } else {
            tooltip.add(Component.translatable("tooltip.dice_game.dice_idle")
                    .withStyle(ChatFormatting.GRAY));
        }
    }

}
