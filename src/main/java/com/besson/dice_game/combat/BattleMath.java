package com.besson.dice_game.combat;

import java.util.ArrayList;
import java.util.List;

import com.besson.dice_game.card.CardDef;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;

/**
 * 星斗场的纯数学：血量快照、牌面区间、逐张 roll、编码/解码、求和。
 *
 * <p>从 {@link ArenaBattle} 里抽出来的原因有两个：一是这些函数全是无状态的，
 * 混在会话状态机里既难读也难单独验证；二是「牌面编码」有服务端写、客户端读两端，
 * 以前客户端自己写了一份解析（宽松、会吞掉坏数据），两边一旦改格式就会静默不一致，
 * 现在只有 {@link #encodeRolls} 与 {@link #parseRolls} 这一对。</p>
 *
 * <p><b>约定</b>：本类不碰任何会话状态、不发包、不打日志，所有方法都可以在任意线程调用。</p>
 */
public final class BattleMath {

    private BattleMath() {
    }

    /** 单张牌的 roll 结果（{@code cardId} 只用于客户端逐张演出，不参与求和） */
    public record Rolled(String cardId, int value) {
    }

    /** 血量快照 {@code {当前, 上限}}；向上取整并至少为 1，避免 float 血量出现 0 上限 */
    public static int[] hpOf(LivingEntity entity) {
        return new int[]{
                Math.max(1, (int) Math.ceil(entity.getHealth())),
                Math.max(1, (int) Math.ceil(entity.getMaxHealth()))};
    }

    /** 牌面保底值合计（用于「浮动区间」显示） */
    public static int sumMin(List<CardDef> cards) {
        int t = 0;
        for (CardDef d : cards) {
            t += d.min();
        }
        return t;
    }

    /** 牌面上限值合计 */
    public static int sumMax(List<CardDef> cards) {
        int t = 0;
        for (CardDef d : cards) {
            t += d.max();
        }
        return t;
    }

    /**
     * 逐张 roll（裁定 §四：每张浮动牌各 roll 一次，不做「先求和再 roll」）。
     */
    public static List<Rolled> rollCards(List<CardDef> cards, RandomSource rng) {
        List<Rolled> out = new ArrayList<>(cards.size());
        for (CardDef d : cards) {
            int span = Math.max(1, d.max() - d.min() + 1);
            out.add(new Rolled(d.id(), d.min() + rng.nextInt(span)));
        }
        return out;
    }

    /** 同上，但直接吃服务端玩家（调用点更顺手） */
    public static List<Rolled> rollCards(List<CardDef> cards, ServerPlayer player) {
        return rollCards(cards, player.getRandom());
    }

    public static int totalOf(List<Rolled> rolls) {
        int total = 0;
        for (Rolled r : rolls) {
            total += r.value();
        }
        return total;
    }

    /**
     * {@code "dice_game:attack_mid:2|dice_game:attack_big:5"}
     * —— 客户端求和 / 逐张演出用。
     *
     * <p><b>P1-A</b>：{@code cardId} 现在是完整命名空间串，自带一个 {@code ':'}。
     * 格式本身没变（仍是 {@code id:value}，仍用 {@code '|'} 分隔条目），
     * 但解析端必须<b>从右往左</b>切 —— 见 {@link #parseRolls}。</p>
     */
    public static String encodeRolls(List<Rolled> rolls) {
        StringBuilder sb = new StringBuilder();
        for (Rolled r : rolls) {
            if (sb.length() > 0) {
                sb.append('|');
            }
            sb.append(r.cardId()).append(':').append(r.value());
        }
        return sb.toString();
    }

    /**
     * {@link #encodeRolls} 的逆过程：坏数据直接跳过，绝不抛异常。
     *
     * <p>网络包里的字符串来自服务端，但旧包 / 改造客户端仍可能塞进垃圾；
     * 这里的选择是「能解析几条算几条」，让界面继续跑而不是崩在一帧里。</p>
     *
     * <p><b>P1-A</b>：用 {@code lastIndexOf(':')} 而不是 {@code split} ——
     * 完整 id 自带冒号，只有最后一个冒号后面才是数值。
     * 这条本来就用的 {@code lastIndexOf}，所以逻辑无需改动，只补文档。</p>
     */
    public static List<Rolled> parseRolls(String encoded) {
        List<Rolled> out = new ArrayList<>();
        if (encoded == null || encoded.isEmpty()) {
            return out;
        }
        for (String part : encoded.split("\\|")) {
            int cut = part.lastIndexOf(':');
            if (cut <= 0) {
                continue;
            }
            try {
                out.add(new Rolled(part.substring(0, cut), Integer.parseInt(part.substring(cut + 1).trim())));
            } catch (NumberFormatException ignored) {
                // 坏数据跳过
            }
        }
        return out;
    }

    /** 只要合计时的便捷入口（客户端血条 / 伤害预估用） */
    public static int sumRolls(String encoded) {
        return totalOf(parseRolls(encoded));
    }
}
