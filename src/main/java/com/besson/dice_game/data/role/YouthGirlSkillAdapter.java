package com.besson.dice_game.data.role;

import java.util.List;
import java.util.UUID;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ability.ChipEngine;
import com.besson.dice_game.chip.layer.ChipLayerSync;
import com.besson.dice_game.chip.layer.LayerKind;
import com.besson.dice_game.chip.layer.LayerStore;
import com.besson.dice_game.combat.RoleSkills;
import com.besson.dice_game.config.Skills;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.entity.YouthMountEntity;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/**
 * role_17 青春少女：坐骑 / 载具类技能（2026-11-18）。
 *
 * <h2>文案（{@code 用户素材文件\星光竞技场材质记录\角色卡\角色升级文案.txt:202-205}）</h2>
 * <pre>
 * 青春少女：
 * 主动：立刻乘上坐骑，坐骑持续90s。坐骑在碰到目标时会造成和速度相关的伤害。
 * 被动：技能期间每对一个目标造成星斗伤害，立刻补充1方块值。
 * 潜能突破：开启技能期间方块值上限+6，主动技能持续期间可再次按下主动技能键，消耗5方块值进行一次冲刺。
 * </pre>
 *
 * <p><b>冷却</b>：青春少女不在例外名单（枪匠 / 老板娘 90s、清扫机器人 150s）→
 * {@code Skills.cooldownOf(17)} = <b>120s</b>。主动一放就写冷却（这样 90s 坐骑期间再按 T
 * 会走 {@code onSub} = 潜能冲刺，而不会重开主动）。</p>
 *
 * <h2>★ 三层实现（分阶段）</h2>
 *
 * <h3>主动：乘上坐骑</h3>
 * <p>{@link YouthMountEntity#spawnFor} 生成一只引用原版矿车模型的坐骑实体，玩家立即骑上。
 * 坐骑生命周期 {@value YouthMountEntity#MAX_LIFETIME} tick（90s）。移动 / 碰撞伤害全在实体里
 * （见 {@code entity/YouthMountEntity} 类注释）。本层<b>阶段一</b>已实装。</p>
 *
 * <h3>被动：技能期间造成星斗伤害 → 补 1 方块值</h3>
 * <p>接线点 {@code combat/ArenaDamage#apply}（星斗伤害的唯一出口）。当「施法者是已装备 role_17
 * 且坐骑处于激活状态」时，每造成一次实际星斗伤害（{@code applied > 0}）→
 * {@code LayerStore.add(player, BLOCK, 1)}。方块值是<b>已有通用机制</b>（方块体系筹码提供，
 * {@code LayerStore.BLOCK}，上限 20），不是本角色新建的资源。本层<b>阶段二</b>已实装
 * （与碰撞伤害同批：坐骑撞人也是星斗伤害，同样补方块值）。</p>
 *
 * <h3>潜能：坐骑期间再按主动键 → 消耗 5 方块值冲刺</h3>
 * <p>{@link #onSub}：主动冷却中玩家再按 T，{@code RoleSkills.use} 会派发到本方法。要求：已突破潜能
 * + 坐骑仍在 + 方块值 ≥ {@value #DASH_COST} → {@code LayerStore.spend(BLOCK, 5)} 成功后调
 * {@link YouthMountEntity#dash} 施加冲量。本层<b>阶段三</b>已实装。</p>
 *
 * <p><b>★ 2026-11-18 用户裁定（第二次）</b>：消耗 5 方块值、<b>开启技能期间方块值上限 +6</b>
 * （{@link com.besson.dice_game.chip.layer.LayerStore#YOUTH_GIRL_MOUNT_BLOCK_BONUS}）。</p>
 *
 * <p><b>★ 2026-11-21 用户改口</b>：文案写的是「骑上摩托时 +6 方块值」，不只是抬上限 ——
 * 现在<b>同时发放 6 点方块值</b>（{@link #MOUNT_BLOCK_GRANT}，按上限夹取）。所以没装方块系
 * 筹码的青春少女，一开技能就有 6 点（上限也是 6），刚好够冲刺一次（消耗 5）。</p>
 *
 * <h2>★ 「技能期间」的判定</h2>
 * <p>用「玩家当前有没有一只存活的坐骑」来判定（{@link #activeMount}）。坐骑 UUID 记在玩家
 * persistentData 的 {@link #KEY_MOUNT_UUID}，坐骑被 {@code dismiss()} 时清空（见
 * {@code YouthMountEntity#dismiss} 之外，这里每次查询也会懒校验存活性，失效则自清）。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class YouthGirlSkillAdapter implements RoleSkill {

    /** 青春少女在 {@code RoleCards.NAMES} 里的编号（<b>1 起算</b>）。 */
    public static final int ROLE_YOUTH_GIRL = 17;

    /** 玩家 NBT：当前坐骑实体 UUID（字符串形式存，校验存活性后自清）。 */
    public static final String KEY_MOUNT_UUID = "dice_game_youth_mount";

    /** 潜能冲刺消耗的方块值（文案「消耗5方块值」）。 */
    public static final int DASH_COST = 5;

    /**
     * ★ 2026-11-21：骑上摩托时<b>发放</b>的方块值（文案「骑上摩托时+6方块值」）。
     *
     * <p>与上限加成 {@link com.besson.dice_game.chip.layer.LayerStore#YOUTH_GIRL_MOUNT_BLOCK_BONUS}
     * 同值但语义不同：那个抬上限，这个发数值。发放走 {@code LayerStore#add}，会被上限夹取，
     * 所以「上限 6 + 现值 3」时只会补到 6（不叠到 9）。</p>
     */
    public static final int MOUNT_BLOCK_GRANT = 6;

    /**
     * ★ 2026-11-18 潜能新增被动：技能期间每使用一次冲刺，主动技能冷却 -2s（= 40 tick）。
     *
     * <p>实现照抄史莱姆被动减冷却的做法（{@code SlimePassiveEvents}）：直接改玩家 NBT 的
     * {@code dice_game_skill_cd}（到期 gameTime），{@code Math.max(now, due - cut)} 防负，
     * 再 {@code RoleSkills.push} 同步客户端表盘。</p>
     */
    public static final int DASH_CD_CUT_TICKS = 2 * 20;

    @Override
    public boolean onActive(ServerPlayer player) {
        // ★ 2026-11-18 修复：坐骑还在时按 T，应走「冲刺」而不是重新召唤。
        //   场景：坐骑持续 90s，而冲刺会减主动冷却（每次 -2s）；冲刺两次以上就把 120s 冷却
        //   压到 90s 以内 → 坐骑期间冷却就绪 → RoleSkills.use 落到 onActive。若这里直接
        //   return false，会被 RoleSkills 当成「尚未实装」弹错提示。所以此处转调 onSub（冲刺）。
        //   ★ 且恒返回 true：坐骑存在说明主动已实装，冲刺失败（块值不足/未突破潜能）属于
        //   「已实装但条件不满足」，不应让 RoleSkills 弹「尚未实装」——由本方法自行提示。
        // ★ 2026-11-18：骑任何摩托（full 技能卡 或 lite 呼啸摩托）时按 T 都走冲刺。
        //   ⚠️ 不能用 activeMount（呼啸摩托 lite 不写 KEY_MOUNT_UUID → activeMount=null → 会漏判、
        //   进而往下 spawnFor 又召一只 full）。改用 getVehicle 直接看骑的坐骑。
        if (player.getVehicle() instanceof YouthMountEntity) {
            // ★ 2026-11-19 用户要求：冲刺失败（未突破潜能 / 方块值不足）不再弹提示，静默失败。
            //   恒返回 true 阻止 RoleSkills 弹「尚未实装」，但不发任何 NoticePayload。
            onSub(player);
            return true;
        }
        // M4：召唤新 full 摩托前，若仍存在下马 5s 保留期内的旧坐骑，先安全销毁避免多车叠加。
        dismissOwnedMounts(player);
        YouthMountEntity mount = YouthMountEntity.spawnFor(player);
        if (mount == null) {
            return false;
        }
        player.getPersistentData().putString(KEY_MOUNT_UUID, mount.getUUID().toString());

        // 筹码「释放技能」阶段——排在 startCooldown 之前（潮涌引擎要减刚挂上的冷却）。
        // 只在「真正召唤出坐骑」这条分支加；上面「骑摩托按 T → onSub 冲刺」是副技能，不加。
        ChipEngine.dispatchSkillCast(player, null);

        // 生效 → 写主动冷却（这样 90s 坐骑期间再按 T 走 onSub）。
        int cd = Math.max(1, Skills.cooldownOf(ROLE_YOUTH_GIRL));
        RoleSkills.startCooldown(player, cd * 20, cd * 20);

        // ★ 2026-11-21：文案「骑上摩托时 +6 方块值」—— 抬上限的同时把数值也发下去。
        //   必须放在 spawnFor 之后：上限加成判的是 getVehicle()，此时骑乘已建立（spawnFor 里
        //   startRiding 是同步的），否则 cap 还是 0、add 会被夹成 0。
        LayerStore.add(player, LayerKind.BLOCK, MOUNT_BLOCK_GRANT);
        ChipLayerSync.push(player);

        DiceGameMod.LOGGER.info("[技能] 青春少女 {} 主动：乘上坐骑（{}s，实体 {}，技能冷却 {}s）",
                player.getName().getString(), YouthMountEntity.MAX_LIFETIME / 20,
                mount.getUUID(), cd);
        return true;
    }

    /**
     * 潜能冲刺（{@code RoleSkills.use} 在主动冷却期间派发）。
     *
     * <p>条件：已突破潜能 + 坐骑仍在 + 方块值 ≥ {@value #DASH_COST}。
     * 满足则扣 5 方块值 + 冲刺，返回 {@code true}（调用方不再弹「技能冷却中」）。</p>
     */
    @Override
    public boolean onSub(ServerPlayer player) {
        if (!RoleState.potential(player)) {
            DiceGameMod.LOGGER.info("[青春少女] {} 冲刺失败：未突破潜能（potential=false）",
                    player.getName().getString());
            return false;   // 未突破潜能：没有冲刺副技能，回落到「技能冷却中」提示
        }
        YouthMountEntity mount = (player.getVehicle() instanceof YouthMountEntity vm) ? vm : activeMount(player);
        if (mount == null) {
            DiceGameMod.LOGGER.info("[青春少女] {} 冲刺失败：坐骑已结束（无坐骑）",
                    player.getName().getString());
            return false;   // 没骑着坐骑：冲刺无载体
        }
        // ★ 2026-11-18：onSub 是 role_17 技能卡的副技能，能走到这里说明玩家装的是 role_17（=青春少女），
        //   故不再按 isLite 拦——青春少女骑呼啸摩托（lite）也能冲刺。冲刺强度由坐骑侧 isYouthRider 统一裁决。
        // 方块值够不够（创造模式免消耗由 LayerStore.canAfford 处理）。
        if (!LayerStore.canAfford(player, LayerKind.BLOCK, DASH_COST)) {
            DiceGameMod.LOGGER.info("[青春少女] {} 冲刺失败：方块值不足（当前 {} / 需要 {}，上限 {}）",
                    player.getName().getString(), LayerStore.get(player, LayerKind.BLOCK),
                    DASH_COST, LayerStore.cap(player, LayerKind.BLOCK));
            return false;
        }
        int spent = LayerStore.spend(player, LayerKind.BLOCK, DASH_COST);
        if (spent < DASH_COST) {
            DiceGameMod.LOGGER.info("[青春少女] {} 冲刺失败：spend 扣减不足（请求 {}，实扣 {}）",
                    player.getName().getString(), DASH_COST, spent);
            return false;
        }
        boolean dashed = mount.dash(player);
        if (!dashed) {
            DiceGameMod.LOGGER.info("[青春少女] {} 冲刺失败：mount.dash 返回 false（坐骑已被移除？）",
                    player.getName().getString());
            // 回滚已扣的方块值，避免白扣
            LayerStore.refund(player, LayerKind.BLOCK, spent);
            return false;
        }
        ChipLayerSync.push(player);
        // ★ 潜能被动：每冲刺一次，主动技能冷却 -2s（照抄史莱姆被动减冷却的写法）。
        //   只在主动确实处于冷却时才有意义（玩具有备而来时主动冷却必然已在跑，因为主动一放就写冷却）。
        //   用 Math.max(now, due - cut) 防止减到早于当前时刻（负数冷却）。
        var cdData = player.getPersistentData();
        long cdNow = player.level().getGameTime();
        long cdDue = cdData.getLong("dice_game_skill_cd");
        if (cdDue > cdNow) {
            long newDue = Math.max(cdNow, cdDue - DASH_CD_CUT_TICKS);
            cdData.putLong("dice_game_skill_cd", newDue);
            RoleSkills.push(player);   // 同步客户端表盘
            DiceGameMod.LOGGER.info("[青春少女] {} 冲刺减冷却：主动冷却 -{}s（{} → {}）",
                    player.getName().getString(), DASH_CD_CUT_TICKS / 20, cdDue, newDue);
        }
        DiceGameMod.LOGGER.info("[青春少女] {} 潜能冲刺：消耗 {} 方块值（剩余 {}）",
                player.getName().getString(), DASH_COST, LayerStore.get(player, LayerKind.BLOCK));
        return true;
    }

    // ------------------------------------------------------------------
    // 被动：技能期间造成星斗伤害 → 补 1 方块值（接线点 ArenaDamage#apply）
    // ------------------------------------------------------------------

    /**
     * 造成一次实际星斗伤害后调用（{@code ArenaDamage#apply} 里，{@code applied > 0} 时）。
     *
     * <p>只对「已装备 role_17 且坐骑激活」的施法者生效：每对一个目标造成星斗伤害，立刻 +1 方块值。</p>
     *
     * @param player 施法者
     */
    public static void onStarlightDamageDuringMount(ServerPlayer player) {
        if (player == null || !isYouthGirl(player)) {
            return;
        }
        // ★ 2026-11-18 用户澄清：「造成星斗伤害 +1 方块值」是 role_17 技能卡的被动，
        //   判据只有一条 —— 「是否装备本卡」。与骑什么无关：
        //   · 空手/普通打人造成星斗伤害 → +1；
        //   · 骑技能卡摩托撞人 → +1（骑乘期的特殊增益已在技能文案里另列）；
        //   · 骑呼啸摩托(lite)撞人 → 也是星斗伤害 → +1（用户：效果牌摩托对青春少女而言
        //     是「技能冷却期的续航电池」，用途与触发技能的摩托完全一致）。
        //   → 因此这里不再按坐骑/lite 做任何排除，只看 isYouthGirl。
        LayerStore.add(player, LayerKind.BLOCK, 1);
        ChipLayerSync.push(player);
        DiceGameMod.LOGGER.debug("[青春少女] {} 造成星斗伤害，方块值 +1（当前 {}）",
                player.getName().getString(), LayerStore.get(player, LayerKind.BLOCK));
    }

    // ------------------------------------------------------------------
    // 坐骑活性查询
    // ------------------------------------------------------------------

    /**
     * 返回玩家当前存活的坐骑实体；没有 / 已失效时返回 {@code null} 并清掉 NBT 记录。
     */
    public static YouthMountEntity activeMount(ServerPlayer player) {
        String raw = player.getPersistentData().getString(KEY_MOUNT_UUID);
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        UUID uuid;
        try {
            uuid = UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            player.getPersistentData().remove(KEY_MOUNT_UUID);
            return null;
        }
        if (!(player.level() instanceof ServerLevel level)) {
            return null;
        }
        Entity e = level.getEntity(uuid);
        if (e instanceof YouthMountEntity mount && !mount.isRemoved() && mount.isAlive()) {
            return mount;
        }
        // 坐骑已失效（到期 / 下马 / 死亡）→ 清记录
        player.getPersistentData().remove(KEY_MOUNT_UUID);
        return null;
    }

    /**
     * 安全销毁该玩家名下仍存活的所有旧摩托（包含下马 5s 保留期内的 full/lite 坐骑），
     * 防止重复召唤叠出多辆摩托。仅在 NBT 记录与已销毁 UUID 匹配时清理 {@link #KEY_MOUNT_UUID}。
     */
    public static void dismissOwnedMounts(ServerPlayer player) {
        if (player == null) {
            return;
        }
        String raw = player.getPersistentData().getString(KEY_MOUNT_UUID);
        if (raw != null && !raw.isEmpty()) {
            UUID recorded = parseUuidOrClear(player, raw);
            if (recorded != null) {
                YouthMountEntity found = findMountAcrossLevels(player, recorded);
                if (found != null && !found.isRemoved()) {
                    found.dismiss();
                }
                clearMountUuidIfMatches(player, recorded);
            }
        }
        if (player.level() instanceof ServerLevel level) {
            UUID playerId = player.getUUID();
            List<? extends YouthMountEntity> leftovers = level.getEntities(
                    DiceGameMod.YOUTH_MOUNT.get(),
                    m -> !m.isRemoved() && m.getOwnerUuid().map(playerId::equals).orElse(false));
            for (YouthMountEntity leftover : leftovers) {
                UUID leftoverId = leftover.getUUID();
                leftover.dismiss();
                clearMountUuidIfMatches(player, leftoverId);
            }
        }
    }

    /**
     * M4：玩家切换维度时，清理原维度中通过 {@link #KEY_MOUNT_UUID} 记录或归属该玩家的遗留摩托，
     * 避免跨维后在原维度留下孤儿实体或残留失效 UUID。
     */
    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (player.server == null) {
            return;
        }
        ServerLevel fromLevel = player.server.getLevel(event.getFrom());
        ServerLevel currentLevel = player.serverLevel();
        UUID playerId = player.getUUID();
        boolean cleared = false;

        String raw = player.getPersistentData().getString(KEY_MOUNT_UUID);
        if (raw != null && !raw.isEmpty()) {
            UUID recorded = parseUuidOrClear(player, raw);
            if (recorded != null) {
                if (fromLevel != null) {
                    Entity old = fromLevel.getEntity(recorded);
                    if (old instanceof YouthMountEntity mount && !mount.isRemoved()) {
                        mount.dismiss();
                        cleared = true;
                    }
                }
                // 若当前维度不存在同 UUID 存活坐骑，按 UUID 匹配清理残留记录
                Entity inCurrent = currentLevel.getEntity(recorded);
                if (!(inCurrent instanceof YouthMountEntity cur && !cur.isRemoved() && cur.isAlive())) {
                    if (clearMountUuidIfMatches(player, recorded)) {
                        cleared = true;
                    }
                }
            } else {
                cleared = true;
            }
        }

        if (fromLevel != null) {
            List<? extends YouthMountEntity> orphans = fromLevel.getEntities(
                    DiceGameMod.YOUTH_MOUNT.get(),
                    m -> !m.isRemoved() && m.getOwnerUuid().map(playerId::equals).orElse(false));
            for (YouthMountEntity orphan : orphans) {
                UUID orphanId = orphan.getUUID();
                orphan.dismiss();
                clearMountUuidIfMatches(player, orphanId);
                cleared = true;
            }
        }

        if (cleared) {
            RoleSkills.push(player);
            ChipLayerSync.push(player);
            DiceGameMod.LOGGER.info("[青春少女·坐骑] 玩家 {} 切换维度（{} → {}），已清理原维度遗留坐骑",
                    player.getName().getString(), event.getFrom().location(), event.getTo().location());
        }
    }

    private static UUID parseUuidOrClear(ServerPlayer player, String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            player.getPersistentData().remove(KEY_MOUNT_UUID);
            return null;
        }
    }

    private static boolean clearMountUuidIfMatches(ServerPlayer player, UUID targetUuid) {
        if (targetUuid == null) {
            return false;
        }
        String current = player.getPersistentData().getString(KEY_MOUNT_UUID);
        if (targetUuid.toString().equals(current)) {
            player.getPersistentData().remove(KEY_MOUNT_UUID);
            return true;
        }
        return false;
    }

    private static YouthMountEntity findMountAcrossLevels(ServerPlayer player, UUID uuid) {
        if (player.level() instanceof ServerLevel cur) {
            Entity e = cur.getEntity(uuid);
            if (e instanceof YouthMountEntity mount) {
                return mount;
            }
        }
        if (player.server != null) {
            for (ServerLevel lvl : player.server.getAllLevels()) {
                Entity e = lvl.getEntity(uuid);
                if (e instanceof YouthMountEntity mount) {
                    return mount;
                }
            }
        }
        return null;
    }

    /** 这个玩家当前装备的是不是青春少女（role_17）的技能卡。 */
    public static boolean isYouthGirl(ServerPlayer player) {
        return player != null && RoleState.roleIndex(player) == ROLE_YOUTH_GIRL;
    }
}
