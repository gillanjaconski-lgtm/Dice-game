package com.besson.dice_game.combat;

import java.util.Locale;

import javax.annotation.Nullable;

import com.besson.dice_game.compat.geckolib.GeckoLibCompat;
import com.besson.dice_game.data.RoleSeals;

import net.minecraft.server.level.ServerPlayer;

/**
 * 星斗场多招式自定义攻击动画的规格表与服务端权威触发判定。
 *
 * <h2>当前正式触发规则（2026-12-02 接入 CA 后）</h2>
 * <ul>
 *   <li><b>必须已加载 GeckoLib 4</b>（{@link GeckoLibCompat#isLoaded()}）；未安装时恒返回 {@code null}，
 *       双端平滑回退原版 0.3s 平移攻击，绝不空等长动画。</li>
 *   <li>装备技能卡「锦鲤」（{@code role_30}）且醉意（{@link RoleSeals#KEY_KOI} 龙鳞）层数：
 *       <b>满 4 层触发「CA 月牙醉崩」</b>（{@link #CA}，10.86s / 19 镜头电影级双人演出 / 184 tick 主伤害）；
 *       <b>3 层触发「爆回」</b>（{@link #BAKKAI}，3.10s / 36 tick 主伤害）。</li>
 * </ul>
 */
public final class KongfuTrigger {

    /**
     * 单个自定义攻击动画的完整时序规格。
     *
     * @param id            Bedrock 动画全名（写入 {@code ArenaJudgePayload.attackAnimId}）
     * @param hitTick       服务端主伤害落地时刻（tick，相对客户端动画开始）
     * @param hitSeconds    主伤害/击飞视觉命中时刻（秒）
     * @param flowSeconds   客户端 ATTACK 阶段推进后续结算（SETTLE/DEATH）的时刻（秒）
     * @param totalSeconds  完整动画总时长（秒，进入 SETTLE/DEATH 后继续播满不截断）
     * @param subHitSeconds 客户端前段轻量打击感时刻表（秒，零改伤害逻辑，仅视觉/震屏/音效）
     */
    public record AttackAnimSpec(
            String id,
            int hitTick,
            float hitSeconds,
            float flowSeconds,
            float totalSeconds,
            float[] subHitSeconds,
            boolean showHeldItems,
            boolean stageFrontView,
            float selfAdvanceBlocks,
            float endOffsetBlocks,
            float advanceStartSec,
            float advanceEndSec,
            String trailKey) {

        /** 是否使用 3D 刀光与命中光点（用于跳过平面红橙 hit_fx.png 贴纸）。 */
        public boolean has3dTrailVfx() {
            return trailKey != null && !trailKey.isEmpty();
        }
    }

    /** 醉意（锦鲤龙鳞）层数门槛：3 层触发「爆回」，满 4 层触发「CA」。 */
    public static final int DRUNK_THRESHOLD = 3;
    public static final int CA_DRUNK_THRESHOLD = 4;

    /**
     * 锦鲤「CA 月牙醉崩」（Critical Art）：10.86s（217 tick）完整 19 镜头双人电影级演出 + S01 双层 3D 飘带。
     */
    public static final AttackAnimSpec CA = new AttackAnimSpec(
            "animation.dice_game.ca",
            184, 9.18f, 9.98f, 10.86f,
            new float[]{1.62f, 1.84f, 5.00f, 5.40f, 5.64f, 5.82f, 6.08f, 8.26f},
            false, true, 0f, 0f, 0f, 0f, "ca");

    /**
     * 锦鲤「爆回」（Bakkai）：总长 3.10s，前 6 击轻量连打，Hit 7（1.78s / 36 tick）主伤害+击飞落地。
     */
    public static final AttackAnimSpec BAKKAI = new AttackAnimSpec(
            "animation.dice_game.bakkai",
            36, 1.78f, 1.78f, 3.10f,
            new float[]{0.48f, 0.66f, 0.80f, 0.96f, 1.24f, 1.52f},
            false, true, 1.85f, 1.63f, 0.25f, 0.50f, "bakkai");

    /** 常规剑普攻：0.00..0.12s 疾风冲刺 → 0.12..0.28s 回旋挥斩（0.18s 精准斩中）→ 0.68s 残心收刀。 */
    public static final AttackAnimSpec WEAPON_SWORD = new AttackAnimSpec(
            "animation.dice_game.weapon_sword",
            4, 0.18f, 0.36f, 0.68f,
            new float[0],
            true, true, 1.85f, 0.88f, 0.00f, 0.12f, "weapon_sword");

    /** 常规斧普攻：0.00..0.24s 蓄力高举 → 0.24..0.44s 雷霆重劈（0.42s 劈中胸口）→ 0.82s 重顿收势。 */
    public static final AttackAnimSpec WEAPON_AXE = new AttackAnimSpec(
            "animation.dice_game.weapon_axe",
            8, 0.42f, 0.52f, 0.82f,
            new float[0],
            true, true, 0.85f, 0.25f, 0.00f, 0.24f, "weapon_axe");

