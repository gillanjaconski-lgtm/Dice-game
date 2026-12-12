package com.besson.dice_game.battle;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.Objects;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Zombie;

/**
 * 星斗场战斗规则：数值换算、伤害公式、生物抉择、反击条件。
 *
 * <p>纯计算，不涉及渲染与输入。</p>
 */
public final class BattleRules {

    /** 重击阈值：伤害 >= 7 走重击演出（与原版 GAME_FIGHT_DAMAGE_THRESHOLD 一致） */
    public static final int HIT_HEAVY_THRESHOLD = 7;

    /** 战斗牌「全力」的增伤百分比（+50%）——归入「2. 开战后」窗口，与运功 / CA 加算。 */
    public static final double FULL_POWER_PCT = 0.5D;

    private final BattleState S;

    public BattleRules(BattleState state) {
        this.S = state;
    }

    /** MC 数值 → 星斗场数值（1:1 等比，向上取整，保底 1） */
    public void readStats() {
        if (S.atkEntity != null) {
            S.atkMax = Math.max(1, (int) Math.ceil(S.atkEntity.getMaxHealth()));
            S.atkHp = Math.max(1, (int) Math.ceil(S.atkEntity.getHealth()));
            S.atkAtk = Math.max(1, (int) Math.ceil(attr(S.atkEntity, Attributes.ATTACK_DAMAGE)));
            S.atkDef = Math.max(1, (int) Math.ceil(attr(S.atkEntity, Attributes.ARMOR)));
        }
        if (S.defEntity != null) {
            S.defMax = Math.max(1, (int) Math.ceil(S.defEntity.getMaxHealth()));
            S.defHp = Math.max(1, (int) Math.ceil(S.defEntity.getHealth()));
            S.defAtk = Math.max(1, (int) Math.ceil(attr(S.defEntity, Attributes.ATTACK_DAMAGE)));
            S.defDef = Math.max(1, (int) Math.ceil(attr(S.defEntity, Attributes.ARMOR)));
        }
        // 虚拟数值覆盖：服务端会话进场统计过一次，之后整场用这份值
        // （战斗期间属性怎么变、有没有增益，都不参与结算）
        if (S.atkMaxOverride >= 0) {
            S.atkMax = S.atkMaxOverride;
        }
        if (S.atkHpOverride >= 0) {
            S.atkHp = S.atkHpOverride;
        }
        if (S.atkAtkOverride >= 0) {
            S.atkAtk = S.atkAtkOverride;
        }
        if (S.atkDefOverride >= 0) {
            S.atkDef = S.atkDefOverride;
        }
        if (S.defMaxOverride >= 0) {
            S.defMax = S.defMaxOverride;
        }
        if (S.defHpOverride >= 0) {
            S.defHp = S.defHpOverride;
        }
        if (S.defAtkOverride >= 0) {
            S.defAtk = S.defAtkOverride;
        }
        if (S.defDefOverride >= 0) {
            S.defDef = S.defDefOverride;
        }
        applyMobFloors();
        if (S.mobDisplayHp >= 0) {
            if (S.mobEntity == S.atkEntity) {
                S.atkHp = Math.min(S.atkHp, S.mobDisplayHp);
            } else if (S.mobEntity == S.defEntity) {
                S.defHp = Math.min(S.defHp, S.mobDisplayHp);
            }
        }
    }

    /** 特定生物的固定数值下限 */
    private void applyMobFloors() {
        if (S.mobEntity == null) {
            return;
        }
        // ★ 按完整 EntityType 身份比较（不再用注册名 path 字符串）：其它模组命名空间下的同名实体
        //   （如 othermod:zombie）不会再误命中星斗场这套原版数值下限；数值与原逻辑完全一致。
        EntityType<?> type = S.mobEntity.getType();
        int fa;
        int fd;
        if (type == EntityType.ZOMBIE) {
            fa = 2;
            fd = 2;
        } else if (type == EntityType.SKELETON) {
            fa = 2;
            fd = 0;
        } else if (type == EntityType.SPIDER) {
            fa = 2;
            fd = 0;
        } else if (type == EntityType.CREEPER) {
            fa = 0;
            fd = 1;
        } else if (type == EntityType.ENDERMAN) {
            fa = 4;
            fd = 2;
        } else {
            return;
        }
        int rawAtk = (int) Math.ceil(attr(S.mobEntity, Attributes.ATTACK_DAMAGE));
        int rawDef = (int) Math.ceil(attr(S.mobEntity, Attributes.ARMOR));
        int a = Math.max(fa, rawAtk);
        int d = Math.max(fd, rawDef);
        // ★ A9：只对「未设置 override」（< 0）的那一项生效硬编码下限。
        //   否则 applyMobFloors 会把 readStats() 先前应用的 *Override 重新盖掉
        //   （例如收容生物随机偏移 / 虚拟快照 已写进 override，却被僵尸 2/2 反超）。
        //   攻击与防御两项分开判断，不能整段跳过。
        if (S.mobEntity == S.atkEntity) {
            if (S.atkAtkOverride < 0) {
                S.atkAtk = a;
            }
            if (S.atkDefOverride < 0) {
                S.atkDef = d;
            }
        } else if (S.mobEntity == S.defEntity) {
            if (S.defAtkOverride < 0) {
                S.defAtk = a;
            }
            if (S.defDefOverride < 0) {
                S.defDef = d;
            }
        }
    }

