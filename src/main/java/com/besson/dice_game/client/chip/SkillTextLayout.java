package com.besson.dice_game.client.chip;

import java.util.ArrayList;
import java.util.List;

import com.besson.dice_game.data.RoleSkillText;

/**
 * 技能卡文案的<b>显示层</b>排版：加前缀、上色、把短句合并成「3 句一行」。
 *
 * <h2>为什么单独一层</h2>
 * <p>lang 里的原文（{@code role_XX.skill.N}）自带 {@code 主动：}/{@code 被动：}/{@code 潜能突破：}
 * 前缀，且是<b>一句一行</b>的长段落 —— 直接塞进 {@code chip_info} 那个小框会顶出好几屏，
 * 玩家得一直滚轮翻。用户 2026-11-21 要求：</p>
 * <ol>
 *   <li>主动/被动换成带颜色的前缀「主动技能：」(紫) /「被动技能：」(浅蓝)；</li>
 *   <li>短句合并：<b>每行最多 3 句</b>，句间用「，」连接，行末用「；」；</li>
 *   <li>潜能槽点开时<b>只显示潜能那一条</b>（此前误显示主动+被动）。</li>
 * </ol>
 *
 * <p><b>lang 文件不改</b>：前缀在显示层重贴，原文仍留给其它界面/工具使用。</p>
 */
public final class SkillTextLayout {

    /** 主动技能前缀色（紫）。 */
    public static final int C_ACTIVE = 0xFFB36BE0;
    /** 被动技能前缀色（浅蓝）。 */
    public static final int C_PASSIVE = 0xFF7FD4FF;
    /** 潜能突破前缀色（绿）。 */
    public static final int C_POTENTIAL = 0xFF7CE38B;

    /** 每行最多合并几句。 */
    public static final int PER_LINE = 3;

    /**
     * 正文统一颜色（由调用方决定，一般传 UI 的 C_TEXT）。
     *
     * <p>前缀用 {@link #C_ACTIVE} 等独立色，正文保持原色，两者分开绘制。</p>
     */
    public record Seg(String prefix, int prefixColor, String body, int bodyColor) {
    }

    private SkillTextLayout() {
    }

    /**
     * 构建某个角色的技能文案段。
     *
     * @param roleIndex 0 起算（与 {@link RoleSkillText#of(int)} 一致）
     * @param onlySlot  1=只主动、2=只被动、3=只潜能、0=三条全要（主动/被动/潜能顺序）
     * @param bodyColor 正文颜色（ARGB）
     * @return 按显示顺序排列的段；没有对应条目时返回空表
     */
    public static List<Seg> build(int roleIndex, int onlySlot, int bodyColor) {
        String[] raw = RoleSkillText.of(roleIndex);
        List<Seg> out = new ArrayList<>();
        if (raw == null || raw.length == 0) {
            return out;
        }
        for (int slot = 1; slot <= raw.length && slot < 4; slot++) {
            if (onlySlot > 0 && slot != onlySlot) {
                continue;
            }
            String text = raw[slot - 1];
            if (text == null || text.isBlank()) {
                continue;
            }
            Seg seg = forSlot(slot, text, bodyColor);
            if (seg != null) {
                out.add(seg);
            }
        }
        return out;
    }

    /** 把一条技能原文转成「前缀 + 合并后的正文」。 */
    private static Seg forSlot(int slot, String text, int bodyColor) {
        String prefix;
        int prefixColor;
        switch (slot) {
            case 1 -> {
                prefix = "主动技能：";
                prefixColor = C_ACTIVE;
            }
            case 2 -> {
                prefix = "被动技能：";
                prefixColor = C_PASSIVE;
            }
            default -> {
                prefix = "潜能突破：";
                prefixColor = C_POTENTIAL;
            }
        }
        String body = stripPrefix(text);
        String merged = mergeSentences(body);
        if (merged.isEmpty()) {
            return null;
        }
        return new Seg(prefix, prefixColor, merged, bodyColor);
    }

    /** 去掉原文自带的「主动：/被动：/潜能突破：/主动技能：」等前缀。 */
    private static String stripPrefix(String text) {
        String t = text.trim();
        for (String p : new String[]{"主动技能：", "被动技能：", "潜能突破：", "主动：", "被动：", "潜能："}) {
            if (t.startsWith(p)) {
                return t.substring(p.length()).trim();
            }
        }
        return t;
    }

