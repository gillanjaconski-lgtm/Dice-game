package com.besson.dice_game.config;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.data.RoleUpgrades;

import net.neoforged.fml.loading.FMLPaths;

/**
 * 技能卡的等级加成 / 冷却 / 全局概率（§135）。
 *
 * <p>数据来源：{@code 素材\星光竞技场材质记录\角色卡\角色升级文案.txt}。
 * 该文案把 30 个角色归成四个定位（主输出 / 副输出 / 钱辅 / 功能辅），
 * 每个定位有 6 级通用加成，角色本身只在文案里额外给出主动 / 被动 / 突破。</p>
 *
 * <p>因此这里只存「四定位 × 6 级」的数值表 + 每个角色的定位与冷却，
 * 避免把同一份模板抄 30 遍。改数值只需要改 {@code config/dice_game/skills.json}。</p>
 *
 * <p>数值语义：每级是**增量**，{@link #totals(int, int)} 会把 1..level 累加。
 * 例外（§A5）：只有 {@code coinPercent} 每级配的是**绝对值**（文案写「提升至 110%」），
 * 取「最后一个 &gt; 0 的等级」而不是累加；{@code easier} 同理取最后一个非空值。
 * <b>{@code chip2} / {@code chip3} 已于 2026-11-17 改为累加</b>（用户定稿：
 * 「不论触发地块筹码格的概率还是购买筹码时刷出的概率，都是叠加」），
 * 与 {@code chipTile} / {@code cardShop} 同款语义。</p>
 */
public final class Skills {

    /** 四定位代号（与文案一致） */
    public static final String DPS = "DPS";
    public static final String SUB = "SUB";
    public static final String MONEY = "MONEY";
    public static final String UTIL = "UTIL";

    /** 能量上限基础值（用户 m13910：初始 3，技能卡升级总计 +3 → 共 6） */
    public static int energyBase = 3;
    /** 怪物（PvE 守方）在基础值上额外给的能量，保持旧版难度 */
    public static int mobEnergyBonus = 3;
    /** 主动技能默认冷却（秒）。用户 2026-11-17 定稿：其余角色 120s（枪匠/老板娘 90s、清扫机器人 150s 见 defaults） */
    public static int cooldownDefault = 120;
    /** 金币获取百分比（<100 会变少） */
    public static int coinGainPercent = 110;
    /** 每层赏金带来的金币加成百分比（用户 m13863：×（1 + 层数 × 10%）） */
    public static int bountyCoinPercent = 10;
    /** 路径上筹码格 / 卡牌商店 / 抽奖格的出现概率（百分比，其余随机格平分剩余） */
    public static double tileChanceChip = 2.0D;
    public static double tileChanceCardShop = 2.0D;
    public static double tileChanceLottery = 2.0D;
    /** 「更容易出现某类筹码」：该体系筹码占所有出现的比例（%，用户 m14103） */
    public static int easySystemPercent = 60;

    /** 单级增量 */
    public static final class Level {
        public int attack;
        public int energy;
        public int armor;
        public int diceBonus;
        public int maxHealth;
        public int freeReroll;
        public int slotPoints;
        public int freeShield;
        public int coinPercent;
        public double moveSpeed;
        public double chip2;
        public double chip3;
        public double chipTile;
        public double cardShop;
        public String easier = "";
        public boolean bountySkillCoin;
    }

    /** 单角色配置 */
    public static final class RoleCfg {
        public String kind = UTIL;
        public int cooldown = 120;
    }

    /** 配置文件根对象 */
    public static final class Data {
        public int energyBase = 3;
        public int mobEnergyBonus = 3;
        public int cooldownDefault = 120;
        public int coinGainPercent = 110;
        public int bountyCoinPercent = 10;
        public double tileChanceChip = 2.0D;
        public double tileChanceCardShop = 2.0D;
        public double tileChanceLottery = 2.0D;
        public int easySystemPercent = 60;
        public Map<String, List<Level>> kinds = new LinkedHashMap<>();
        /** 每定位 1→6 级的金币消耗（第 6 项是满级后的占位，实际只用前 5 项） */
        public Map<String, int[]> levelCoins = new LinkedHashMap<>();
        public Map<String, RoleCfg> roles = new LinkedHashMap<>();
        /** 单角色单级覆盖：角色名 → 等级(1~6) → 整级数值 */
        public Map<String, Map<Integer, Level>> roleLevels = new LinkedHashMap<>();
    }