    public enum DefenseOutcome {
        DEFEND, DODGE_SUCCESS, DODGE_FAIL, BAKKAI_RANGED_IMMUNITY
    }

    /** 最终抉择/骰点确定后的值快照；收容只清基础与牌防，不清防御骰。 */
    public record DefenseBreakdown(int baseSnapshot, int roleExtra, int card, int dice,
            DefenseOutcome outcome, boolean containmentBreak) {
        public DefenseBreakdown {
            Objects.requireNonNull(outcome, "outcome");
        }

        public int base() {
            return nonnegative((long) baseSnapshot + roleExtra);
        }

        public int mainDefense() {
            if (outcome == DefenseOutcome.DODGE_FAIL) return 0;
            if (outcome == DefenseOutcome.DODGE_SUCCESS) return containmentBreak ? 0 : base();
            return containmentBreak ? nonnegative(dice) : nonnegative((long) base() + card + dice);
        }

        public int pursuitDefense(boolean zeroAllDefense) {
            return zeroAllDefense ? 0 : mainDefense();
        }
    }

    public record NormalModifiers(int flatReduce, double takenPercent, double independentMultiplier) {
        public NormalModifiers {
            finite(takenPercent, "takenPercent");
            finite(independentMultiplier, "independentMultiplier");
        }

        public NormalModifiers withExtraTakenPercent(double extra) {
            finite(extra, "extraTakenPercent");
            return new NormalModifiers(flatReduce,
                    decimal(takenPercent).add(decimal(extra)).doubleValue(), independentMultiplier);
        }
    }

    public record DamageInput(int rawBaseAttack, int cardAttack, int attackDice,
            DefenseBreakdown defense, double baseAttackPercent,
            double attackTotalPercent, boolean fullPower, NormalModifiers normal, boolean immune) {
        public DamageInput {
            Objects.requireNonNull(defense, "defense");
            Objects.requireNonNull(normal, "normal");
            finite(baseAttackPercent, "baseAttackPercent");
            finite(attackTotalPercent, "attackTotalPercent");
        }
    }

    public record DamageResult(int rawBaseAttack, int baseAttack, int preTotalAttack,
            int attackTotal, int effectiveDefense, int panelDamage, int afterFlat,
            int formulaDamage, NormalModifiers normal, boolean immune) {
        public DamageResult {
            Objects.requireNonNull(normal, "normal");
            if (formulaDamage < 0) throw new IllegalArgumentException("negative formulaDamage");
        }

        /** 事件/既有方块特例的最终覆盖，不重跑任何倍率或改写原分项。 */
        public DamageResult withFormulaDamage(int eventAdjustedDamage) {
            return new DamageResult(rawBaseAttack, baseAttack, preTotalAttack, attackTotal,
                    effectiveDefense, panelDamage, afterFlat, Math.max(0, eventAdjustedDamage), normal, immune);
        }
    }

    /** ①只放大原始基础；②在减防前；③和独立减伤在flat之后。无实体读取或事件。 */
    public static DamageResult calculate(DamageInput input) {
        Objects.requireNonNull(input, "input");
        int base = ceil(decimal(input.rawBaseAttack()).multiply(
                BigDecimal.ONE.add(coefficient(input.baseAttackPercent()))));
        int pre = nonnegative((long) base + input.cardAttack() + input.attackDice());
        BigDecimal totalFactor = BigDecimal.ONE.add(coefficient(input.attackTotalPercent()));
        if (input.fullPower()) totalFactor = totalFactor.add(decimal(FULL_POWER_PCT));
        int total = ceil(decimal(pre).multiply(totalFactor));
        int defense = input.defense().mainDefense();
        int panel = Math.max(1, nonnegative((long) total - defense));
        int afterFlat = nonnegative((long) panel - input.normal().flatReduce());
        int damage = input.immune() ? 0 : applyNormal(afterFlat, input.normal());
        return new DamageResult(input.rawBaseAttack(), base, pre, total, defense, panel,
                afterFlat, damage, input.normal(), input.immune());
    }