    /** 常规重锤普攻：0.00..0.32s 双手高举 → 0.32..0.46s 陨石暴砸（0.44s 砸中）→ 0.46..1.04s 卸力回身。 */
    public static final AttackAnimSpec WEAPON_MACE = new AttackAnimSpec(
            "animation.dice_game.weapon_mace",
            9, 0.44f, 0.58f, 1.04f,
            new float[0],
            true, true, 0.45f, 0.50f, 0.00f, 0.32f, "weapon_mace");

    /** 常规三叉戟普攻：0.00..0.20s 闪电平刺（0.20s 刺穿守方）→ 0.62s 定格收势。 */
    public static final AttackAnimSpec WEAPON_TRIDENT = new AttackAnimSpec(
            "animation.dice_game.weapon_trident",
            4, 0.20f, 0.36f, 0.62f,
            new float[0],
            true, true, 1.35f, 0.31f, 0.00f, 0.18f, "weapon_trident");

    /** 兼容旧引用常量：默认指向当前正式招式「爆回」的流程推进时长（秒）。 */
    public static final float ANIM_SECONDS = BAKKAI.flowSeconds();
    /** 兼容旧引用常量：默认指向当前正式招式「爆回」的服务端命中时刻（tick）。 */
    public static final int HIT_TICK = BAKKAI.hitTick();

    private KongfuTrigger() {
    }

    /**
     * 按动画全名或简写（如 {@code "bakkai"} / {@code "sword"} / {@code "axe"} / {@code "mace"} / {@code "trident"}）查找规格。
     */
    @Nullable
    public static AttackAnimSpec byId(@Nullable String animId) {
        if (animId == null) {
            return null;
        }
        String key = animId.trim().toLowerCase(Locale.ROOT);
        if (key.isEmpty()) {
            return null;
        }
        if (key.equals(CA.id()) || key.equals("ca") || key.equals("ca_full")) {
            return CA;
        }
        if (key.equals(BAKKAI.id()) || key.equals("bakkai")) {
            return BAKKAI;
        }
        if (key.equals(WEAPON_SWORD.id()) || key.equals("weapon_sword") || key.equals("sword")) {
            return WEAPON_SWORD;
        }
        if (key.equals(WEAPON_AXE.id()) || key.equals("weapon_axe") || key.equals("axe")) {
            return WEAPON_AXE;
        }
        if (key.equals(WEAPON_MACE.id()) || key.equals("weapon_mace") || key.equals("mace")) {
            return WEAPON_MACE;
        }
        if (key.equals(WEAPON_TRIDENT.id()) || key.equals("weapon_trident") || key.equals("trident")) {
            return WEAPON_TRIDENT;
        }
        return null;
    }

    /** 根据玩家主手武器分类匹配常规武器 13 骨普攻动画（兼容原版与所有武器标签登记的模组武器）。 */
    @Nullable
    public static AttackAnimSpec resolveWeaponAnim(@Nullable net.minecraft.world.item.ItemStack mainHand) {
        WeaponCategory cat = WeaponCategory.classify(mainHand);
        return switch (cat) {
            case SWORD, OTHER_MELEE -> WEAPON_SWORD;
            case AXE -> WEAPON_AXE;
            case MACE -> WEAPON_MACE;
            case TRIDENT -> WEAPON_TRIDENT;
            default -> null;
        };
    }
    /**
     * 服务端权威判定：返回本轮常规攻击应播放的动画规格；返回 {@code null} 表示走原版 0.3s 攻击。
     *
     * <p>优先级：常规武器普攻（剑/斧/重锤/三叉戟） &gt; 原版兜底。</p>
     *
     * <p>★ 2026-12 修正：<b>锦鲤龙鳞层数 ≥ 3 绝不自动触发爆回</b> —— 层数只作资格门槛（{@link #canUseKoiMoves}），
     * 爆回 / CA 必须由玩家显式长按准备按钮（攻方）或长按闪避按钮（守方反攻）在 {@code ArenaBattle} 内开启；
     * 未长按时本方法只按常规武器普攻解析，不再返回 {@link #BAKKAI}。</p>
     */
    @Nullable
    public static AttackAnimSpec resolve(@Nullable ServerPlayer attacker) {
        if (!GeckoLibCompat.isLoaded() || attacker == null) {
            return null;
        }
        return resolveWeaponAnim(attacker.getMainHandItem());
    }
    /** 锦鲤当前是否满足「爆回 / CA」的层数门槛（龙鳞 ≥ {@link #DRUNK_THRESHOLD}）。 */
    public static boolean canUseKoiMoves(@Nullable ServerPlayer player) {
        return player != null && RoleSeals.isKoi(player)
                && RoleSeals.koiLayers(player) >= DRUNK_THRESHOLD;
    }
    /** 兼容入口：当前攻方是否应触发自定义攻击动画。 */
    public static boolean shouldPlay(@Nullable ServerPlayer attacker) {
        return resolve(attacker) != null;
    }

    /** 当前醉意（= 锦鲤龙鳞）层数。 */
    public static int drunk(@Nullable ServerPlayer player) {
        return player == null ? 0 : RoleSeals.koiLayers(player);
    }
}
