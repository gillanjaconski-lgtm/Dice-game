package com.besson.dice_game.client.entity;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.entity.YouthMountEntity;

import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.resources.ResourceLocation;

/**
 * 星光摩托模型（由 星光摩托.bbmodel 自动转换：盒式 UV，贴图 128×128，59 个立方体 / 354 Quads / 708 Tris）。
 *
 * <p>结构：chassis（车架根骨骼）→ body / wheel_front / wheel_rear（含 12 段旋转轮胎子骨骼）；车轮绕 X 轴按车速自转。</p>
 */
public class StarBikeModel extends EntityModel<YouthMountEntity> {

    public static final ModelLayerLocation LAYER = new ModelLayerLocation(
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "star_bike"), "main");

    private final ModelPart chassis;
    private final ModelPart body;
    private final ModelPart wheelFront;
    private final ModelPart wheelRear;

    public StarBikeModel(ModelPart root) {
        this.chassis = root.getChild("chassis");
        this.body = this.chassis.getChild("body");
        this.wheelFront = this.chassis.getChild("wheel_front");
        this.wheelRear = this.chassis.getChild("wheel_rear");
    }

    public static LayerDefinition createBodyLayer() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();

        root.addOrReplaceChild("chassis", CubeListBuilder.create(), PartPose.ZERO);

        PartDefinition body = root.getChild("chassis").addOrReplaceChild("body",
                CubeListBuilder.create()
                        .texOffs(58, 0).addBox(-1.5F, -6.1F, -10F, 3F, 3F, 18F)
                        .texOffs(0, 25).addBox(-2.85F, -1.1F, -15F, 1F, 2F, 14F)
                        .texOffs(31, 25).addBox(1.85F, -1.1F, -15F, 1F, 2F, 14F)
                        .texOffs(62, 25).addBox(3F, -2.7F, -18.5F, 3F, 3F, 12F)
                        .texOffs(93, 25).addBox(-3F, -4F, -3.9F, 6F, 6F, 8F)
                        .texOffs(0, 42).addBox(-4F, -13.55F, 7F, 8F, 8F, 6F)
                        .texOffs(29, 42).addBox(-3.5F, -9.8F, -1.25F, 7F, 4F, 8F)
                        .texOffs(60, 42).addBox(-3.5F, -9.6F, -11.25F, 7F, 2F, 10F)
                        .texOffs(95, 42).addBox(-3F, -12.4F, -18.8F, 6F, 4F, 8F)
                        .texOffs(0, 57).addBox(1.7F, -0.8F, -7.25F, 3F, 2F, 10F)
                        .texOffs(27, 57).addBox(-2.5F, -12.75F, 11.25F, 5F, 3F, 6F)
                        .texOffs(50, 57).addBox(-2.45F, -5.5F, 14F, 1F, 7F, 2F)
                        .texOffs(57, 57).addBox(1.45F, -5.5F, 14F, 1F, 7F, 2F)
                        .texOffs(119, 88).addBox(-0.5F, -6.5F, -10.2F, 1F, 6F, 2F)
                        .texOffs(26, 97).addBox(-2.5F, -4.55F, 4.4F, 5F, 4F, 2F)
                        .texOffs(41, 97).addBox(-2F, -12.6F, -21.8F, 4F, 3F, 3F)
                        .texOffs(56, 97).addBox(-2.5F, -16.4F, 7.4F, 5F, 3F, 3F)
                        .texOffs(73, 97).addBox(-2.5F, -10.9F, 16.9F, 5F, 2F, 4F)
                        .texOffs(92, 97).addBox(-3.5F, -13.3F, -18F, 7F, 1F, 4F)
                        .texOffs(0, 104).addBox(-3F, -1.9F, 3.9F, 6F, 1F, 3F)
                        .texOffs(19, 104).addBox(-3F, -3.1F, 3.9F, 6F, 1F, 3F)
                        .texOffs(38, 104).addBox(-3F, -4.3F, 3.9F, 6F, 1F, 3F)
                        .texOffs(57, 104).addBox(-8.6F, -14F, 5.15F, 2F, 2F, 2F)
                        .texOffs(66, 104).addBox(6.6F, -14F, 5.15F, 2F, 2F, 2F)
                        .texOffs(75, 104).addBox(-1.5F, -12F, -22.2F, 3F, 2F, 1F)
                        .texOffs(84, 104).addBox(-6.5F, -13.5F, 5.15F, 13F, 1F, 2F)
                        .texOffs(115, 104).addBox(3F, -2.2F, -19.25F, 2F, 2F, 1F)
                        .texOffs(0, 109).addBox(-5.7F, -2F, -4.1F, 2F, 1F, 2F)
                        .texOffs(9, 109).addBox(3.7F, -2F, -4.1F, 2F, 1F, 2F)
                , PartPose.offset(0F, -9F, 0F));

        PartDefinition wheelFront = root.getChild("chassis").addOrReplaceChild("wheel_front",
                CubeListBuilder.create()
                        .texOffs(0, 0).addBox(-1F, -6F, -6F, 2F, 12F, 12F)
                        .texOffs(0, 97).addBox(-1.5F, -1.5F, -1.5F, 3F, 3F, 3F)
                        .texOffs(18, 109).addBox(-2F, -0.5F, -0.5F, 4F, 1F, 1F)
                , PartPose.offset(0F, -9.2F, 15F));
        wheelFront.addOrReplaceChild("wf_seg_0",
                CubeListBuilder.create()
                        .texOffs(64, 57).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offset(0F, 0F, 0F));
        wheelFront.addOrReplaceChild("wf_seg_1",
                CubeListBuilder.create()
                        .texOffs(81, 57).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-30), 0.0F, 0.0F));
        wheelFront.addOrReplaceChild("wf_seg_2",
                CubeListBuilder.create()
                        .texOffs(98, 57).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-60), 0.0F, 0.0F));
        wheelFront.addOrReplaceChild("wf_seg_3",
                CubeListBuilder.create()
                        .texOffs(0, 70).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-90), 0.0F, 0.0F));
        wheelFront.addOrReplaceChild("wf_seg_4",
                CubeListBuilder.create()
                        .texOffs(17, 70).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-120), 0.0F, 0.0F));
        wheelFront.addOrReplaceChild("wf_seg_5",
                CubeListBuilder.create()
                        .texOffs(34, 70).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-150), 0.0F, 0.0F));
        wheelFront.addOrReplaceChild("wf_seg_6",
                CubeListBuilder.create()
                        .texOffs(51, 70).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-180), 0.0F, 0.0F));
        wheelFront.addOrReplaceChild("wf_seg_7",
                CubeListBuilder.create()
                        .texOffs(68, 70).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-210), 0.0F, 0.0F));
        wheelFront.addOrReplaceChild("wf_seg_8",
                CubeListBuilder.create()
                        .texOffs(85, 70).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-240), 0.0F, 0.0F));
        wheelFront.addOrReplaceChild("wf_seg_9",
                CubeListBuilder.create()
                        .texOffs(102, 70).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-270), 0.0F, 0.0F));
        wheelFront.addOrReplaceChild("wf_seg_10",
                CubeListBuilder.create()
                        .texOffs(0, 79).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-300), 0.0F, 0.0F));
        wheelFront.addOrReplaceChild("wf_seg_11",
                CubeListBuilder.create()
                        .texOffs(17, 79).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-330), 0.0F, 0.0F));

        PartDefinition wheelRear = root.getChild("chassis").addOrReplaceChild("wheel_rear",
                CubeListBuilder.create()
                        .texOffs(29, 0).addBox(-1F, -6F, -6F, 2F, 12F, 12F)
                        .texOffs(13, 97).addBox(-1.5F, -1.5F, -1.5F, 3F, 3F, 3F)
                        .texOffs(29, 109).addBox(-2F, -0.5F, -0.5F, 4F, 1F, 1F)
                , PartPose.offset(0F, -9.2F, -15F));
        wheelRear.addOrReplaceChild("wr_seg_0",
                CubeListBuilder.create()
                        .texOffs(34, 79).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offset(0F, 0F, 0F));
        wheelRear.addOrReplaceChild("wr_seg_1",
                CubeListBuilder.create()
                        .texOffs(51, 79).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-30), 0.0F, 0.0F));
        wheelRear.addOrReplaceChild("wr_seg_2",
                CubeListBuilder.create()
                        .texOffs(68, 79).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-60), 0.0F, 0.0F));
        wheelRear.addOrReplaceChild("wr_seg_3",
                CubeListBuilder.create()
                        .texOffs(85, 79).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-90), 0.0F, 0.0F));
        wheelRear.addOrReplaceChild("wr_seg_4",
                CubeListBuilder.create()
                        .texOffs(102, 79).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-120), 0.0F, 0.0F));
        wheelRear.addOrReplaceChild("wr_seg_5",
                CubeListBuilder.create()
                        .texOffs(0, 88).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-150), 0.0F, 0.0F));
        wheelRear.addOrReplaceChild("wr_seg_6",
                CubeListBuilder.create()
                        .texOffs(17, 88).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-180), 0.0F, 0.0F));
        wheelRear.addOrReplaceChild("wr_seg_7",
                CubeListBuilder.create()
                        .texOffs(34, 88).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-210), 0.0F, 0.0F));
        wheelRear.addOrReplaceChild("wr_seg_8",
                CubeListBuilder.create()
                        .texOffs(51, 88).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-240), 0.0F, 0.0F));
        wheelRear.addOrReplaceChild("wr_seg_9",
                CubeListBuilder.create()
                        .texOffs(68, 88).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-270), 0.0F, 0.0F));
        wheelRear.addOrReplaceChild("wr_seg_10",
                CubeListBuilder.create()
                        .texOffs(85, 88).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-300), 0.0F, 0.0F));
        wheelRear.addOrReplaceChild("wr_seg_11",
                CubeListBuilder.create()
                        .texOffs(102, 88).addBox(-1.5F, -9F, -2.5F, 3F, 3F, 5F)
                , PartPose.offsetAndRotation(0F, 0F, 0F, (float) Math.toRadians(-330), 0.0F, 0.0F));

        return LayerDefinition.create(mesh, 128, 128);
    }

    @Override
    public void setupAnim(YouthMountEntity entity, float limbSwing, float limbSwingAmount,
                          float ageInTicks, float netHeadYaw, float headPitch) {
        // ageInTicks = tickCount + partialTick（渲染器传入），反推 partialTick 用于轮子平滑插值
        float partialTick = ageInTicks - entity.tickCount;
        float spin = (float) -Math.toRadians(entity.getWheelAngle(partialTick));
        this.wheelFront.xRot = spin;
        this.wheelRear.xRot = spin;
    }

    @Override
    public void renderToBuffer(com.mojang.blaze3d.vertex.PoseStack pose,
                               com.mojang.blaze3d.vertex.VertexConsumer consumer,
                               int packedLight, int packedOverlay, int color) {
        this.chassis.render(pose, consumer, packedLight, packedOverlay, color);
    }

    public ModelPart chassis() {
        return this.chassis;
    }
}