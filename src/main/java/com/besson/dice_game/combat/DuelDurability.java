package com.besson.dice_game.combat;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.DiggerItem;
import net.minecraft.world.item.ItemStack;

/** 只在本场服务端会话保留原栈身份，不把可变物品塞进网络/动画快照。 */
final class DuelDurability {
    private record Held(ServerPlayer owner, ItemStack original) {}
    private final List<Held> eligible = new ArrayList<>(2);

    void capture(ServerPlayer owner) {
        AttributeInstance attack = owner.getAttribute(Attributes.ATTACK_DAMAGE);
        if (attack == null || owner.isCreative() || owner.isSpectator()) return;
        for (EquipmentSlot slot : List.of(EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND)) {
            ItemStack stack = owner.getItemBySlot(slot);
            if (stack.isEmpty() || !stack.isDamageableItem()) continue;
            // 只在属性副本移除实际生效的本槽修饰符。保留角色/药水等，按原版计算
            // 加法、乘法和上限，再按 ArenaStats 同一取整规则比较净贡献。
            AttributeInstance without = new AttributeInstance(Attributes.ATTACK_DAMAGE, ignored -> {});
            without.replaceFrom(attack);
            stack.forEachModifier(slot, (attribute, modifier) -> {
                if (attribute.equals(Attributes.ATTACK_DAMAGE) && modifier.equals(attack.getModifier(modifier.id()))) {
                    without.removeModifier(modifier);
                }
            });
            if (Math.ceil(attack.getValue()) > Math.max(1, Math.ceil(without.getValue()))) {
                eligible.add(new Held(owner, stack));
            }
        }
    }

    void attack(Entity actor, LivingEntity target) {
        if (!(actor instanceof ServerPlayer owner) || !owner.isAlive() || owner.isSpectator() || owner.isCreative()
                || target == null || !target.isAlive()) return;
        for (Held held : eligible) {
            if (held.owner() != owner) continue;
            ItemStack stack = held.original();
            if (stack.isEmpty() || !stack.isDamageableItem()) continue;
            // 仅原物仍在本人手中/背包时扣费，绝不靠物品类型或相同组件猜测替代品。
            EquipmentSlot hand = stack == owner.getMainHandItem() ? EquipmentSlot.MAINHAND
                    : stack == owner.getOffhandItem() ? EquipmentSlot.OFFHAND : null;
            // 对齐原版 DiggerItem.postHurtEnemy 的两点工具损耗。hurtAndBreak 处理耐久附魔与破损。
            int cost = stack.getItem() instanceof DiggerItem ? 2 : 1;
            if (hand != null) {
                stack.hurtAndBreak(cost, owner, hand);
            } else if (owner.getInventory().items.stream().anyMatch(item -> item == stack)) {
                stack.hurtAndBreak(cost, owner.serverLevel(), owner, item -> owner.awardStat(Stats.ITEM_BROKEN.get(item)));
            } else {
                continue;
            }
            owner.getInventory().setChanged();
        }
    }
}
