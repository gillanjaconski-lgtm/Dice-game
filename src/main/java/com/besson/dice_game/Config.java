package com.besson.dice_game;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * 模组配置。
 *
 * <p>CLIENT：演出相关数值（改完在「模组 → 骰子游戏 → 配置」里调，无需重编译）</p>
 * <p>COMMON：玩法数值（冷却、地块概率等）</p>
 */
public final class Config {

    // ---------------------------------------------------------------
    // CLIENT：骰子演出
    // ---------------------------------------------------------------
    public static final ModConfigSpec CLIENT_SPEC;
    public static final ModConfigSpec.DoubleValue DICE_SIZE_RATIO;
    public static final ModConfigSpec.DoubleValue DICE_CENTER_Y;
    public static final ModConfigSpec.DoubleValue DICE_LIFT;
    public static final ModConfigSpec.DoubleValue DICE_TWO_GAP;
    public static final ModConfigSpec.DoubleValue DICE_TWO_SCALE;
    public static final ModConfigSpec.DoubleValue DICE_WAIT_BEFORE;
    public static final ModConfigSpec.DoubleValue DICE_SPIN_TIME;
    public static final ModConfigSpec.DoubleValue DICE_RESULT_DELAY;
    public static final ModConfigSpec.DoubleValue DICE_WAIT_AFTER;
    public static final ModConfigSpec.DoubleValue DICE_RESULT_SHOW;
    public static final ModConfigSpec.DoubleValue DICE_SPIN_MAX;
    public static final ModConfigSpec.DoubleValue DICE_RAMP_UP;
    public static final ModConfigSpec.DoubleValue DICE_RAMP_HOLD;

    // 星斗场进入提示
    public static final ModConfigSpec.IntValue COMBAT_HUD_DX;
    public static final ModConfigSpec.IntValue COMBAT_HUD_DY;
    public static final ModConfigSpec.IntValue COMBAT_HUD_SIZE;

    // 筹码层数 / 方块值 HUD（企划 §2 §3 §9）
    public static final ModConfigSpec.IntValue CHIP_HUD_DX;
    public static final ModConfigSpec.IntValue CHIP_HUD_DY;
    public static final ModConfigSpec.IntValue BLOCK_BAR_DX;
    public static final ModConfigSpec.IntValue BLOCK_BAR_DY;
    public static final ModConfigSpec.BooleanValue HUD_AVOID_SPELLS;

    // 小浣熊模型调试
    public static final ModConfigSpec.BooleanValue RACCOON_ANIM;
    public static final ModConfigSpec.BooleanValue RACCOON_GEO_FLIP_X;
    public static final ModConfigSpec.BooleanValue RACCOON_GEO_FLIP_Y;
    public static final ModConfigSpec.BooleanValue RACCOON_GEO_FLIP_Z;
    public static final ModConfigSpec.BooleanValue RACCOON_FLIP_X;
    public static final ModConfigSpec.BooleanValue RACCOON_FLIP_Y;
    public static final ModConfigSpec.BooleanValue RACCOON_FLIP_Z;

    // 岔路口 UI
    public static final ModConfigSpec.DoubleValue CROSSROAD_SCALE;
    public static final ModConfigSpec.IntValue CROSSROAD_OFFSET_X;
    public static final ModConfigSpec.IntValue CROSSROAD_OFFSET_Y;
    public static final ModConfigSpec.DoubleValue CROSSROAD_TOP_RATIO;
    public static final ModConfigSpec.IntValue CROSSROAD_GAP;
    public static final ModConfigSpec.DoubleValue CROSSROAD_HOVER;
    public static final ModConfigSpec.IntValue CROSSROAD_BUTTON_MARGIN;

    // ---------------------------------------------------------------
    // COMMON：玩法
    // ---------------------------------------------------------------
    public static final ModConfigSpec COMMON_SPEC;
    public static final ModConfigSpec.IntValue DICE_COOLDOWN_TICKS;
    public static final ModConfigSpec.IntValue EFFECT_CARD_COOLDOWN_TICKS;
    public static final ModConfigSpec.IntValue POISON_SECONDS;
    public static final ModConfigSpec.DoubleValue THUNDER_STORM_CHANCE;

