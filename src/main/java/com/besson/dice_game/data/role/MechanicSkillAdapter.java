package com.besson.dice_game.data.role;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.card.CardItem;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.combat.duel.DuelTag;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleSeals;
import com.besson.dice_game.data.RoleState;

/**
 * role_20 机械师：三层技能全实装（2026-11-19）。
 *
 * <h2>文案 {@code 角色升级文案.txt:106-109}</h2>
 * <pre>
 * 机械师：
 * 主动：清空背包内的所有战斗牌并对自身24米内非自身的随机目标实施轰炸。轰炸初始伤害为3，次数为1，
 *      轰炸间隔0.6s。清空的战斗牌数量每有2张则增加1轰炸次数（向下取整），每有3累计能量消耗使轰炸伤害增加1（向上取整）。
 * 被动：自身受到的爆炸伤害-50%，若自身快捷栏内有空位，则获得1张随机卡牌，冷却90s。
 * 潜能突破：主动技能轰炸前先将自己传送至视线10米内指定位置，然后开始轰炸。本次轰炸次数≥4时获得一张
 *          ”激光冲击“并使主动技能的初始伤害永久+1。
 * </pre>
 *
 * <p><b>冷却</b>：文案 L47「技能卡主动技能默认冷却 120s」，机械师不在例外名单
 * （枪匠/老板娘 90s、清扫机器人 150s）→ {@link Skills#cooldownOf}(20) = <b>120s</b>。</p>
 *
 * <h2>主动：清战斗牌 → 分次轰炸</h2>
 * <p>口径（用户第 1/2/3 条确认）：</p>
 * <ol>
 *   <li><b>战斗牌</b> = {@code CardKind.ATTACK} + {@code CardKind.DEFENSE}（能打的牌，不含效果牌）。
 *       用 {@link CardItem#def()}{@code .isAttack()} / {@code isDefense()} 判定。</li>
 *   <li><b>累计能量消耗</b> = 被清空战斗牌的 {@code def().cost()} <b>总和</b>。</li>
 *   <li><b>每发随机选一个</b>目标（自身 24 格内非自身活体）—— 由 {@link MechanicBombardment}
 *       在<b>每一发执行时</b>重新随机（见其类注释）。</li>
 * </ol>
 * <p>次数：{@code 1 + floor(count / 2)}；伤害：{@code 3 + ceil(energy / 3) + 永久加成}。</p>
 * <p>清空战斗牌：遍历 {@code player.getInventory().items}，把命中格子的整堆 {@code setEmpty()}
 * （战斗牌按「一张一个格子」堆叠上限即 1，直接清空即可；用 {@code shrink} 到 0 与 {@code setEmpty} 等价，
 * 这里统一 {@code setEmpty} 再 {@code inventory.setChanged()}）。
 * <b>战斗牌不带需保留的组件数据</b>（印记只挂技能卡/筹码，不挂战斗牌），清空即丢弃无副作用。</p>
 *
 * <h2>潜能：先传送 → 次数≥4 得激光冲击 + 永久伤 +1</h2>
 * <ul>
 *   <li><b>传送</b>：复用 {@link EffectCards#eyeLook}（视线落点射线，与「彩羽」同源；2026-11-19 已改 public 供复用），落点保持当前朝向
 *       {@code player.teleportTo(level, x, y, z, yRot, pitch)}。</li>
 *   <li><b>次数 ≥ 4</b>：给一张 {@code dice_game:railgun}（{@link DiceGameMod#CARDS_KEY_RAILGUN}），
 *       并把 {@link RoleSeals#KEY_MECHANIC_INITIAL_DMG} +1（永久无上限，物理闸 {@link RoleSeals#MAX_LAYERS}）。</li>
 * </ul>
 *
 * <h2>轰炸队列</h2>
 * <p>由 {@link MechanicBombardment}（{@code ServerTickEvent.Post} 巡检）非阻塞地分次执行，
 * 每发重新随机目标、星斗伤害 + 爆炸特效。</p>
 */
public final class MechanicSkillAdapter implements RoleSkill {

