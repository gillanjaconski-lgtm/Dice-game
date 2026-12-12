package com.besson.dice_game.chip.ability;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.chip.ChipLoadout;
import com.besson.dice_game.chip.ChipTechWheel;

import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/**
 * 常驻属性类筹码（S9）：每条筹码一组固定 id 的属性修正器。
 *
 * <p>沿用 {@code RoleBonuses} 的幂等套路：先按 id 移除再重挂，所以刷新多少次都不会叠加。
 * id 用 {@code chip_<筹码id>_<序号>}，与技能卡的 {@code skill_attack} 完全隔离 ——
 * 否则两条 +1 攻击的筹码会互相摘掉对方的修正器。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ChipPassives {

    private record Attr(Holder<Attribute> attribute, double amount) {
    }

    private static final Map<String, List<Attr>> TABLE = new LinkedHashMap<>();

    static {
        add("gen_knuckle2", Attributes.ATTACK_DAMAGE, 1.0D);
        add("gen_knuckle3", Attributes.ATTACK_DAMAGE, 2.0D);
        add("gen_knuckle4", Attributes.ATTACK_DAMAGE, 3.0D);
        add("mark_laser", Attributes.ATTACK_DAMAGE, 1.0D);
        add("mark_knife", Attributes.ATTACK_DAMAGE, 2.0D);
        add("tech_baton", Attributes.ATTACK_DAMAGE, 2.0D);
        // O4（2026-11-15）发电机：移速 +0.02（ADD_VALUE = 加法，不是乘算）
        add("tech_generator", Attributes.MOVEMENT_SPEED, 0.02D);
    }

    private ChipPassives() {
    }

    private static void add(String chipId, Holder<Attribute> attribute, double amount) {
        TABLE.computeIfAbsent(chipId, k -> new ArrayList<>()).add(new Attr(attribute, amount));
    }

    /** 按当前装备重算全部常驻属性加成（幂等） */
    public static void refresh(ServerPlayer player) {
        List<String> equipped = ChipLoadout.equippedIds(player);
        for (Map.Entry<String, List<Attr>> entry : TABLE.entrySet()) {
            String chipId = entry.getKey();
            List<Attr> attrs = entry.getValue();
            boolean worn = equipped.contains(chipId);
            for (int i = 0; i < attrs.size(); i++) {
                Attr a = attrs.get(i);
                AttributeInstance inst = player.getAttribute(a.attribute());
                if (inst == null) {
                    continue;
                }
                ResourceLocation id = id(chipId, i);
                inst.removeModifier(id);
                if (worn && Math.abs(a.amount()) > 1.0E-6D) {
                    inst.addPermanentModifier(
                            new AttributeModifier(id, a.amount(), AttributeModifier.Operation.ADD_VALUE));
                }
            }
        }
        // 发电跑轮：条件型移速（电量 > 6 才加 0.01），不能走上面的静态 TABLE
        refreshTechWheel(player);
        // 手摇发电机：条件型攻击力（电量 > 7 才 +2），同样不能走静态 TABLE
        refreshTechCrank(player);
        if (player.getHealth() > player.getMaxHealth()) {
            player.setHealth(player.getMaxHealth());
        }
    }

    /** 发电跑轮的移速修正器 id（与静态表的 {@code chip_<id>_<n>} 区分开，避免互相摘掉） */
    private static final ResourceLocation ID_TECH_WHEEL_SPEED =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "chip_tech_wheel_charge_speed");

    /**
     * 「发电跑轮」{@code tech_wheel} 的条件移速：<b>电量 &gt; 6 时移速 +0.01</b>。
     *
     * <p>文案（素材\遗物对应效果.txt / 核对清单 #50）：
     * 「每累计6骰点或奔跑60米获得1电量。<b>电量高于6时移动速度+0.01</b>」。</p>
     *
     * <p><b>为什么不能塞进静态 {@code TABLE}</b>：那条表的语义是「装着就加」，
     * 而这一条的生效条件是<b>运行时数值</b>（电量层数），电量一变就要重挂。
     * 所以单独一个方法，由两处调用：</p>
     * <ol>
     *   <li>{@link #refresh}（装备变化 / 登录 / 重生）；</li>
     *   <li>{@code ChipLayerSync#push}（层数变化后，见该类的调用点）。</li>
     * </ol>
     *
     * <p><b>「高于 6」是严格大于</b>：{@code charge > 6}，不是 {@code >= 6}。
     * 这与 {@code tech_surge}（潮涌引擎，文案明确是「≥6」）形成对照，
     * 两处阈值语义不同，别互相抄。</p>
     *
     * <p>幂等：先按固定 id 移除再按需重挂，重复调用不会叠加。</p>
     */
    public static void refreshTechWheel(ServerPlayer player) {
        AttributeInstance inst = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (inst == null) {
            return;
        }
        inst.removeModifier(ID_TECH_WHEEL_SPEED);
        if (!ChipLoadout.equippedIds(player).contains(ChipTechWheel.CHIP_ID)) {
            return;
        }
        int charge = com.besson.dice_game.chip.layer.LayerStore.get(
                player, com.besson.dice_game.chip.layer.LayerKind.CHARGE);
        if (charge > ChipTechWheel.CHARGE_THRESHOLD) {
            inst.addPermanentModifier(new AttributeModifier(ID_TECH_WHEEL_SPEED,
                    ChipTechWheel.SPEED_BONUS, AttributeModifier.Operation.ADD_VALUE));
        }
    }

    private static ResourceLocation id(String chipId, int index) {
        return ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "chip_" + chipId + "_" + index);
    }

    // ------------------------------------------------------------------
    // 手摇发电机 tech_crank：电量 > 7 时攻击力 +2（2026-11-17 改原版属性）
    // ------------------------------------------------------------------

    /** 手摇发电机「电量 > 7 时攻击力 +2」的属性修饰符 id */
    private static final ResourceLocation ID_TECH_CRANK_ATTACK =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "chip_tech_crank_charge_attack");

    /** 手摇发电机的筹码 id */
    private static final String CHIP_TECH_CRANK = "tech_crank";

    /**
     * 手摇发电机 {@code tech_crank}：<b>电量 &gt; 7 时攻击力 +2</b>。
     *
     * <p>文案（素材\遗物对应效果.txt:90）：
     * 「蓝-手摇发电机：发起决斗时，获得1电量。<b>电量层数＞7时攻击力+2</b>」。</p>
     *
     * <p><b>2026-11-17 用户裁定</b>：所有的攻击力增加类说明，只要没有明确表示
     * 「星斗场内/决斗时」，均为直接加到原版上。这一条的文案<b>没有</b>决斗限定
     * （「电量层数＞7时」是持有状态，不是决斗状态），所以从
     * {@code ChipAbilities} 的 {@code S4B_ATTACK → ctx.addAttack(2)}
     * 迁到本方法，挂 {@link Attributes#ATTACK_DAMAGE} 的属性修饰符，
     * <b>原版近战同样生效</b>。</p>
     *
     * <p><b>⚠ 为什么不能塞进静态 {@code TABLE}</b>：与发电跑轮同理 ——
     * 静态表的语义是「装着就加」，而这一条的生效条件是<b>运行时数值</b>（电量层数），
     * 电量一变就要重挂。调用点与 {@link #refreshTechWheel} 完全相同
     * （{@link #refresh} 与 {@code ChipLayerSync#push}）。</p>
     *
     * <p><b>「＞7」是严格大于</b>：{@code charge > 7}，即 8 层起才生效。
     * 与发电跑轮的 {@code charge > 6} 是两个不同的阈值，别互相抄。</p>
     *
     * <p>幂等：先按固定 id 移除再按需重挂，重复调用不会叠加。</p>
     */
    public static void refreshTechCrank(ServerPlayer player) {
        AttributeInstance inst = player.getAttribute(Attributes.ATTACK_DAMAGE);
        if (inst == null) {
            return;
        }
        inst.removeModifier(ID_TECH_CRANK_ATTACK);
        if (!ChipLoadout.equippedIds(player).contains(CHIP_TECH_CRANK)) {
            return;
        }
        int charge = com.besson.dice_game.chip.layer.LayerStore.get(
                player, com.besson.dice_game.chip.layer.LayerKind.CHARGE);
        if (charge > 7) {
            inst.addPermanentModifier(new AttributeModifier(
                    ID_TECH_CRANK_ATTACK, 2.0D, AttributeModifier.Operation.ADD_VALUE));
        }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            ChipEngine.onPlayerReady(sp);
            com.besson.dice_game.chip.layer.ChipLayerSync.push(sp);
            // 客户端那份 equipped 是静态的，跨世界会留旧值：登录时必须重发
            ChipLoadout.sync(sp);
        }
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            ChipEngine.onPlayerReady(sp);
            com.besson.dice_game.chip.layer.ChipLayerSync.push(sp);
            ChipLoadout.sync(sp);
        }
    }
}
