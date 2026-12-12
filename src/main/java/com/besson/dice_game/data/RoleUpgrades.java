package com.besson.dice_game.data;

import java.util.List;

/**
 * 角色升级效果文案。
 *
 * <p>文案来源：{@code 素材\星光竞技场材质记录\角色卡\角色升级文案.txt}——按「主输出 / 副输出 / 钱辅 / 功能辅」
 * 四大定位写成通用模板，每个定位 6 条（对应 1~6 级）。因此每张技能卡不需要单独写 6 条，
 * 只需要在 {@link #KINDS} 里指定它的定位。</p>
 *
 * <p>2026-11-12：整表按新版文案重写（概率写死百分比、屏蔽消耗改为「前 2 个」、槽位上限并入）。</p>
 */
public final class RoleUpgrades {

    /** 角色定位。 */
    public enum Kind {
        DPS("role.kind.dps.name"),
        SUB("role.kind.sub.name"),
        MONEY("role.kind.money.name"),
        UTIL("功能辅");

        private final String labelKey;

        Kind(String labelKey) {
            this.labelKey = labelKey;
        }

        /** 已翻译的定位名（客户端语言）。 */
        public String label() {
            return com.besson.dice_game.chip.ChipText.resolve(labelKey);
        }
    }

    private static final List<String> DPS_TEXT = List.of(
            "role.upgrade.dps.1",
            "role.upgrade.dps.2",
            "role.upgrade.dps.3",
            "role.upgrade.dps.4",
            "role.upgrade.dps.5",
            "role.upgrade.dps.6");

    private static final List<String> SUB_TEXT = List.of(
            "role.upgrade.sub.1",
            "role.upgrade.sub.2",
            "role.upgrade.sub.3",
            "role.upgrade.sub.4",
            "role.upgrade.sub.5",
            "role.upgrade.sub.6");

    private static final List<String> MONEY_TEXT = List.of(
            "role.upgrade.money.1",
            "role.upgrade.money.2",
            "role.upgrade.money.3",
            "role.upgrade.money.4",
            "role.upgrade.money.5",
            "role.upgrade.money.6");

    private static final List<String> UTIL_TEXT = List.of(
            "role.upgrade.util.1",
            "role.upgrade.util.2",
            "role.upgrade.util.3",
            "role.upgrade.util.4",
            "role.upgrade.util.5",
            "role.upgrade.util.6");

    /**
     * 30 张技能卡的定位（按 role_01 … role_30 顺序，与 {@link RoleCards#NAMES} 一一对应）。
     *
     * <p>2026-11-12 按新版文案的分组重排：主输出 13 / 副输出 8 / 钱辅 5 / 功能辅 4。</p>
     */
    public static final List<Kind> KINDS = List.of(
            Kind.MONEY,  // 01 老板娘
            Kind.DPS,    // 02 修女
            Kind.SUB,    // 03 忍者
            Kind.DPS,    // 04 吸血鬼
            Kind.UTIL,   // 05 仓鼠球
            Kind.MONEY,  // 06 售货员
            Kind.DPS,    // 07 垃圾桶
            Kind.UTIL,   // 08 好吃熊猫
            Kind.DPS,    // 09 暗影猎手
            Kind.UTIL,   // 10 史莱姆
            Kind.DPS,    // 11 中华娘
            Kind.MONEY,  // 12 占卜少女
            Kind.DPS,    // 13 太刀侍卫
            Kind.SUB,    // 14 女王
            Kind.DPS,    // 15 清扫机器人
            Kind.MONEY,  // 16 黑市掌权人（原「地下少主」，2026-11-17 改名）
            Kind.DPS,    // 17 青春少女
            Kind.DPS,    // 18 网络骇客
            Kind.SUB,    // 19 调查员
            Kind.SUB,    // 20 机械师
            Kind.UTIL,   // 21 风水师
            Kind.SUB,    // 22 小狐狸
            Kind.DPS,    // 23 枪匠
            Kind.SUB,    // 24 蛟龙
            Kind.SUB,    // 25 匿行侦探
            Kind.DPS,    // 26 巨力怪神
            Kind.SUB,    // 27 魔物触手
            Kind.MONEY,  // 28 麻烦侦探
            Kind.DPS,    // 29 收容生物
            Kind.DPS);   // 30 锦鲤

    private RoleUpgrades() {
    }

    public static Kind kindOf(int roleIndex) {
        if (roleIndex < 0 || roleIndex >= KINDS.size()) {
            return Kind.UTIL;
        }
        return KINDS.get(roleIndex);
    }

    /**
     * 角色（role_XX 的编号，1~30）→ 覆盖的文案键 {@code [level, langKey]}。
     *
     * <p>用于个别角色的例外数值：清扫机器人（role_15）3 级移动速度实际是 0.02
     * （见 {@code config/Skills.java:572}），而主输出通用模板 {@code role.upgrade.dps.3}
     * 写的是 0.01。直接在通用模板改会误伤所有主输出角色，故这里只对 role_15 的第 3 级
     * 覆盖成专属文案 {@code role.upgrade.role_15.3}，其它角色仍走通用模板。</p>
     */
    private static final java.util.Map<Integer, java.util.Map<Integer, String>> ROLE_OVERRIDES =
            java.util.Map.of(
                    15, java.util.Map.of(3, "role.upgrade.role_15.3"));

    /** 第 {@code level} 级（1~6）的升级效果文案（按定位通用模板）；越界返回空串。 */
    public static String textAt(Kind kind, int level) {
        List<String> list = switch (kind) {
            case DPS -> DPS_TEXT;
            case SUB -> SUB_TEXT;
            case MONEY -> MONEY_TEXT;
            case UTIL -> UTIL_TEXT;
        };
        if (level < 1 || level > list.size()) {
            return "";
        }
        return com.besson.dice_game.chip.ChipText.resolve(list.get(level - 1));
    }

    /**
     * 指定角色（roleIndex 从 0 起）第 {@code level} 级的升级效果文案。
     *
     * <p>优先取该角色的专属覆盖（{@link #ROLE_OVERRIDES}），否则回退到按定位的通用模板。
     * 界面绘制升级条时用这个重载，才能让清扫机器人 3 级显示 0.02、其它主输出仍显示 0.01。</p>
     */
    public static String textAt(int roleIndex, Kind kind, int level) {
        java.util.Map<Integer, String> perLevel = ROLE_OVERRIDES.get(roleIndex + 1);
        if (perLevel != null) {
            String key = perLevel.get(level);
            if (key != null) {
                return com.besson.dice_game.chip.ChipText.resolve(key);
            }
        }
        return textAt(kind, level);
    }
}
