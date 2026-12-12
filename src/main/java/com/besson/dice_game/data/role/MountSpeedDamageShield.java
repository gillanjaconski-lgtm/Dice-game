package com.besson.dice_game.data.role;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.entity.YouthMountEntity;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageTypes;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

/**
 * ★ 2026-11-18 摩托「骑乘期间全伤害减伤」（用户第 5 条新增）。
 *
 * <h2>语义（用户原话）</h2>
 * <pre>
 * 把现有的速度减伤改为骑摩托期间全伤害减伤 50%，这样更直接，安全。
 * 摩托技能持续期间无法进入决斗，也无法被拉入决斗（如网络骇客），所以减伤可以包含全类型伤害。
 * 只有骑上摩托时才算做技能持续期间。
 * </pre>
 *
 * <h2>规则</h2>
 * <ul>
 *   <li><b>固定 50% 全类型减伤</b>：骑乘本坐骑期间，任何收到的伤害 {@code after = incoming × 0.5}。</li>
 *   <li>不再按速度分段（原 {@code reductionFor(speed)} 分段函数已删除），也不再存在 100% 免伤。</li>
 *   <li>摔落（{@code FALL}）、箭、爆炸等全类型伤害天然包含在这 50% 之内，无需单独处理。</li>
 * </ul>
 *
 * <h2>触发点为什么用 {@link LivingDamageEvent.Pre}（{@code setNewDamage}）</h2>
 * <p>项目里「护盾」{@code ShieldSealHandler} 与「不死图腾」{@code ChipLethalGuard} 都用
 * {@link LivingDamageEvent.Pre} + {@code setNewDamage(...)} 来改最终伤害——这是本工程已验证的
 * 「能改最终数值、且 {@code ArenaDamage#apply} 的 {@code applied = before - getHealth()} 会跟着变」
 * 的拦截点。这里沿用同一范式：{@code setNewDamage(amount × 0.5)}。</p>
 *
 * <h2>排除清单（仅保留两项）</h2>
 * <ul>
 *   <li><b>{@code GENERIC_KILL}（/kill）</b>：<b>排除</b>，防止骑乘者靠 50% 减伤在 /kill 下卡死/躲自杀。</li>
 *   <li><b>{@code FELL_OUT_OF_WORLD}（虚空）</b>：<b>排除</b>，同理，虚空伤害不拦截（必然死亡）。</li>
 * </ul>
 *
 * <h2>只在「骑乘本坐骑」时生效</h2>
 * <p>判定：{@code player.getVehicle() instanceof YouthMountEntity}。骑上摩托 = 技能持续期间 → 减伤；下车 → 不再减伤。
 * 速度来源 {@code mount.getSpeed()} 已不再参与减伤计算（固定 50%）。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class MountSpeedDamageShield {

    /** 骑乘期间固定减伤比例：50%（全类型）。 */
    public static final double RIDING_REDUCTION = 0.5D;

    private MountSpeedDamageShield() {
    }

    @SubscribeEvent
    public static void onDamagePre(LivingDamageEvent.Pre event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        // 只在骑乘本坐骑时生效（骑上摩托 = 技能持续期间）。
        if (!(player.getVehicle() instanceof YouthMountEntity mount)) {
            return;
        }
        // ★ 2026-11-18：减伤看骑手是不是青春少女，不看 isLite（青春少女骑 lite 也有减伤）。
        if (!mount.isYouthRider()) {
            return;
        }
        // 排除清单：仅 /kill 与虚空（这两类本就不该被减伤拦截，防躲自杀卡死）。
        // 注：用户确认骑摩托无法进入决斗，故无需排除星斗伤害；
        //     若日后允许骑摩托决斗，需恢复对 dice_game:arena 的排除。
        var source = event.getSource();
        if (source != null) {
            var type = source.typeHolder();
            if (type.is(DamageTypes.GENERIC_KILL) || type.is(DamageTypes.FELL_OUT_OF_WORLD)) {
                return;   // /kill、虚空不可减免
            }
        }
        float incoming = event.getNewDamage();
        if (incoming <= 0.0F) {
            return;
        }
        // 固定 50% 全类型减伤（含摔落/箭/爆炸等）。
        float after = (float) (incoming * (1.0D - RIDING_REDUCTION));
        event.setNewDamage(after);
        DiceGameMod.LOGGER.debug("[青春少女·坐骑] 骑乘减伤：固定 50% {}→{}",
                incoming, after);
    }
}