    /** P当前完整属性 + 扣前狐火 - 冻结防御；不继承原主攻击的任何①②或牌骰。 */
    public static DamageResult calculatePursuit(double ownerCurrentAttack, int foxfireBefore,
            DefenseBreakdown defense, boolean zeroAllDefense, NormalModifiers normal) {
        finite(ownerCurrentAttack, "ownerCurrentAttack");
        Objects.requireNonNull(defense, "defense");
        Objects.requireNonNull(normal, "normal");
        if (foxfireBefore <= 0) throw new IllegalArgumentException("pursuit requires foxfireBefore > 0");
        int effective = defense.pursuitDefense(zeroAllDefense);
        BigDecimal attack = decimal(ownerCurrentAttack).add(decimal(foxfireBefore));
        // 必须先减防再ceil；不先把10.2属性取整，更不能重用A的面板。
        int panel = Math.max(1, ceil(attack.subtract(decimal(effective))));
        int afterFlat = nonnegative((long) panel - normal.flatReduce());
        int total = ceil(attack);
        return new DamageResult(ceil(decimal(ownerCurrentAttack)), ceil(decimal(ownerCurrentAttack)),
                total, total, effective, panel, afterFlat, applyNormal(afterFlat, normal), normal, false);
    }

    /** ①投掷两个档位互斥；未知档位拒绝，权威端需先做协议夹限。 */
    public static double throwPercent(int stage) {
        return switch (stage) {
            case 0 -> 0.0D;
            case 1 -> 0.15D;
            case 2 -> 0.30D;
            default -> throw new IllegalArgumentException("throw stage: " + stage);
        };
    }

    /** ①爆回两种互斥；CA基准必须传0。 */
    public static double bakkaiPercent(int mode) {
        return switch (mode) {
            case 0 -> 0.0D;
            case 1 -> 0.10D;
            case 2 -> 0.15D;
            default -> throw new IllegalArgumentException("bakkai mode: " + mode);
        };
    }

    private static int applyNormal(int afterFlat, NormalModifiers normal) {
        return ceil(decimal(afterFlat).multiply(BigDecimal.ONE.add(coefficient(normal.takenPercent())))
                .multiply(coefficient(Math.max(0.0D, normal.independentMultiplier()))));
    }

    // 百分比经过层数相乘/减1/同位置求和后可能带double运算尾数（.1*3、1.1-1）。
    // 系数按double可靠的15位十进制有效数字归一；P实时攻击不走此归一，保留原小数到减防后。
    private static BigDecimal coefficient(double value) {
        return decimal(value).round(new MathContext(15, RoundingMode.HALF_EVEN));
    }

    // 用十进制中间值避免100×1.1因二进制尾数被ceil成111；最终饱和，绝不int回绕。
    private static BigDecimal decimal(double value) {
        return BigDecimal.valueOf(value);
    }

    private static int ceil(BigDecimal value) {
        if (value.signum() <= 0) return 0;
        if (value.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) >= 0) return Integer.MAX_VALUE;
        return value.setScale(0, RoundingMode.CEILING).intValueExact();
    }

    private static int nonnegative(long value) {
        return (int) Math.max(0L, Math.min(Integer.MAX_VALUE, value));
    }

    private static void finite(double value, String field) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException(field + " must be finite");
    }

    /** 兼容本地预览入口；只适配新输入，不读取实体或派发事件，不修改State。 */
    public DamageResult breakdown() {
        DefenseBreakdown defense = S.defenseBreakdown != null ? S.defenseBreakdown
                : new DefenseBreakdown(S.defDef, 0, S.defCardBonus, S.defDice,
                        S.dodgeFailed ? DefenseOutcome.DODGE_FAIL
                                : S.dodged ? DefenseOutcome.DODGE_SUCCESS : DefenseOutcome.DEFEND, false);
        return calculate(new DamageInput(S.rawBaseAttack >= 0 ? S.rawBaseAttack : S.atkAtk,
                S.atkCardBonus, S.atkDice, defense, S.baseAttackPercent, S.attackTotalPercent,
                S.fullPower, new NormalModifiers(S.flatReduce, S.takenPercent, S.damageMultiplier), S.dodged));
    }

    public int damage() {
        return breakdown().formulaDamage();
    }

    /** 生物守方默认抉择：小僵尸 / 蠹虫 / 骷髅 → 闪避，其余防御 */
    public boolean mobChoosesDefense() {
        if (S.defEntity == null) {
            return true;
        }
        String id = BuiltInRegistries.ENTITY_TYPE.getKey(S.defEntity.getType()).getPath();
        boolean dodger = false;
        if (S.defEntity instanceof Zombie z && z.isBaby()) {
            dodger = true;
        }
        if ("silverfish".equals(id) || "skeleton".equals(id)) {
            dodger = true;
        }
        return !dodger;
    }

    /**
     * 是否可以反击。
     *
     * @param playerCreative 玩家是否创造模式（由调用方判断；本类不依赖客户端，服务端也能复用）
     */
    public boolean canCounter(boolean playerCreative) {
        if (S.noCounter) {
            return false;
        }
        if (playerCreative) {
            return false;
        }
        if (S.mobEntity == null || !S.mobEntity.isAlive()) {
            return false;
        }
        // 反击资源由服务端判定：敌对生物永久，玩家消耗层数（S.counterAvailable）
        return S.counterAvailable;
    }

    private static double attr(LivingEntity e, Holder<Attribute> a) {
        try {
            var inst = e.getAttribute(a);
            return inst == null ? 0 : inst.getValue();
        } catch (Exception ex) {
            return 0;
        }
    }
}
