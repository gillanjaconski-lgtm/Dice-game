package com.besson.dice_game.config;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import com.besson.dice_game.DiceGameMod;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.neoforged.fml.loading.FMLPaths;

/**
 * 经济与商店的可调参数（§128）。
 *
 * <p>用户要求「所有内容最好写成可配置文件而不是硬编码，因为后续技能卡的效果会修改部分内容」，
 * 所以价格、货架件数、屏蔽价、刷新价、手续费、抽奖价全部集中到这里。</p>
 *
 * <p>文件位置：{@code config/dice_game/economy.json}；首次运行自动写出默认值。
 * 改完用 {@code /dice_game_reload} 或重启生效。</p>
 */
public final class Economy {

    // ---- 筹码商店 ----
    /** 基础价 */
    public static int chipBasePrice = 15;
    /** 玩家筹码点数超过阈值后的价格 */
    public static int chipHighPrice = 25;
    /** 触发高价所需的最小筹码点数（严格大于） */
    public static int chipHighThreshold = 12;
    /** 一页几件 */
    public static int chipItemCount = 3;
    /** 第一次重抽价，之后每次翻倍 */
    public static int rerollBase = 5;
    /** 重抽是否翻倍（false 则每次同价） */
    public static boolean rerollDoubling = true;
    /** 付费重抽次数上限 */
    public static int maxRerolls = 5;
    /**
     * 屏蔽体系的单价（第 N 个屏蔽各自加多少，不是累计价）。
     *
     * <p>用户 m13601 裁定：屏蔽 1 加 5、屏蔽 2 加 5、屏蔽 3 加 10、屏蔽 4 加 15、屏蔽 5 加 15，
     * 五个全屏蔽共 +50，基础价 15 → **总价 65**。
     * §134 之前这里误写成累计价 {@code {5,10,20,35,50}}，五个全屏蔽会加到 135。</p>
     */
    public static int[] shieldCosts = {5, 5, 10, 15, 15};
    /** 各槽位出现权重：1 槽 / 2 槽 / 3 槽 */
    public static double[] slotWeights = {0.90, 0.096, 0.004};
    /** 技能卡 5 级起，前 N 个屏蔽免费 */
    public static int shieldFreeAtLevel5 = 1;
    /** 技能卡等级达到该值时，免费刷新 +1（4 级与 6 级各 +1） */
    public static int[] freeRerollLevels = {4, 6};

    // ---- 卡牌商店 ----
    /** 一页几张 */
    public static int cardItemCount = 3;

    // ---- 转账 ----
    /** 手续费百分比（付款方多付，向上取整） */
    public static int transferFeePercent = 10;
    /** 转账金额低于该值时免手续费（用户 m13790：<6 不收） */
    public static int transferFreeBelow = 6;
    /** 转账双方不在同一维度时，额外加收的百分比 */
    public static int transferCrossDimPercent = 10;
    /** 默认转账金额 */
    public static int transferDefault = 5;

    // ---- 抽奖格 ----
    public static int lotteryPriceOne = 10;
    public static int lotteryPriceTen = 100;
    /** 技能卡出现概率 */
    public static double packSkillChance = 0.05D;
    /** 连续多少张没技能卡后必出 */
    public static int packPity = 40;

    // ---- 决斗 ----
    /**
     * 同一玩家身上最多同时存在几个「追击」（§160）。
     *
     * <p>用户裁定「NBT 无硬上限」，但每多一条追击 = 决斗里多一个 0.6 秒节拍，
     * 所以这里留一个软上限：超出后 FIFO 顶掉最早获得的那条。设为 {@code -1} 即无上限。</p>
     */
    public static int maxChases = 6;
    /** 「追击」每次触发与下一个之间的间隔（tick）。0.6 秒 = 12t，避开原版无敌帧硬窗口。 */
    public static int chaseIntervalTicks = 12;
    /** 「追击」持续时间（秒） */
    public static int chaseSeconds = 90;

    /**
     * 枪匠「潜能突破」副技能（冲刺 + 5 连射）的独立冷却（tick）。
     *
     * <p>用户 m16607：3.4 秒 = 68 tick。文案写「主动技能冷却期间可再次使用」，
     * 因此它与主动的 150 秒是两条独立计时。</p>
     */
    public static int gunsmithSubCooldownTicks = 68;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static boolean loaded;

