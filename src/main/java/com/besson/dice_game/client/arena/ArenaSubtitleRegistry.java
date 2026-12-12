package com.besson.dice_game.client.arena;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

import com.besson.dice_game.battle.BattleState;
import com.besson.dice_game.battle.BattleState.Phase;

/**
 * 星斗场顶部字幕（提示 / 播报）<b>表驱动注册表</b>。
 *
 * <p>★ 2026-12 重构：原先的文案是 {@code ArenaBattleRenderer#drawHint} 里一长串硬编码的
 * {@code if / else if} 分支，每加一个阶段 / 阵营 / 动作就要改一处、还容易漏。
 * 现在改成「条目表」：每条 = 优先级 + 触发条件（阶段 / 阵营 / 动作）+ 文案模板，
 * 新增播报只需要 {@link #register} 一条，不需要动渲染器。</p>
 *
 * <p>解析规则：按 {@code priority} 升序（数值越小越优先），<b>第一条条件命中的条目</b>生效；
 * 全部不命中返回 {@code null}（不画字幕）。</p>
 *
 * <p>文案里的占位符：{@code {opponent}} = 对手显示名。</p>
 */
public final class ArenaSubtitleRegistry {

    /** 一条字幕播报：优先级 + 条件 + 文案模板。 */
    public record Entry(int priority, String id, Predicate<Ctx> when, Function<Ctx, String> text) {
    }

    /**
     * 判定上下文（渲染器每帧构造一份，只读）。
     *
     * @param state          战斗状态
     * @param opponentName   对手显示名（跨维度时由服务端下发）
     * @param phaseElapsed   当前阶段已过秒数
     * @param focusK         击杀特写聚焦系数（>0 才播「被击倒」）
     */
    public record Ctx(BattleState state, String opponentName, float phaseElapsed, float focusK) {

        public Phase phase() {
            return state.phase;
        }

        /** 本地玩家是否攻方（false = 守方 / 反击轮） */
        public boolean selfAttacker() {
            return state.playerIsAttacker;
        }

        /** 守方这一轮的实际动作：闪避 / 防御 */
        public boolean opponentDodged() {
            return state.dodged || state.dodgeFailed;
        }

        /** 是否自定义长招式（爆回 / 武器普攻 / CA / 怪物定时攻击）：真伤害落地后才播报 */
        public boolean timedAttack() {
            return state.hasCustomAttackAnim() || state.attackAnimDuration > 0.8f;
        }

        /** 真伤害是否已经落地 */
        public boolean damageLanded() {
            return state.srvAppliedDamage >= 0;
        }
    }

    private static final List<Entry> ENTRIES = new ArrayList<>();

    private ArenaSubtitleRegistry() {
    }

    /** 追加一条播报（数值越小越优先）。 */
    public static void register(int priority, String id,
                                Predicate<Ctx> when, Function<Ctx, String> text) {
        ENTRIES.add(new Entry(priority, id, when, text));
        ENTRIES.sort(Comparator.comparingInt(Entry::priority));
    }

    /** 当前生效的播报文案；没有命中返回 {@code null}。 */
    public static String resolve(Ctx ctx) {
        if (ctx == null) {
            return null;
        }
        for (Entry e : ENTRIES) {
            try {
                if (e.when().test(ctx)) {
                    String s = e.text().apply(ctx);
                    if (s != null && !s.isEmpty()) {
                        return s.replace("{opponent}", ctx.opponentName() == null ? "对方" : ctx.opponentName());
                    }
                }
            } catch (RuntimeException ignored) {
                // 单条配置写错不能影响整屏渲染
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // 默认条目表（与重构前逐条等价，顺序 = 优先级）
    // ------------------------------------------------------------------
    static {
        // 备战：双方出牌
        register(10, "prepare",
                c -> c.phase() == Phase.PLAY,
                c -> "战斗双方正在准备出牌");

        // 抉择阶段：守方自己选 / 攻方等对手
        register(20, "choose_self",
                c -> c.phase() == Phase.CHOOSE && !c.selfAttacker(),
                c -> "选择防御或闪避");
        register(21, "choose_wait",
                c -> c.phase() == Phase.CHOOSE,
                c -> "等待对手抉择…");

        // 抉择已上报：播报对手的动作（用服务端判定，不用本地字段）
        // ★ 2026-12：守方选了「反攻（爆回）」时播「选择了反攻！」—— 优先级高于闪避 / 防御。
        register(29, "chosen_counter",
                c -> c.phase() == Phase.CHOSEN && c.state.koiAttackMode > 0,
                c -> "{opponent} 选择了反攻！");
        register(30, "chosen_dodge",
                c -> c.phase() == Phase.CHOSEN && c.opponentDodged(),
                c -> "{opponent} 选择了闪避！");
        register(31, "chosen_defend",
                c -> c.phase() == Phase.CHOSEN,
                c -> "{opponent} 选择了防御！");

        // 击杀特写
        register(40, "knocked_down",
                c -> (c.phase() == Phase.DEATH || c.phase() == Phase.FADE) && c.focusK() > 0.01f,
                c -> "{opponent} 被击倒了！");

        // 闪避失败
        register(50, "dodge_failed",
                c -> c.phase() == Phase.FAILED,
                c -> "闪避失败！");

        // 攻击中：真伤害落地后播报「未被击倒」
        register(60, "attack_survived",
                c -> c.phase() == Phase.ATTACK && !c.state.dodged && !c.state.lethal
                        && (c.timedAttack() ? c.damageLanded() : c.phaseElapsed() >= 0.60f),
                c -> "{opponent} 未被击倒！");

        // 结算：闪避成功前 0.5s 留白，之后播报结果
        register(70, "settle_dodged",
                c -> c.phase() == Phase.SETTLE && c.state.dodged && c.phaseElapsed() >= 0.50f,
                c -> "{opponent} 没有被击倒！");
        register(71, "settle_survived",
                c -> c.phase() == Phase.SETTLE && !c.state.dodged,
                c -> "{opponent} 未被击倒！");
    }
}