    static {
        // ---------------- CLIENT ----------------
        ModConfigSpec.Builder client = new ModConfigSpec.Builder();
        client.comment("骰子演出").push("dice_animation");
        DICE_SIZE_RATIO = client.comment("骰子边长 = 屏幕短边 × 该值")
                .defineInRange("size_ratio", 0.20, 0.05, 1.0);
        DICE_CENTER_Y = client.comment("骰子中心高度 = 屏幕高 × 该值")
                .defineInRange("center_y_ratio", 0.22, 0.0, 1.0);
        DICE_LIFT = client.comment("旋转时上浮高度 = 骰子边长 × 该值")
                .defineInRange("lift_ratio", 0.22, 0.0, 1.0);
        DICE_TWO_GAP = client.comment("双骰中心间距 = 单骰边长 × 该值")
                .defineInRange("two_gap", 1.45, 0.5, 3.0);
        DICE_TWO_SCALE = client.comment("双骰时每颗尺寸 = 单骰 × 该值")
                .defineInRange("two_scale", 0.78, 0.3, 1.0);
        DICE_WAIT_BEFORE = client.comment("静止展示时长（秒）")
                .defineInRange("wait_before", 0.20, 0.0, 3.0);
        DICE_SPIN_TIME = client.comment("旋转时长（秒）")
                .defineInRange("spin_time", 1.10, 0.1, 5.0);
        DICE_RESULT_DELAY = client.comment("停止后延迟播结果音效（秒）")
                .defineInRange("result_delay", 0.20, 0.0, 3.0);
        DICE_WAIT_AFTER = client.comment("停止后的方块停留时长（秒）")
                .defineInRange("wait_after", 0.20, 0.0, 3.0);
        DICE_RESULT_SHOW = client.comment("骰点大图停留时长（秒）")
                .defineInRange("result_show", 1.00, 0.1, 5.0);
        DICE_SPIN_MAX = client.comment("最大旋转速度（度/秒）")
                .defineInRange("spin_max", 1800.0, 90.0, 7200.0);
        DICE_RAMP_UP = client.comment("加速阶段时长（秒）")
                .defineInRange("ramp_up", 0.10, 0.0, 2.0);
        client.pop();
        client.comment("星斗场进入提示 HUD").push("combat_hud");
        COMBAT_HUD_DX = client.comment("菱形与准星的水平距离")
                .defineInRange("dx", 7, 0, 100);
        COMBAT_HUD_DY = client.comment("菱形相对准星的垂直偏移")
                .defineInRange("dy", 13, -50, 100);
        COMBAT_HUD_SIZE = client.comment("菱形大小（像素）")
                .defineInRange("size", 7, 7, 32);
        client.pop();
        client.comment("筹码层数与方块值 HUD").push("chip_hud");
        CHIP_HUD_DX = client.comment("层数条目的水平偏移（GUI 像素，正数向右）")
                .defineInRange("layer_dx", 0, -400, 400);
        CHIP_HUD_DY = client.comment("层数条目的垂直偏移（GUI 像素，正数向下）")
                .defineInRange("layer_dy", 0, -400, 400);
        BLOCK_BAR_DX = client.comment("方块值条的水平偏移（GUI 像素，正数向右）")
                .defineInRange("block_bar_dx", 0, -400, 400);
        BLOCK_BAR_DY = client.comment("方块值条的垂直偏移（GUI 像素，正数向下）")
                .defineInRange("block_bar_dy", 0, -400, 400);
        // 2026-11-16：原 BLOCK_BAR_FULL_HIDE（block_bar_hide_when_full）已删除。
        // 它全项目 0 处读取，且与既定行为不符——满值现在的处理是「整体透明度降到 0.42」
        // （企划 2026-11-12），不是隐藏整条。留着一个永不生效、名字还带「仿氦气火烈鸟」的
        // 开关只会误导后续审查。
        HUD_AVOID_SPELLS = client.comment("检测到铁魔法等自带 HUD 的模组时，方块值条上移避让")
                .define("avoid_other_hud", true);
        client.pop();
        client.comment("小浣熊模型调试").push("raccoon");
        RACCOON_ANIM = client.comment("是否播放动画（关掉可查看静态姿态）")
                .define("animation", true);
        RACCOON_GEO_FLIP_X = client.comment("模型 X 轴镜像")
                .define("geo_flip_x", false);
        RACCOON_GEO_FLIP_Y = client.comment("模型上下翻转（倒立时用）")
                .define("geo_flip_y", false);
        RACCOON_GEO_FLIP_Z = client.comment("模型 Z 轴镜像（前后反了时用）")
                .define("geo_flip_z", false);
        RACCOON_FLIP_X = client.comment("动画 X 轴取反")
                .define("anim_flip_x", false);
        RACCOON_FLIP_Y = client.comment("动画 Y 轴取反")
                .define("anim_flip_y", false);
        RACCOON_FLIP_Z = client.comment("动画 Z 轴取反")
                .define("anim_flip_z", false);
        client.pop();
        client.comment("岔路口 UI 布局").push("crossroad");
        CROSSROAD_SCALE = client.comment("整体缩放（1.0 = 原始大小）")
                .defineInRange("scale", 1.0, 0.3, 4.0);
        CROSSROAD_OFFSET_X = client.comment("整体水平偏移（GUI 像素，正数向右）")
                .defineInRange("offset_x", 0, -400, 400);
        CROSSROAD_OFFSET_Y = client.comment("整体垂直偏移（GUI 像素，正数向下）")
                .defineInRange("offset_y", 0, -400, 400);
        CROSSROAD_TOP_RATIO = client.comment("选项区顶部位置 = 屏幕高 × 该值")
                .defineInRange("top_ratio", 0.28, 0.0, 1.0);
        CROSSROAD_GAP = client.comment("选项间距（原始像素，会乘缩放）")
                .defineInRange("gap", 12, 0, 200);
        CROSSROAD_HOVER = client.comment("鼠标悬停时的放大倍率")
                .defineInRange("hover_scale", 1.06, 1.0, 1.5);
        CROSSROAD_BUTTON_MARGIN = client.comment("右下角按钮距屏幕边缘的距离（GUI 像素）")
                .defineInRange("button_margin", 16, 0, 200);
        DICE_RAMP_HOLD = client.comment("匀速阶段时长（秒）")
                .defineInRange("ramp_hold", 0.30, 0.0, 2.0);
        client.pop();
        CLIENT_SPEC = client.build();

        // ---------------- COMMON ----------------
        ModConfigSpec.Builder common = new ModConfigSpec.Builder();
        common.comment("玩法数值").push("gameplay");
        DICE_COOLDOWN_TICKS = common.comment("骰子冷却（tick，20 = 1 秒）",
                        "正式值 1200 tick（60 秒）；测试期曾用 20 tick（1 秒），可在此配置临时改小。")
                .defineInRange("dice_cooldown_ticks", 1200, 0, 20000);
        EFFECT_CARD_COOLDOWN_TICKS = common.comment("效果牌共用冷却（tick，20 = 1 秒）",
                        "正式值 1200 tick（60 秒）；测试期曾用 20 tick（1 秒），可在此配置临时改小。")
                .defineInRange("effect_card_cooldown_ticks", 1200, 0, 20000);
        POISON_SECONDS = common.comment("毒外卖中毒时长（秒）")
                .defineInRange("poison_seconds", 8, 1, 120);
        THUNDER_STORM_CHANCE = common.comment("雷暴将至每次判定落雷概率")
                .defineInRange("thunder_storm_chance", 0.5, 0.0, 1.0);
        common.pop();
        COMMON_SPEC = common.build();
    }

    private Config() {
    }

    /** 取浮点值（配置未加载时用默认） */
    public static float f(ModConfigSpec.DoubleValue v, double def) {
        try {
            return v.get().floatValue();
        } catch (Exception e) {
            return (float) def;
        }
    }

    public static boolean b(ModConfigSpec.BooleanValue v, boolean def) {
        try {
            return v.get();
        } catch (Exception e) {
            return def;
        }
    }

    public static int i(ModConfigSpec.IntValue v, int def) {
        try {
            return v.get();
        } catch (Exception e) {
            return def;
        }
    }
}