    /** 机械师在 {@code RoleCards} 里的编号（1 起算），与 {@code Skills} 配置键同源 */
    public static final int ROLE_MECHANIC = 20;

    /** 轰炸半径（格） */
    public static final int BOMB_RADIUS = 24;

    /** 初始伤害（+ 永久加成） */
    public static final int BOMB_BASE_DMG = 3;

    /** 0.6s = 12 tick 一发 */
    public static final int BOMB_INTERVAL_TICKS = 12;

    /** 每 2 张战斗牌 +1 次数（向下取整） */
    public static final int PERFECT_TABLE_CARDS = 2;

    /** 每 3 累计能量 +1 伤害（向上取整） */
    public static final int PERFECT_ENERGY = 3;

    /** 次数 ≥4 得激光冲击 */
    public static final int LASER_THRESHOLD = 4;

    /** 被动②随机卡冷却 60s（tick）。用户 2026-11-19 由 90s 改为 60s。 */
    public static final int PASSIVE_CARD_CD_TICKS = 60 * 20;

    @Override
    public boolean onActive(ServerPlayer player) {
        Inventory inv = player.getInventory();

        // ① 扫描背包所有卡牌（ATTACK/DEFENSE/EFFECT —— 用户 2026-11-19 改文案：清空背包所有卡牌），
        //    统计张数与累计能量（cost 总和）。效果牌也计入清空（用户笔误更正：原文案「战斗牌」应为「所有卡牌」）。
        List<Integer> battleSlots = new ArrayList<>();
        int count = 0;
        int energy = 0;
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack st = inv.items.get(i);
            if (st.isEmpty() || !(st.getItem() instanceof CardItem ci)) {
                continue;
            }
            var def = ci.def();
            // 所有类型的卡牌都算（ATTACK / DEFENSE / EFFECT）。
            battleSlots.add(i);
            count += st.getCount();
            energy += def.cost() * st.getCount();
        }

        // ② 清空它们
        for (int slot : battleSlots) {
            inv.setItem(slot, ItemStack.EMPTY);
        }
        if (!battleSlots.isEmpty()) {
            inv.setChanged();
        }

        // ③ 算次数 & 伤害
        int times = 1 + (count / PERFECT_TABLE_CARDS);           // 向下取整
        int dmg = BOMB_BASE_DMG + mechanicInitialBonus(player)    // 永久初始伤害加成
                + (int) Math.ceil(energy / (double) PERFECT_ENERGY); // 向上取整

        boolean potential = RoleState.potential(player);

        // ④ 潜能：先传送到视线落点（eyeLook 10 格），再开始轰炸
        //    决斗中禁止传送；对命中点沿视线反方向回退 0.5 格并步进找无碰撞安全站立点，找不到则保留原位。
        if (potential && !DuelTag.isDueling(player)) {
            Vec3 rawHit = EffectCards.eyeLook(player, 10.0D);
            Vec3 safeDest = findSafeTeleportPos(player, rawHit);
            if (safeDest != null) {
                player.teleportTo(player.serverLevel(),
                        safeDest.x, safeDest.y, safeDest.z, player.getYRot(), player.getXRot());
            }
        }

        // ⑤ 潜能：本次次数 ≥4 → 得激光冲击 + 初始伤害永久 +1
        if (potential && times >= LASER_THRESHOLD) {
            EffectCards.giveCard(player, DiceGameMod.CARDS_KEY_RAILGUN);
            int acc = RoleSeals.add(player, RoleSeals.KEY_MECHANIC_INITIAL_DMG, 1, RoleSeals.MAX_LAYERS);
            DiceGameMod.LOGGER.info("[机械师] {} 潜能：次数 {} ≥ {} → 得激光冲击，初始伤害永久 +1（累计 {}）",
                    player.getName().getString(), times, LASER_THRESHOLD, acc);
        }

        // ⑥ 启动轰炸队列（延时分次）：times 发，每 BOMB_INTERVAL_TICKS tick 一发
        MechanicBombardment.start(player, times, dmg, BOMB_INTERVAL_TICKS);

