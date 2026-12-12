package com.besson.dice_game.mixin;

import com.besson.dice_game.client.arena.ArenaChipPoseScope;
import net.minecraft.client.model.AgeableListModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 星斗场「活版门」趴姿原版挥手兼容：
 * 原版 {@link HumanoidModel#setupAnim} 在 {@code swimAmount > 0} 时会用划水插值覆盖手臂姿态，
 * 本 Mixin 仅在星斗场活版门渲染作用域且处于挥手阶段时，重置主手划水偏移并重跑原版
 * {@link HumanoidModel#setupAttackAnimation}，确保趴姿下挥手动作清晰完整。
 */
@Mixin(HumanoidModel.class)
public abstract class HumanoidModelTrapdoorMixin<T extends LivingEntity> extends AgeableListModel<T> {

    @Shadow
    @Final
    public ModelPart rightArm;

    @Shadow
    @Final
    public ModelPart leftArm;

    @Shadow
    protected abstract HumanoidArm getAttackArm(T entity);

    @Shadow
    protected abstract void setupAttackAnimation(T entity, float ageInTicks);

    @Inject(method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("TAIL"))
    private void dice_game$preserveTrapdoorVanillaSwing(T entity, float limbSwing, float limbSwingAmount,
                                                       float ageInTicks, float netHeadYaw, float headPitch,
                                                       CallbackInfo ci) {
        if (!ArenaChipPoseScope.isTrapdoorSwingActive() || this.attackTime <= 0.0F) {
            return;
        }
        HumanoidArm armSide = this.getAttackArm(entity);
        ModelPart arm = armSide == HumanoidArm.RIGHT ? this.rightArm : this.leftArm;
        // 清除 swimAmount 末尾注入的划水举臂偏转，回到正常前挥基线后再叠原版挥手曲线
        arm.xRot = 0.0F;
        arm.yRot = 0.0F;
        arm.zRot = 0.0F;
        this.setupAttackAnimation(entity, ageInTicks);
    }
}