    private Economy() {
    }

    public static Path path() {
        return FMLPaths.CONFIGDIR.get().resolve("dice_game").resolve("economy.json");
    }

    /** 读配置；文件不存在就写一份默认的 */
    public static void load() {
        Path p = path();
        try {
            if (!Files.exists(p)) {
                save();
                loaded = true;
                return;
            }
            String text = Files.readString(p, StandardCharsets.UTF_8);
            JsonObject root = JsonParser.parseString(text).getAsJsonObject();
            chipBasePrice = getInt(root, "chipBasePrice", chipBasePrice);
            chipHighPrice = getInt(root, "chipHighPrice", chipHighPrice);
            chipHighThreshold = getInt(root, "chipHighThreshold", chipHighThreshold);
            chipItemCount = Math.max(1, getInt(root, "chipItemCount", chipItemCount));
            rerollBase = getInt(root, "rerollBase", rerollBase);
            rerollDoubling = getBool(root, "rerollDoubling", rerollDoubling);
            maxRerolls = Math.max(0, getInt(root, "maxRerolls", maxRerolls));
            shieldCosts = getInts(root, "shieldCosts", shieldCosts);
            slotWeights = getDoubles(root, "slotWeights", slotWeights);
            shieldFreeAtLevel5 = Math.max(0, getInt(root, "shieldFreeAtLevel5", shieldFreeAtLevel5));
            freeRerollLevels = getInts(root, "freeRerollLevels", freeRerollLevels);
            cardItemCount = Math.max(1, getInt(root, "cardItemCount", cardItemCount));
            transferFeePercent = Math.max(0, getInt(root, "transferFeePercent", transferFeePercent));
            transferFreeBelow = Math.max(0, getInt(root, "transferFreeBelow", transferFreeBelow));
            transferCrossDimPercent = Math.max(0,
                    getInt(root, "transferCrossDimPercent", transferCrossDimPercent));
            transferDefault = Math.max(1, getInt(root, "transferDefault", transferDefault));
            lotteryPriceOne = Math.max(0, getInt(root, "lotteryPriceOne", lotteryPriceOne));
            lotteryPriceTen = Math.max(0, getInt(root, "lotteryPriceTen", lotteryPriceTen));
            packSkillChance = getDouble(root, "packSkillChance", packSkillChance);
            packPity = Math.max(1, getInt(root, "packPity", packPity));
            maxChases = getInt(root, "maxChases", maxChases);
            chaseIntervalTicks = Math.max(1, getInt(root, "chaseIntervalTicks", chaseIntervalTicks));
            chaseSeconds = Math.max(1, getInt(root, "chaseSeconds", chaseSeconds));
            gunsmithSubCooldownTicks = Math.max(1,
                    getInt(root, "gunsmithSubCooldownTicks", gunsmithSubCooldownTicks));
            loaded = true;
            DiceGameMod.LOGGER.info("[经济] 配置已加载：{}", p);
        } catch (Exception e) {
            loaded = true;
            DiceGameMod.LOGGER.warn("[经济] 配置读取失败，使用默认值：{}", e.toString());
        }
    }

    public static void ensureLoaded() {
        if (!loaded) {
            load();
        }
    }

    /** 写回当前值（首次生成 / 手动保存） */
    public static void save() {
        JsonObject root = new JsonObject();
        root.addProperty("chipBasePrice", chipBasePrice);
        root.addProperty("chipHighPrice", chipHighPrice);
        root.addProperty("chipHighThreshold", chipHighThreshold);
        root.addProperty("chipItemCount", chipItemCount);
        root.addProperty("rerollBase", rerollBase);
        root.addProperty("rerollDoubling", rerollDoubling);
        root.addProperty("maxRerolls", maxRerolls);
        root.add("shieldCosts", GSON.toJsonTree(shieldCosts));
        root.add("slotWeights", GSON.toJsonTree(slotWeights));
        root.addProperty("shieldFreeAtLevel5", shieldFreeAtLevel5);
        root.add("freeRerollLevels", GSON.toJsonTree(freeRerollLevels));
        root.addProperty("cardItemCount", cardItemCount);
        root.addProperty("transferFeePercent", transferFeePercent);
        root.addProperty("transferFreeBelow", transferFreeBelow);
        root.addProperty("transferCrossDimPercent", transferCrossDimPercent);
        root.addProperty("transferDefault", transferDefault);
        root.addProperty("lotteryPriceOne", lotteryPriceOne);
        root.addProperty("lotteryPriceTen", lotteryPriceTen);
        root.addProperty("packSkillChance", packSkillChance);
        root.addProperty("packPity", packPity);
        root.addProperty("maxChases", maxChases);
        root.addProperty("chaseIntervalTicks", chaseIntervalTicks);
        root.addProperty("chaseSeconds", chaseSeconds);
        root.addProperty("gunsmithSubCooldownTicks", gunsmithSubCooldownTicks);
        try {
            Path p = path();
            Files.createDirectories(p.getParent());
            Files.writeString(p, GSON.toJson(root), StandardCharsets.UTF_8);
        } catch (Exception e) {
            DiceGameMod.LOGGER.warn("[经济] 配置写出失败：{}", e.toString());
        }
    }