    /** 累加后的总加成（给运行时用） */
    public record Totals(int attack, int energy, int armor, int diceBonus, int maxHealth,
                         int freeReroll, int slotPoints, int freeShield, int coinPercent,
                         double moveSpeed, double chip2, double chip3, double chipTile, double cardShop,
                         String easier, boolean bountySkillCoin) {
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static Map<String, List<Level>> kinds = defaults().kinds;
    private static Map<String, int[]> levelCoins = defaults().levelCoins;
    private static Map<String, RoleCfg> roles = defaults().roles;
    private static Map<String, Map<Integer, Level>> roleLevels = defaults().roleLevels;
    private static boolean loaded;

    private Skills() {
    }

    public static Path path() {
        return FMLPaths.CONFIGDIR.get().resolve("dice_game").resolve("skills.json");
    }

    public static void load() {
        Path p = path();
        try {
            if (!Files.exists(p)) {
                save();
                loaded = true;
                return;
            }
            Data d = GSON.fromJson(Files.readString(p, StandardCharsets.UTF_8), Data.class);
            if (d != null) {
                energyBase = Math.max(1, d.energyBase);
                mobEnergyBonus = Math.max(0, d.mobEnergyBonus);
                cooldownDefault = Math.max(1, d.cooldownDefault);
                coinGainPercent = Math.max(0, d.coinGainPercent);
                bountyCoinPercent = Math.max(0, d.bountyCoinPercent);
                tileChanceChip = Math.max(0.0D, d.tileChanceChip);
                tileChanceCardShop = Math.max(0.0D, d.tileChanceCardShop);
                tileChanceLottery = Math.max(0.0D, d.tileChanceLottery);
                easySystemPercent = Math.max(0, Math.min(100, d.easySystemPercent));
                if (d.kinds != null && d.kinds.size() >= 4) {
                    kinds = d.kinds;
                }
                if (d.levelCoins != null && d.levelCoins.size() >= 4) {
                    levelCoins = d.levelCoins;
                }
                if (d.roles != null && !d.roles.isEmpty()) {
                    roles = d.roles;
                }
                if (d.roleLevels != null) {
                    // 单角色单级覆盖：配置里没写就用默认（清扫机器人 3 级 0.02）
                    roleLevels.putAll(d.roleLevels);
                }
            }
            loaded = true;
            DiceGameMod.LOGGER.info("[技能] 配置已加载：{}（{} 个角色）", p, roles.size());
        } catch (Exception e) {
            loaded = true;
            DiceGameMod.LOGGER.warn("[技能] 配置读取失败，使用默认值：{}", e.toString());
        }
    }

    public static void ensureLoaded() {
        if (!loaded) {
            load();
        }
    }

    public static void save() {
        Data d = new Data();
        d.roleLevels = roleLevels;
        d.energyBase = energyBase;
        d.mobEnergyBonus = mobEnergyBonus;
        d.cooldownDefault = cooldownDefault;
        d.coinGainPercent = coinGainPercent;
        d.bountyCoinPercent = bountyCoinPercent;
        d.tileChanceChip = tileChanceChip;
        d.tileChanceCardShop = tileChanceCardShop;
        d.tileChanceLottery = tileChanceLottery;
        d.easySystemPercent = easySystemPercent;
        d.kinds = kinds;
        d.levelCoins = levelCoins;
        d.roles = roles;
        try {
            Path p = path();
            Files.createDirectories(p.getParent());
            Files.writeString(p, GSON.toJson(d), StandardCharsets.UTF_8);
        } catch (Exception e) {
            DiceGameMod.LOGGER.warn("[技能] 配置写出失败：{}", e.toString());
        }
    }

    // ---- 查询 ----

    public static String kindOf(int roleIndex) {
        RoleCfg cfg = cfgOf(roleIndex);
        return cfg == null ? UTIL : cfg.kind;
    }

    public static int cooldownOf(int roleIndex) {
        RoleCfg cfg = cfgOf(roleIndex);
        return cfg == null ? cooldownDefault : Math.max(1, cfg.cooldown);
    }

    private static RoleCfg cfgOf(int roleIndex) {
        ensureLoaded();
        if (roleIndex < 1) {
            return null;
        }
        return roles.get(String.format("role_%02d", roleIndex));
    }

    /** 该定位 1..level 级的累计加成；level 超出范围按最大级数算 */
    /**
     * 按角色取总加成：先走定位模板，再看该角色是否有「单级覆盖」（{@code roleLevels}）。
     * 覆盖是整级替换，用于个别角色的例外数值（如清扫机器人 3 级移动速度 0.02）。
     */
    public static Totals totals(String kind, int level) {
        return totals("", kind, level);
    }

    public static Totals totals(String role, String kind, int level) {
        ensureLoaded();
        List<Level> list = kinds.get(kind);
        int attack = 0;
        int energy = 0;
        int armor = 0;
        int diceBonus = 0;
        int maxHealth = 0;
        int freeReroll = 0;
        int slotPoints = 0;
        int freeShield = 0;
        int coinPercent = 100;
        double moveSpeed = 0.0D;
        double chip2 = 0.0D;
        double chip3 = 0.0D;
        double chipTile = 0.0D;
        double cardShop = 0.0D;
        String easier = "";
        boolean bountySkillCoin = false;
        if (list != null) {
            int upto = Math.min(level, list.size());
            Map<Integer, Level> perLevel = roleLevels.get(role);
            for (int i = 0; i < upto; i++) {
                Level l = list.get(i);
                if (perLevel != null && perLevel.containsKey(i + 1)) {
                    l = perLevel.get(i + 1);
                }
                if (l == null) {
                    continue;
                }
                attack += l.attack;
                energy += l.energy;
                armor += l.armor;
                diceBonus += l.diceBonus;
                maxHealth += l.maxHealth;
                freeReroll += l.freeReroll;
                slotPoints += l.slotPoints;
                freeShield += l.freeShield;
                if (l.coinPercent > 0) {
                    coinPercent = l.coinPercent;
                }
                moveSpeed += l.moveSpeed;
                // 2/3 槽筹码刷出概率是「每级增量」，累加（用户 2026-11-17 定稿）。
                // 文案 1/2/3 级写 +3% / +6% / +9% 是各级增量，累加后 3 级 = +18%。
                // 依据：文案第 3 行「在基础概率上直接增加 x 个百分点」+ 用户确认
                //       「2 槽作为中坚筹码，3+6+9 这个概率不算高」。
                // 与 chipTile / cardShop 同款累加语义。
                // ⚠ 与 coinPercent 不同：后者文案写「金币获取量提升至 110%」，
                //    是绝对值（「提升至」），保持覆盖，不要跟着改成累加。
                // ⚠ 也别再改回「取最后一级」：那会让 3 级只有 +9 个百分点，
                //    且副输出 6 级的 +2 会变成「6 级 3 槽概率反而低于 3 级」的倒退。
                chip2 += l.chip2;
                chip3 += l.chip3;
                chipTile += l.chipTile;
                cardShop += l.cardShop;
                if (l.easier != null && !l.easier.isBlank()) {
                    easier = l.easier;
                }
                bountySkillCoin = bountySkillCoin || l.bountySkillCoin;
            }
        }
        return new Totals(attack, energy, armor, diceBonus, maxHealth, freeReroll, slotPoints, freeShield,
                coinPercent, moveSpeed, chip2, chip3, chipTile, cardShop, easier, bountySkillCoin);
    }

    /** 角色能量上限：基础 + 技能卡等级加成（用户 m13910：初始 3，最高 6） */
    public static int energyMax(int roleIndex, int level) {
        if (roleIndex < 1) {
            return energyBase;
        }
        return energyBase + totals(kindOf(roleIndex), level).energy();
    }

    /** 某定位升到第 level 级需要的金币（level 为「当前等级」，1 基） */
    public static int coinsForLevel(String kind, int level) {
        ensureLoaded();
        int[] arr = levelCoins.get(kind);
        if (arr == null || arr.length == 0) {
            return 0;
        }
        int idx = Math.max(0, Math.min(arr.length - 1, level - 1));
        return arr[idx];
    }

    /** 该玩家的金币获取百分比（默认 100） */
    public static int coinPercentOf(net.minecraft.server.level.ServerPlayer player) {
        int role = com.besson.dice_game.data.RoleState.roleIndex(player);
        if (role < 1) {
            return 100;
        }
        int level = com.besson.dice_game.data.RoleState.level(player);
        return totals(kindOf(role), level).coinPercent();
    }

    /**
     * 该玩家的「每层赏金加成百分比」（默认 10）。
     *
     * <p>与 {@link #coinPercentOf} 不同：{@link #bountyCoinPercent} 目前是
     * <b>全局</b>配置项（skills.json 顶层），四定位的 1~6 级表里没有「赏金每层百分比」这一列，
     * 所以这里直接返回全局值，不按等级累加。保留 {@code player} 形参是为了将来接技能卡时不改签名。</p>
     *
     * <p>唯一消费方：{@code data/BountyFormula#percentPerLayer}。</p>
     */
    public static int bountyCoinPercentOf(net.minecraft.server.level.ServerPlayer player) {
        ensureLoaded();
        return Math.max(0, bountyCoinPercent);
    }

    /** 技能卡等级带来的免费刷新次数（4 级 / 6 级各 +1） */
    public static int freeRerolls(int roleIndex, int level) {
        if (roleIndex < 1) {
            return 0;
        }
        return totals(kindOf(roleIndex), level).freeReroll();
    }

    /** 技能卡等级带来的免费屏蔽名额（3 级起 2 个） */
    public static int freeShields(int roleIndex, int level) {
        if (roleIndex < 1) {
            return 0;
        }
        return totals(kindOf(roleIndex), level).freeShield();
    }

    /**
     * 该玩家的「筹码格概率加成」（<b>百分点</b>，不是倍数）。
     *
     * <p>文案「筹码格概率+3%」的语义：在全局基础概率 {@link #tileChanceChip}（默认 2%）
     * 之上<b>直接加 3 个百分点</b>，与 {@code ChipShopManager#rollCost} 对「n 槽筹码概率+x%」
     * 的处理完全一致（§A5b）。{@code chipTile} 在 {@link #totals} 里是 {@code +=} 累加，
     * 所以 4/5/6 级的 3%/6%/3% 会叠成 12 个百分点（基础 2% → 14%）。</p>
     *
     * <p>唯一消费方：{@code tile/TileResolver#pickTile}。</p>
     */
    public static double chipTileBonusOf(net.minecraft.server.level.ServerPlayer player) {
        if (player == null) {
            return 0.0D;
        }
        int role = com.besson.dice_game.data.RoleState.roleIndex(player);
        if (role < 1) {
            return 0.0D;
        }
        int level = com.besson.dice_game.data.RoleState.level(player);
        return Math.max(0.0D, totals(kindOf(role), level).chipTile());
    }

    /**
     * 该玩家的「卡牌商店概率加成」（<b>百分点</b>）。
     *
     * <p>语义同 {@link #chipTileBonusOf}：加在全局基础 {@link #tileChanceCardShop}（默认 2%）
     * 之上，{@code cardShop} 在 {@link #totals} 里是 {@code +=} 累加。
     * 钱辅 1/4/5/6 级的 12%/6%/6%/6% 会叠成 30 个百分点（基础 2% → 32%）。</p>
     *
     * <p>唯一消费方：{@code tile/TileResolver#pickTile}。</p>
     */
    public static double cardShopBonusOf(net.minecraft.server.level.ServerPlayer player) {
        if (player == null) {
            return 0.0D;
        }
        int role = com.besson.dice_game.data.RoleState.roleIndex(player);
        if (role < 1) {
            return 0.0D;
        }
        int level = com.besson.dice_game.data.RoleState.level(player);
        return Math.max(0.0D, totals(kindOf(role), level).cardShop());
    }

    // ---- 默认值（照抄文案） ----

    private static Level lv(String easier) {
        Level l = new Level();
        l.easier = easier;
        return l;
    }

    private static Data defaults() {
        Data d = new Data();
        List<Level> dps = new ArrayList<>();
        Level a = lv("");
        a.attack = 1;
        a.energy = 1;
        a.chip2 = 3.0D;
        a.chip3 = 0.6D;
        dps.add(a);
        a = lv("");
        a.attack = 2;
        a.energy = 2;
        a.chip2 = 6.0D;
        a.chip3 = 1.0D;
        dps.add(a);
        a = lv("");
        a.attack = 1;
        a.moveSpeed = 0.01D;
        a.energy = 1;
        a.diceBonus = 2;
        a.chip2 = 9.0D;
        a.chip3 = 3.0D;
        dps.add(a);
        a = lv("");
        a.chipTile = 3.0D;
        a.freeReroll = 1;
        a.slotPoints = 1;
        dps.add(a);
        a = lv("");
        a.chipTile = 6.0D;
        a.freeShield = 2;
        a.slotPoints = 2;
        dps.add(a);
        a = lv("mark");
        a.chipTile = 3.0D;
        a.freeReroll = 1;
        a.slotPoints = 3;
        dps.add(a);
        d.kinds.put(DPS, dps);

        List<Level> sub = new ArrayList<>();
        a = lv("");
        a.attack = 1;
        a.energy = 1;
        a.chip2 = 3.0D;
        a.chip3 = 0.6D;
        sub.add(a);
        a = lv("");
        a.energy = 1;
        a.chip2 = 6.0D;
        a.chip3 = 1.0D;
        sub.add(a);
        // 副输出 3 级（角色升级文案.txt 第 16 行原文）：
        // 「攻击力+1，护甲值+1，星斗场能量上限+1，骰点结果+1，2槽筹码概率+9%，3槽筹码概率+3%」
        // ⚠ diceBonus 之前漏配（主输出 3 级 :416 与清扫机器人覆盖 :565 都有，副输出无），
        // 消费方 DiceItem 已就绪，属纯数据漏配。文案是「骰点结果+1」（主输出是 +2，别抄错）。
        //
        // ★ 2026-11-21 用户裁定：moveSpeed = 0.01 **保留**（与主输出 3 级一致），
        //   并在文案 role.upgrade.sub.3 里补上「移动速度+0.01」—— 此前是代码有、文案无。
        a = lv("");
        a.attack = 1;
        a.moveSpeed = 0.01D;
        a.armor = 1;
        a.energy = 1;
        a.diceBonus = 1;
        a.chip2 = 9.0D;
        a.chip3 = 3.0D;
        sub.add(a);
        a = lv("");
        a.chipTile = 3.0D;
        a.freeReroll = 1;
        a.slotPoints = 1;
        sub.add(a);
        a = lv("");
        a.chipTile = 6.0D;
        a.freeShield = 2;
        a.slotPoints = 2;
        sub.add(a);
        // 副输出 6 级（用户 2026-11-17 文案更新）：
        // 「筹码格概率+3%，3槽筹码概率+2%，筹码免费刷新次数+1，筹码点数上限+3」
        // 不再提「更容易出现攻击类筹码」，所以 easier 置空；新增 chip3 = 2%。
        //
        // ⚠ 语义（2026-11-17 用户定稿）：chip3 是**累加**，不是覆盖。
        // 用户原话：「副输出 6 级就按文案走，是 3 点数筹码出现概率在之前累计的基础上继续 +2%」。
        // 所以 6 级玩家的 3 槽概率加成 = 3 级 3.0 + 本级 2.0 = 5.0 个百分点（4/5 级未配 chip3）。
        // 旧注释说的「覆盖会让 6 级低于 3 级」正是改成累加要解决的问题，那段说明已作废。
        a = lv("");
        a.chipTile = 3.0D;
        a.chip3 = 2.0D;
        a.freeReroll = 1;
        a.slotPoints = 3;
        sub.add(a);
        d.kinds.put(SUB, sub);

        List<Level> money = new ArrayList<>();
        a = lv("");
        a.cardShop = 12.0D;
        a.energy = 1;
        a.chip2 = 3.0D;
        a.chip3 = 0.6D;
        money.add(a);
        a = lv("");
        a.coinPercent = 110;
        a.energy = 1;
        a.chip2 = 6.0D;
        a.chip3 = 1.0D;
        money.add(a);
        // 钱辅 3 级：★ 2026-11-21 用户裁定「删掉移动速度代码，和文案保持一致」——
        //   原实现多给 moveSpeed = 0.05，但 role.upgrade.money.3 文案里没有这一项，已删除。
        a = lv("");
        a.armor = 1;
        a.energy = 1;
        a.chip2 = 9.0D;
        a.chip3 = 3.0D;
        a.bountySkillCoin = true;
        money.add(a);
        a = lv("");
        a.cardShop = 6.0D;
        a.freeReroll = 1;
        a.slotPoints = 1;
        money.add(a);
        a = lv("");
        a.cardShop = 6.0D;
        a.freeShield = 2;
        a.slotPoints = 2;
        money.add(a);
        a = lv("bounty");
        a.cardShop = 6.0D;
        a.freeReroll = 1;
        a.slotPoints = 3;
        money.add(a);
        d.kinds.put(MONEY, money);

        List<Level> util = new ArrayList<>();
        a = lv("");
        a.cardShop = 6.0D;
        a.energy = 1;
        a.chip2 = 3.0D;
        a.chip3 = 0.6D;
        util.add(a);
        a = lv("");
        a.maxHealth = 4;
        a.energy = 1;
        a.chip2 = 6.0D;
        a.chip3 = 1.0D;
        util.add(a);
        // 功能辅 3 级：★ 2026-11-21 用户裁定「删掉移动速度代码，和文案保持一致」——
        //   原实现多给 moveSpeed = 0.05，但 role.upgrade.util.3 文案里没有这一项，已删除。
        a = lv("");
        a.armor = 2;
        a.energy = 1;
        a.chip2 = 9.0D;
        a.chip3 = 3.0D;
        a.bountySkillCoin = true;
        util.add(a);
        a = lv("");
        a.cardShop = 6.0D;
        a.freeReroll = 1;
        a.slotPoints = 1;
        util.add(a);
        a = lv("");
        a.chipTile = 6.0D;
        a.freeShield = 2;
        a.slotPoints = 2;
        util.add(a);
        a = lv("heal");
        a.chipTile = 6.0D;
        a.freeReroll = 1;
        a.slotPoints = 3;
        util.add(a);
        d.kinds.put(UTIL, util);

        // §147：单角色单级覆盖——清扫机器人 3 级移动速度是 0.02（其它主输出仍 0.01）
        Level sweep = lv("");
        sweep.attack = 1;
        sweep.moveSpeed = 0.02D;
        sweep.energy = 1;
        sweep.diceBonus = 2;
        sweep.chip2 = 9.0D;
        sweep.chip3 = 3.0D;
        d.roleLevels.put("清扫机器人", Map.of(3, sweep));

        // 升级金币（用户 m13863 的文案：四定位各不相同）
        d.levelCoins.put(DPS, new int[] {15, 20, 25, 30, 35, 40});
        d.levelCoins.put(SUB, new int[] {10, 20, 25, 30, 35, 40});
        d.levelCoins.put(MONEY, new int[] {10, 15, 20, 20, 25, 30});
        d.levelCoins.put(UTIL, new int[] {10, 20, 25, 30, 35, 40});

        // 30 个角色的定位与冷却（用户 m13863 / m13910）
        // 定位不再在本文件硬编码：唯一权威是 RoleUpgrades.KINDS（每行都标注了角色名，
        // 按 role_01 … role_30 顺序，与 RoleCards.NAMES 一一对应）。
        // 本文件只负责把枚举名（DPS / SUB / MONEY / UTIL）取成 Skills 的四定位代号字符串。
        for (int i = 0; i < RoleUpgrades.KINDS.size(); i++) {
            RoleCfg cfg = new RoleCfg();
            cfg.kind = RoleUpgrades.KINDS.get(i).name();
            cfg.cooldown = 120;
            d.roles.put(String.format("role_%02d", i + 1), cfg);
        }
        // 用户 2026-11-17 定稿（角色升级文案.txt 第 45 行原文）：
        //   「技能卡主动技能默认冷却120s，枪匠、老板娘冷却90s，清扫机器人冷却150s」
        // 单位是**秒**；消费方 RoleSkills 统一 ×20 转 tick（120s=2400 / 90s=1800 / 150s=3000）。
        d.roles.get("role_23").cooldown = 90;    // 枪匠
        d.roles.get("role_01").cooldown = 90;    // 老板娘
        d.roles.get("role_15").cooldown = 150;   // 清扫机器人
        return d;
    }
}