    /**
     * 短句合并：按 {@code 。；;} 切句，每 {@link #PER_LINE} 句用「，」拼一行，行末补「；」。
     *
     * <p>合并出来的正文用 {@code \n} 分隔各行，由 {@code font.split} 再按像素宽二次折行
     * （所以这里只负责「少换行」，真正折行仍交给字体）。</p>
     */
    public static String mergeSentences(String body) {
        if (body == null || body.isEmpty()) {
            return "";
        }
        // 1) 切句：保留句末标点信息（先按标点切成句子，标点本身丢掉，末尾统一补「；」）
        List<String> sentences = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (c == '。' || c == '；' || c == ';') {
                String s = cur.toString().trim();
                if (!s.isEmpty()) {
                    sentences.add(s);
                }
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        String tail = cur.toString().trim();
        if (!tail.isEmpty()) {
            sentences.add(tail);
        }
        if (sentences.isEmpty()) {
            return body.trim();
        }
        // 2) 每 PER_LINE 句拼一行
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < sentences.size(); i++) {
            String s = sentences.get(i);
            // 句内已有的「，」保留；只有多个句子之间才补分隔符
            if (out.length() > 0) {
                boolean newLine = (i % PER_LINE) == 0;
                out.append(newLine ? '\n' : '，');
            }
            out.append(s);
        }
        // 3) 行末统一补「；」
        String[] rows = out.toString().split("\n", -1);
        StringBuilder fixed = new StringBuilder();
        for (int i = 0; i < rows.length; i++) {
            if (i > 0) {
                fixed.append('\n');
            }
            String row = rows[i].trim();
            if (!row.isEmpty() && !row.endsWith("；") && !row.endsWith(";")) {
                fixed.append(row).append('；');
            } else {
                fixed.append(row);
            }
        }
        return fixed.toString();
    }

    /**
     * 等级效果（{@code Lv.N 效果：}）的合并排版：{@code items} 已是切好的条目，
     * 同样每 {@link #PER_LINE} 条一行、`，` 分隔、行末 `；`。
     */
    public static String mergeItems(List<String> items) {
        if (items == null || items.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            String s = items.get(i).trim();
            if (s.isEmpty()) {
                continue;
            }
            if (out.length() > 0) {
                out.append((i % PER_LINE) == 0 ? '\n' : '，');
            }
            out.append(s);
        }
        String[] rows = out.toString().split("\n", -1);
        StringBuilder fixed = new StringBuilder();
        for (int i = 0; i < rows.length; i++) {
            if (i > 0) {
                fixed.append('\n');
            }
            String row = rows[i].trim();
            if (!row.isEmpty() && !row.endsWith("；") && !row.endsWith(";")) {
                fixed.append(row).append('；');
            } else {
                fixed.append(row);
            }
        }
        return fixed.toString();
    }

    // ==================================================================
    // 能力配置 · 角色属性富文本（支持潜能突破灰字删线 + 亮绿新值与新增特性）
    // ==================================================================

    /** 单段富文本片段（可带删除线）。 */
    public record RichRun(String text, int color, boolean strike) {
    }

    /** 一条带彩色前缀的技能区块。 */
    public record RichBlock(String prefix, int prefixColor, List<RichRun> runs) {
    }

    private static final int C_STRIKE_TEXT = 0xFF8C94A8;
    private static final int C_NEW_VAL = 0xFF8FF034;
    private static final int C_LOCKED_POT = 0xFF949CB4;
    private static final int C_GOLD = 0xFFFFD359;
    private static final String[] GOLD_KEYWORDS = {"受赏金加成", "boosted by Bounty"};

    /** 读取角色第 3 条潜能突破原文（兼容 RoleSkillText 仅配了前 2 条的角色，自动查 lang 键兜底）。 */
    public static String resolvePotentialRaw(int roleIndex) {
        String[] raw = RoleSkillText.of(roleIndex);
        if (raw != null && raw.length >= 3 && raw[2] != null && !raw[2].isBlank()) {
            return stripPrefix(raw[2]);
        }
        if (roleIndex < 0) {
            return "";
        }
        String key = String.format("role.dice_game.role_%02d.skill.3", roleIndex + 1);
        String resolved = com.besson.dice_game.chip.ChipText.resolve(key);
        if (resolved == null || resolved.isBlank() || resolved.equals(key)) {
            return "";
        }
        return stripPrefix(resolved);
    }