        // 筹码「释放技能」阶段——排在 startCooldown 之前（潮涌引擎要减刚挂上的冷却）。
        // 轰炸是延时分次执行的，这里只在「技能成功启动」那一刻加一次，不按每发加。
        ChipEngine.dispatchSkillCast(player, null);

        // ⑦ 写主动冷却 120s
        int cd = Math.max(1, Skills.cooldownOf(ROLE_MECHANIC));
        RoleSkills.startCooldown(player, cd * 20, cd * 20);

        DiceGameMod.LOGGER.info("[技能] 机械师 {} 主动：清空 {} 张战斗牌（能量 {}）→ 轰炸 {} 发 × {} 伤害（技能冷却 {}s）",
                player.getName().getString(), count, energy, times, dmg, cd);
        return true;
    }

    // ------------------------------------------------------------------
    // 永久初始伤害加成
    // ------------------------------------------------------------------

    /**
     * 主动轰炸的「初始伤害永久加成」（{@link RoleSeals#KEY_MECHANIC_INITIAL_DMG}）。
     *
     * <p>非机械师一律 0：印记虽然存在卡上，但这里再判一次角色，避免别的卡被复制带上这个键时泄露。</p>
     */
    public static int mechanicInitialBonus(ServerPlayer player) {
        if (!isMechanic(player)) {
            return 0;
        }
        return Math.min(RoleSeals.MAX_LAYERS, RoleSeals.get(player, RoleSeals.KEY_MECHANIC_INITIAL_DMG));
    }

    /** 这个玩家当前装备的是不是机械师（role_20）的技能卡。 */
    public static boolean isMechanic(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_MECHANIC;
    }

    /**
     * 对视线射线命中点沿反方向回退 0.5 格并逐步回退搜索安全站立点（含脚底/头顶碰撞校验）；
     * 若沿途均无合法空间则返回 {@code null}，由调用方保留原位不卡墙。
     */
    private static Vec3 findSafeTeleportPos(ServerPlayer player, Vec3 rawHit) {
        if (player == null || rawHit == null) {
            return null;
        }
        ServerLevel level = player.serverLevel();
        Vec3 eye = player.getEyePosition();
        Vec3 ray = rawHit.subtract(eye);
        double dist = ray.length();
        if (dist < 0.5D) {
            return null;
        }
        Vec3 dir = ray.scale(1.0D / dist);
        double eyeHeight = player.getEyeHeight();
        // 先沿视线反方向回退 0.5 格，再按 0.5 格步进向自身方向搜寻无碰撞空间
        for (double d = Math.max(0.0D, dist - 0.5D); d >= 0.5D; d -= 0.5D) {
            Vec3 base = eye.add(dir.scale(d));
            if (isSafeStandingSpace(level, player, base)) {
                return base;
            }
            // 在低矮通道/看天花板时，眼睛高度处的脚位可能顶头，同步尝试按眼高下移到地面高度
            Vec3 lowered = base.subtract(0.0D, eyeHeight, 0.0D);
            if (isSafeStandingSpace(level, player, lowered)) {
                return lowered;
            }
            Vec3 halfLowered = base.subtract(0.0D, 1.0D, 0.0D);
            if (isSafeStandingSpace(level, player, halfLowered)) {
                return halfLowered;
            }
        }
        return null;
    }

    /** 校验脚底与头顶方块加载、高度合法、无窒息方块且整身碰撞箱无阻挡。 */
    private static boolean isSafeStandingSpace(ServerLevel level, ServerPlayer player, Vec3 pos) {
        BlockPos feet = BlockPos.containing(pos);
        BlockPos head = BlockPos.containing(pos.x, pos.y + Math.max(0.1D, player.getBbHeight() - 0.05D), pos.z);
        if (level.isOutsideBuildHeight(feet) || level.isOutsideBuildHeight(head)
                || !level.hasChunkAt(feet) || !level.hasChunkAt(head)) {
            return false;
        }
        if (level.getBlockState(head).isSuffocating(level, head)) {
            return false;
        }
        AABB box = player.getBoundingBox().move(pos.subtract(player.position()));
        return level.noCollision(player, box);
    }
}
