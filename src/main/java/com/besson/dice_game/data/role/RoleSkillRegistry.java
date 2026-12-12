package com.besson.dice_game.data.role;

import java.util.HashMap;
import java.util.Map;

/**
 * 角色索引 → 技能实现的注册表。
 *
 * <p><b>性能约定</b>：用 {@code HashMap<Integer, RoleSkill>} 预容量 32（30 张卡 + 余量），
 * 静态块一次性注册，热路径只做一次 {@code get}。</p>
 *
 * <p><b>索引口径</b>：与 {@code RoleCards} 一致，<b>0 = role_01</b>。
 * 而 {@code RoleEquip.equipped}/{@code RoleState.roleIndex} 返回 <b>1 起算</b>，
 * 调用前必须减一。</p>
 */
public final class RoleSkillRegistry {

    private static final Map<Integer, RoleSkill> BY_ROLE = new HashMap<>(32);

    private RoleSkillRegistry() {
    }

    public static void register(int roleIndex, RoleSkill skill) {
        BY_ROLE.put(roleIndex, skill);
    }

    /** 查表；未注册返回 {@code null}（= 技能尚未实装）。 */
    public static RoleSkill get(int roleIndex) {
        return BY_ROLE.get(roleIndex);
    }

    /** 已登记张数（仅供调试 / 启动自检，热路径不调用）。 */
    public static int size() {
        return BY_ROLE.size();
    }

    static {
        register(0, new LandladySkillAdapter());  // role_01 老板娘（index 0）
        register(1, new NunSkillAdapter());       // role_02 修女（index 1）
        register(2, new NinjaSkillAdapter());     // role_03 忍者（index 2）
        register(3, new VampireSkillAdapter());   // role_04 吸血鬼（index 3）
        register(4, new HamsterGirlSkillAdapter()); // role_05 仓鼠球（index 4）
        register(5, new SalesmanSkillAdapter());    // role_06 售货员（index 5）
        register(6, new TrashCanSkillAdapter());    // role_07 垃圾桶（index 6）
        register(7, new PandaSkillAdapter());       // role_08 好吃熊猫（index 7）
        register(8, new ShadowHunterSkillAdapter()); // role_09 暗影猎手（index 8）
        register(9, new SlimeSkillAdapter());        // role_10 史莱姆（index 9）
        register(10, new ChineseGirlSkillAdapter());  // role_11 中华娘（index 10）
        register(11, new FortuneTellerSkillAdapter()); // role_12 占卜少女（index 11）
        register(12, new TachiGuardSkillAdapter());     // role_13 太刀侍卫（index 12）
        register(13, new QueenSkillAdapter());          // role_14 女王（index 13）
        register(14, new SweeperSkillAdapter());        // role_15 清扫机器人（index 14）
        register(15, new BlackMarketBossAdapter());     // role_16 黑市掌权人（index 15）
        register(16, new YouthGirlSkillAdapter());      // role_17 青春少女（index 16）
        register(17, new NetHackerSkillAdapter());      // role_18 网络骇客（index 17）
        register(18, new InvestigatorSkillAdapter());   // role_19 调查员（index 18）
        register(19, new MechanicSkillAdapter());  // role_20 机械师（index 19）
        register(20, new FengShuiSkillAdapter());  // role_21 风水师（index 20）
        register(21, new FoxSkillAdapter());      // role_22 小狐狸（index 21）
        register(22, new GunsmithSkillAdapter()); // role_23 枪匠（index 22）
        register(23, new JiaolongSkillAdapter());  // role_24 蛟龙（index 23）
        register(24, new AnonymousDetectiveAdapter());  // role_25 匿行侦探（index 24）
        register(25, new TitanSkillAdapter());  // role_26 巨力怪神（index 25）
        register(26, new TentacleSkillAdapter());  // role_27 魔物触手（index 26）
        register(27, new TroubleDetectiveAdapter());  // role_28 麻烦侦探（index 27）
        register(28, new ContainmentSkillAdapter());  // role_29 收容生物（index 28）
        register(29, new KoiSkillAdapter());     // role_30 锦鲤（index 29）
    }
}