    /**
     * 构建角色属性页左侧「主动 + 被动 + 突破」富文本块：
     * <ul>
     *   <li>已突破时，若突破改写了原技能数值，则在原位置以<b>灰字删除线</b>标出原值、紧跟<b>亮绿</b>新值；</li>
     *   <li>若突破包含独立新特性，以亮绿「潜能突破：」段追加在下方；纯数值改写则不重复堆砌；</li>
     *   <li>未突破时保留清晰主动/被动原文，并附暗色潜能预览。</li>
     * </ul>
     */
    public static List<RichBlock> buildRoleSkillBlocks(int roleIndex, boolean broken, int bodyColor) {
        List<RichBlock> out = new ArrayList<>();
        String[] raw = RoleSkillText.of(roleIndex);
        String active = (raw != null && raw.length >= 1 && raw[0] != null) ? stripPrefix(raw[0]) : "";
        String passive = (raw != null && raw.length >= 2 && raw[1] != null) ? stripPrefix(raw[1]) : "";
        String potential = resolvePotentialRaw(roleIndex);

        List<RichRun> activeRuns = new ArrayList<>();
        List<RichRun> passiveRuns = new ArrayList<>();
        String extraPotential = potential;

        if (broken && !potential.isEmpty()) {
            int roleNum = roleIndex + 1;
            if (roleNum == 1) {
                // role_01 老板娘：被动「减少2金币」→「减少 ~~2~~ 4 金币」，保留后半段新增特性
                if (!active.isEmpty()) {
                    activeRuns.add(new RichRun(active, bodyColor, false));
                }
                passiveRuns.addAll(replaceOnceWithStrike(passive, "减少2金币", "减少", "2", "4", bodyColor));
                int cut = potential.indexOf("自身商店的卡牌");
                extraPotential = cut >= 0 ? potential.substring(cut).trim() : potential;
            } else if (roleNum == 22) {
                // role_22 小狐狸：主动「50%」→「~~50%~~ 100%」，纯数值强化不再追加多余潜能段
                if (!active.isEmpty()) {
                    activeRuns.addAll(replaceOnceWithStrike(active, "50%", "", "50%", "100%", bodyColor));
                }
                if (!passive.isEmpty()) {
                    passiveRuns.add(new RichRun(passive, bodyColor, false));
                }
                extraPotential = "";
            } else if (roleNum == 9) {
                // role_09 暗影猎手：坐标存储上限 3 → 5，保留副技能新增段
                if (!active.isEmpty()) {
                    activeRuns.add(new RichRun(active, bodyColor, false));
                }
                if (!passive.isEmpty()) {
                    passiveRuns.addAll(replaceOnceWithStrike(passive, "最多储存3个", "最多储存", "3", "5", bodyColor));
                }
                int cut = potential.indexOf("达到上限");
                extraPotential = cut >= 0 ? potential.substring(cut).trim() : potential;
            } else {
                if (!active.isEmpty()) {
                    activeRuns.add(new RichRun(active, bodyColor, false));
                }
                if (!passive.isEmpty()) {
                    passiveRuns.add(new RichRun(passive, bodyColor, false));
                }
            }
        } else {
            if (!active.isEmpty()) {
                activeRuns.add(new RichRun(active, bodyColor, false));
            }
            if (!passive.isEmpty()) {
                passiveRuns.add(new RichRun(passive, bodyColor, false));
            }
        }

        if (!activeRuns.isEmpty()) {
            out.add(new RichBlock("主动技能：", C_ACTIVE, highlightGoldKeywords(activeRuns)));
        }
        if (!passiveRuns.isEmpty()) {
            out.add(new RichBlock("被动技能：", C_PASSIVE, highlightGoldKeywords(passiveRuns)));
        }
        if (broken && extraPotential != null && !extraPotential.isBlank()) {
            int potColor = broken ? C_NEW_VAL : C_LOCKED_POT;
            String potPrefix = broken ? "潜能突破：" : "潜能预览：";
            out.add(new RichBlock(potPrefix, broken ? C_NEW_VAL : C_POTENTIAL,
                    highlightGoldKeywords(List.of(new RichRun(extraPotential, potColor, false)))));
        }
        return out;
    }

    /** 将非删除线文本中的指定关键词拆分为金色片段。 */
    private static List<RichRun> highlightGoldKeywords(List<RichRun> runs) {
        List<RichRun> out = new ArrayList<>(runs.size());
        for (RichRun run : runs) {
            String text = run.text();
            if (run.strike() || text == null || text.isEmpty()) {
                out.add(run);
                continue;
            }
            int pos = 0;
            while (pos < text.length()) {
                int bestIdx = -1;
                String bestKw = null;
                for (String kw : GOLD_KEYWORDS) {
                    int idx = text.indexOf(kw, pos);
                    if (idx >= 0 && (bestIdx < 0 || idx < bestIdx)) {
                        bestIdx = idx;
                        bestKw = kw;
                    }
                }
                if (bestIdx < 0) {
                    out.add(new RichRun(text.substring(pos), run.color(), false));
                    break;
                }
                if (bestIdx > pos) {
                    out.add(new RichRun(text.substring(pos, bestIdx), run.color(), false));
                }
                out.add(new RichRun(bestKw, C_GOLD, false));
                pos = bestIdx + bestKw.length();
            }
        }
        return out;
    }

    private static List<RichRun> replaceOnceWithStrike(String text, String anchor,
                                                       String keepPrefix, String oldVal, String newVal,
                                                       int bodyColor) {
        List<RichRun> runs = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return runs;
        }
        int idx = text.indexOf(anchor);
        if (idx < 0) {
            runs.add(new RichRun(text, bodyColor, false));
            return runs;
        }
        String before = text.substring(0, idx) + keepPrefix;
        String after = text.substring(idx + anchor.length());
        if (!before.isEmpty()) {
            runs.add(new RichRun(before, bodyColor, false));
        }
        runs.add(new RichRun(oldVal, C_STRIKE_TEXT, true));
        runs.add(new RichRun(" " + newVal, C_NEW_VAL, false));
        if (!after.isEmpty()) {
            runs.add(new RichRun(after, bodyColor, false));
        }
        return runs;
    }
}