    /** 第 index 个屏蔽的价格（index 从 0 开始） */
    public static int shieldCost(int index) {
        if (index < 0) {
            return 0;
        }
        if (index < shieldCosts.length) {
            return shieldCosts[index];
        }
        return shieldCosts.length == 0 ? 0 : shieldCosts[shieldCosts.length - 1];
    }

    /** 某一座号的重抽价（0 基） */
    public static int rerollCost(int rerolls) {
        if (rerollDoubling) {
            return rerollBase << Math.min(20, Math.max(0, rerolls));
        }
        return rerollBase;
    }

    /** 技能卡等级带来的永久免费刷新次数 */
    /**
     * 转账手续费：金额低于 {@link #transferFreeBelow} 免收；否则收 {@link #transferFeePercent}%，
     * 双方不同维度再额外加 {@link #transferCrossDimPercent}%（均向上取整）。
     */
    public static int transferFee(int amount, boolean crossDim) {
        if (amount <= 0 || amount < transferFreeBelow) {
            return 0;
        }
        // 用户 m13845：跨维度不是「再加一笔」，而是把总费率直接加到 20%
        int rate = transferFeePercent + (crossDim ? transferCrossDimPercent : 0);
        return (int) Math.ceil(amount * (double) rate / 100.0);
    }

    public static int freeRerollsForLevel(int level) {
        int n = 0;
        for (int lv : freeRerollLevels) {
            if (level >= lv) {
                n++;
            }
        }
        return n;
    }

    /** 技能卡 5 级起前 N 个屏蔽免费 */
    public static int freeShieldsForLevel(int level) {
        return level >= 5 ? shieldFreeAtLevel5 : 0;
    }

    // ---- JSON 取值小工具（全部带默认值，字段缺失不会炸） ----
    private static int getInt(JsonObject o, String k, int def) {
        try {
            return o.has(k) ? o.get(k).getAsInt() : def;
        } catch (Exception e) {
            return def;
        }
    }

    private static double getDouble(JsonObject o, String k, double def) {
        try {
            return o.has(k) ? o.get(k).getAsDouble() : def;
        } catch (Exception e) {
            return def;
        }
    }

    private static boolean getBool(JsonObject o, String k, boolean def) {
        try {
            return o.has(k) ? o.get(k).getAsBoolean() : def;
        } catch (Exception e) {
            return def;
        }
    }

    private static int[] getInts(JsonObject o, String k, int[] def) {
        try {
            if (!o.has(k) || !o.get(k).isJsonArray()) {
                return def;
            }
            var arr = o.getAsJsonArray(k);
            int[] out = new int[arr.size()];
            for (int i = 0; i < out.length; i++) {
                out[i] = arr.get(i).getAsInt();
            }
            return out.length == 0 ? def : out;
        } catch (Exception e) {
            return def;
        }
    }

    private static double[] getDoubles(JsonObject o, String k, double[] def) {
        try {
            if (!o.has(k) || !o.get(k).isJsonArray()) {
                return def;
            }
            var arr = o.getAsJsonArray(k);
            double[] out = new double[arr.size()];
            for (int i = 0; i < out.length; i++) {
                out[i] = arr.get(i).getAsDouble();
            }
            return out.length == 0 ? def : out;
        } catch (Exception e) {
            return def;
        }
    }
}
