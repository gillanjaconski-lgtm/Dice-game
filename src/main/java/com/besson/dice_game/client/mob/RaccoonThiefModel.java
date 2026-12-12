package com.besson.dice_game.client.mob;

import com.besson.dice_game.mob.RaccoonThiefEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;

import com.besson.dice_game.Config;

/** 小浣熊（小偷）原版模型（由 Bedrock 模型转换，无 GeckoLib 依赖）。 */
public class RaccoonThiefModel extends EntityModel<RaccoonThiefEntity> {

    public static final float WALK_DURATION = 1.25f;
    public static final float RUN_DURATION = 0.4444f;

    private final ModelPart body;
    private final ModelPart head;
    private final ModelPart shades;
    private final ModelPart cigar;
    private final ModelPart rightArm;
    private final ModelPart leftArm;
    private final ModelPart rightLeg;
    private final ModelPart leftLeg;
    private final ModelPart tail;
    private final ModelPart bag;
    private final ModelPart chain;

    private static final float[] IDLE_BODY_T = {0.000f, 0.900f, 1.500f, 2.000f};
    private static final float[] IDLE_BODY_X = {-0.000f, -1.600f, -0.400f, -0.000f};
    private static final float[] IDLE_BODY_Y = {0.000f, 0.000f, 0.000f, 0.000f};
    private static final float[] IDLE_BODY_Z = {-0.000f, 0.600f, -0.300f, -0.000f};
    private static final float[] IDLE_TAIL_T = {0.000f, 0.500f, 1.000f, 1.500f, 2.000f};
    private static final float[] IDLE_TAIL_X = {-0.000f, -0.000f, -0.000f, -0.000f, -0.000f};
    private static final float[] IDLE_TAIL_Y = {0.000f, 10.000f, 1.000f, -10.000f, 0.000f};
    private static final float[] IDLE_TAIL_Z = {-0.000f, -0.000f, -0.000f, -0.000f, -0.000f};
    private static final float[] IDLE_BAG_T = {0.000f, 0.900f, 1.600f, 2.000f};
    private static final float[] IDLE_BAG_X = {-0.000f, -1.000f, 0.400f, -0.000f};
    private static final float[] IDLE_BAG_Y = {0.000f, 0.000f, 0.000f, 0.000f};
    private static final float[] IDLE_BAG_Z = {-0.000f, -0.000f, -0.000f, -0.000f};
    private static final float[] IDLE_CIGAR_T = {0.000f, 1.000f, 2.000f};
    private static final float[] IDLE_CIGAR_X = {-0.000f, 1.500f, -0.000f};
    private static final float[] IDLE_CIGAR_Y = {0.000f, 0.000f, 0.000f};
    private static final float[] IDLE_CIGAR_Z = {-0.000f, -0.000f, -0.000f};
    private static final float[] IDLE_CHAIN_T = {0.000f, 0.900f, 2.000f};
    private static final float[] IDLE_CHAIN_X = {-0.000f, -1.200f, -0.000f};
    private static final float[] IDLE_CHAIN_Y = {0.000f, 0.000f, 0.000f};
    private static final float[] IDLE_CHAIN_Z = {-0.000f, -0.000f, -0.000f};
    private static final float[] IDLE_RIGHTARM_T = {0.000f, 0.900f, 1.350f, 2.000f};
    private static final float[] IDLE_RIGHTARM_X = {0.000f, 0.000f, 0.000f, 0.000f};
    private static final float[] IDLE_RIGHTARM_Y = {0.000f, 0.000f, 0.000f, 0.000f};
    private static final float[] IDLE_RIGHTARM_Z = {-0.000f, -6.000f, -2.700f, -0.000f};
    private static final float[] IDLE_LEFTARM_T = {0.000f, 0.900f, 1.350f, 2.000f};
    private static final float[] IDLE_LEFTARM_X = {0.000f, 0.000f, 0.000f, 0.000f};
    private static final float[] IDLE_LEFTARM_Y = {0.000f, 0.000f, 0.000f, 0.000f};
    private static final float[] IDLE_LEFTARM_Z = {0.000f, 6.000f, 2.700f, 0.000f};
    private static final float[] WALK_RIGHTARM_T = {0.000f, 0.625f, 1.250f};
    private static final float[] WALK_RIGHTARM_X = {-26.000f, 26.000f, -26.000f};
    private static final float[] WALK_RIGHTARM_Y = {0.000f, 0.000f, 0.000f};
    private static final float[] WALK_RIGHTARM_Z = {-0.000f, -0.000f, -0.000f};
    private static final float[] WALK_LEFTLEG_T = {0.000f, 0.625f, 1.250f};
    private static final float[] WALK_LEFTLEG_X = {-26.000f, 26.000f, -26.000f};
    private static final float[] WALK_LEFTLEG_Y = {0.000f, 0.000f, 0.000f};
    private static final float[] WALK_LEFTLEG_Z = {-0.000f, -0.000f, -0.000f};
    private static final float[] WALK_LEFTARM_T = {0.000f, 0.625f, 1.250f};
    private static final float[] WALK_LEFTARM_X = {26.000f, -26.000f, 26.000f};
    private static final float[] WALK_LEFTARM_Y = {0.000f, 0.000f, 0.000f};
    private static final float[] WALK_LEFTARM_Z = {-0.000f, -0.000f, -0.000f};
    private static final float[] WALK_RIGHTLEG_T = {0.000f, 0.625f, 1.250f};
    private static final float[] WALK_RIGHTLEG_X = {26.000f, -26.000f, 26.000f};
    private static final float[] WALK_RIGHTLEG_Y = {0.000f, 0.000f, 0.000f};
    private static final float[] WALK_RIGHTLEG_Z = {-0.000f, -0.000f, -0.000f};
    private static final float[] WALK_BODY_T = {0.000f, 0.312f, 0.625f, 0.938f, 1.250f};
    private static final float[] WALK_BODY_X = {-3.000f, -1.500f, -3.000f, -1.500f, -3.000f};
    private static final float[] WALK_BODY_Y = {0.000f, 0.000f, 0.000f, 0.000f, 0.000f};
    private static final float[] WALK_BODY_Z = {1.800f, -0.000f, -1.800f, -0.000f, 1.800f};
    private static final float[] WALK_TAIL_T = {0.000f, 0.625f, 1.250f};
    private static final float[] WALK_TAIL_X = {-0.000f, -0.000f, -0.000f};
    private static final float[] WALK_TAIL_Y = {8.000f, -8.000f, 8.000f};
    private static final float[] WALK_TAIL_Z = {-0.000f, -0.000f, -0.000f};
    private static final float[] WALK_BAG_T = {0.000f, 0.312f, 0.625f, 0.938f, 1.250f};
    private static final float[] WALK_BAG_X = {-0.000f, -0.000f, -0.000f, -0.000f, -0.000f};
    private static final float[] WALK_BAG_Y = {0.000f, 0.000f, 0.000f, 0.000f, 0.000f};
    private static final float[] WALK_BAG_Z = {1.500f, -1.200f, 1.500f, -1.200f, 1.500f};
    private static final float[] RUN_RIGHTARM_T = {0.000f, 0.220f, 0.440f};
    private static final float[] RUN_RIGHTARM_X = {-42.000f, 30.000f, -42.000f};
    private static final float[] RUN_RIGHTARM_Y = {0.000f, 0.000f, 0.000f};
    private static final float[] RUN_RIGHTARM_Z = {-0.000f, -0.000f, -0.000f};
    private static final float[] RUN_LEFTLEG_T = {0.000f, 0.220f, 0.440f};
    private static final float[] RUN_LEFTLEG_X = {-42.000f, 30.000f, -42.000f};
    private static final float[] RUN_LEFTLEG_Y = {0.000f, 0.000f, 0.000f};
    private static final float[] RUN_LEFTLEG_Z = {-0.000f, -0.000f, -0.000f};
    private static final float[] RUN_LEFTARM_T = {0.000f, 0.220f, 0.440f};
    private static final float[] RUN_LEFTARM_X = {30.000f, -42.000f, 30.000f};
    private static final float[] RUN_LEFTARM_Y = {0.000f, 0.000f, 0.000f};
    private static final float[] RUN_LEFTARM_Z = {-0.000f, -0.000f, -0.000f};
    private static final float[] RUN_RIGHTLEG_T = {0.000f, 0.220f, 0.440f};
    private static final float[] RUN_RIGHTLEG_X = {30.000f, -42.000f, 30.000f};
    private static final float[] RUN_RIGHTLEG_Y = {0.000f, 0.000f, 0.000f};
    private static final float[] RUN_RIGHTLEG_Z = {-0.000f, -0.000f, -0.000f};
    private static final float[] RUN_BODY_T = {0.000f, 0.110f, 0.220f, 0.330f, 0.440f};
    private static final float[] RUN_BODY_X = {-12.000f, -4.000f, -12.000f, -4.000f, -12.000f};
    private static final float[] RUN_BODY_Y = {0.000f, 0.000f, 0.000f, 0.000f, 0.000f};
    private static final float[] RUN_BODY_Z = {2.500f, -0.000f, -2.500f, -0.000f, 2.500f};
    private static final float[] RUN_TAIL_T = {0.000f, 0.110f, 0.220f, 0.330f, 0.440f};
    private static final float[] RUN_TAIL_X = {14.000f, 8.000f, 14.000f, 8.000f, 14.000f};
    private static final float[] RUN_TAIL_Y = {7.000f, 0.000f, -7.000f, 0.000f, 7.000f};
    private static final float[] RUN_TAIL_Z = {-0.000f, -0.000f, -0.000f, -0.000f, -0.000f};
    private static final float[] RUN_BAG_T = {0.000f, 0.110f, 0.220f, 0.330f, 0.440f};
    private static final float[] RUN_BAG_X = {-0.000f, -0.000f, -0.000f, -0.000f, -0.000f};
    private static final float[] RUN_BAG_Y = {0.000f, 0.000f, 0.000f, 0.000f, 0.000f};
    private static final float[] RUN_BAG_Z = {3.000f, -2.000f, -3.000f, 2.000f, 3.000f};
    private static final float[] RUN_CIGAR_T = {0.000f, 0.220f, 0.440f};
    private static final float[] RUN_CIGAR_X = {-3.000f, 3.000f, -3.000f};
    private static final float[] RUN_CIGAR_Y = {0.000f, 0.000f, 0.000f};
    private static final float[] RUN_CIGAR_Z = {-0.000f, -0.000f, -0.000f};
    private static final float[] RUN_CHAIN_T = {0.000f, 0.110f, 0.220f, 0.330f, 0.440f};
    private static final float[] RUN_CHAIN_X = {4.000f, -2.000f, 4.000f, -2.000f, 4.000f};
    private static final float[] RUN_CHAIN_Y = {0.000f, 0.000f, 0.000f, 0.000f, 0.000f};
    private static final float[] RUN_CHAIN_Z = {-0.000f, -0.000f, -0.000f, -0.000f, -0.000f};

    public RaccoonThiefModel(ModelPart root) {
        super(RenderType::entityCutoutNoCull);
        this.body = root.getChild("body");
        this.head = this.body.getChild("head");
        this.shades = this.head.getChild("shades");
        this.cigar = this.head.getChild("cigar");
        this.rightArm = this.body.getChild("rightArm");
        this.leftArm = this.body.getChild("leftArm");
        this.rightLeg = this.body.getChild("rightLeg");
        this.leftLeg = this.body.getChild("leftLeg");
        this.tail = this.body.getChild("tail");
        this.bag = this.body.getChild("bag");
        this.chain = this.body.getChild("chain");
    }

    public static LayerDefinition createBodyLayer() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        PartDefinition body = root.addOrReplaceChild("body", CubeListBuilder.create()
                .texOffs(0, 0).addBox(-5.00f, -2.00f, -3.00f, 10.00f, 6.00f, 6.00f)
                , PartPose.offsetAndRotation(0.00f, 17.10f, 0.00f, 0f, 0f, 0f));
        PartDefinition head = body.addOrReplaceChild("head", CubeListBuilder.create()
                .texOffs(32, 0).addBox(-4.50f, -7.00f, -6.00f, 9.00f, 7.00f, 7.00f)
                .texOffs(64, 0).addBox(-2.00f, -3.00f, -7.00f, 4.00f, 2.00f, 1.00f)
                .texOffs(74, 0).addBox(-0.50f, -2.50f, -8.00f, 1.00f, 1.00f, 1.00f)
                .texOffs(78, 0).addBox(-4.50f, -10.00f, -4.00f, 3.00f, 3.00f, 2.00f)
                .texOffs(88, 0).addBox(1.50f, -10.00f, -4.00f, 3.00f, 3.00f, 2.00f)
                , PartPose.offsetAndRotation(0.00f, -2.00f, 0.00f, 0f, 0f, 0f));
        PartDefinition shades = head.addOrReplaceChild("shades", CubeListBuilder.create()
                .texOffs(98, 0).addBox(-5.00f, -1.00f, 3.40f, 10.00f, 2.00f, 1.00f)
                .texOffs(120, 0).addBox(-4.00f, 1.00f, 3.40f, 3.00f, 1.00f, 1.00f)
                .texOffs(128, 0).addBox(1.00f, 1.00f, 3.40f, 3.00f, 1.00f, 1.00f)
                , PartPose.offsetAndRotation(0.00f, -4.00f, -10.00f, 0f, 0f, 0f));
        PartDefinition cigar = head.addOrReplaceChild("cigar", CubeListBuilder.create()
                .texOffs(136, 0).addBox(-0.50f, 0.00f, 1.00f, 1.00f, 1.00f, 5.00f)
                , PartPose.offsetAndRotation(1.00f, -1.00f, -12.00f, 0f, 0f, 0f));
        PartDefinition rightArm = body.addOrReplaceChild("rightArm", CubeListBuilder.create()
                .texOffs(148, 0).addBox(-1.00f, 0.11f, -1.84f, 2.00f, 4.00f, 3.00f)
                , PartPose.offsetAndRotation(6.00f, -1.00f, 0.00f, 0f, 0f, 0f));
        PartDefinition leftArm = body.addOrReplaceChild("leftArm", CubeListBuilder.create()
                .texOffs(158, 0).addBox(-2.00f, -0.47f, -1.58f, 2.00f, 4.00f, 3.00f)
                , PartPose.offsetAndRotation(-5.00f, 0.00f, 0.00f, 0f, 0f, 0f));
        PartDefinition rightLeg = body.addOrReplaceChild("rightLeg", CubeListBuilder.create()
                .texOffs(168, 0).addBox(-2.00f, 0.90f, -1.57f, 3.00f, 2.00f, 3.00f)
                .texOffs(180, 0).addBox(-2.00f, 2.90f, -3.57f, 3.00f, 1.00f, 4.00f)
                , PartPose.offsetAndRotation(3.00f, 3.00f, 1.00f, 0f, 0f, 0f));
        PartDefinition leftLeg = body.addOrReplaceChild("leftLeg", CubeListBuilder.create()
                .texOffs(194, 0).addBox(-1.00f, 0.90f, -2.39f, 3.00f, 2.00f, 3.00f)
                .texOffs(206, 0).addBox(-1.00f, 2.90f, -4.39f, 3.00f, 1.00f, 4.00f)
                , PartPose.offsetAndRotation(-3.00f, 3.00f, 1.00f, 0f, 0f, 0f));
        PartDefinition tail = body.addOrReplaceChild("tail", CubeListBuilder.create()
                .texOffs(220, 0).addBox(-2.00f, 2.00f, -1.00f, 4.00f, 3.00f, 4.00f)
                .texOffs(236, 0).addBox(-2.00f, 1.00f, 3.00f, 4.00f, 3.00f, 4.00f)
                .texOffs(252, 0).addBox(-2.00f, 0.00f, 7.00f, 3.00f, 3.00f, 3.00f)
                , PartPose.offsetAndRotation(0.00f, 1.00f, 4.00f, 0f, 0f, 0f));
        PartDefinition bag = body.addOrReplaceChild("bag", CubeListBuilder.create()
                .texOffs(264, 0).addBox(-4.00f, -5.00f, -3.00f, 8.00f, 9.00f, 9.00f)
                .texOffs(298, 0).addBox(-1.00f, -7.00f, 0.00f, 2.00f, 2.00f, 2.00f)
                , PartPose.offsetAndRotation(0.00f, -2.00f, 4.00f, 0f, 0f, 0f));
        PartDefinition chain = body.addOrReplaceChild("chain", CubeListBuilder.create()
                .texOffs(306, 0).addBox(-3.50f, -1.10f, -1.00f, 0.70f, 0.80f, 0.90f)
                .texOffs(310, 0).addBox(-1.50f, -0.10f, -1.00f, 0.70f, 0.80f, 0.90f)
                .texOffs(314, 0).addBox(0.50f, -0.10f, -1.00f, 0.70f, 0.80f, 0.90f)
                .texOffs(318, 0).addBox(2.50f, -1.10f, -1.00f, 0.70f, 0.80f, 0.90f)
                , PartPose.offsetAndRotation(0.00f, -1.00f, -3.00f, 0f, 0f, 0f));
        return LayerDefinition.create(mesh, 512, 512);
    }

    private void resetPose() {
        for (ModelPart p : new ModelPart[]{body, head, shades, cigar, rightArm, leftArm,
                rightLeg, leftLeg, tail, bag, chain}) {
            p.xRot = 0f;
            p.yRot = 0f;
            p.zRot = 0f;
        }
    }

    private static float sample(float[] times, float[] values, float t) {
        if (times.length == 0) {
            return 0f;
        }
        if (t <= times[0]) {
            return values[0];
        }
        for (int i = 1; i < times.length; i++) {
            if (t <= times[i]) {
                float k = (t - times[i - 1]) / (times[i] - times[i - 1]);
                return Mth.lerp(k, values[i - 1], values[i]);
            }
        }
        return values[values.length - 1];
    }

    private static float fx(float deg) {
        float d = Config.b(Config.RACCOON_FLIP_X, false) ? -deg : deg;
        return (float) Math.toRadians(d);
    }

    private static float fy(float deg) {
        float d = Config.b(Config.RACCOON_FLIP_Y, false) ? -deg : deg;
        return (float) Math.toRadians(d);
    }

    private static float fz(float deg) {
        float d = Config.b(Config.RACCOON_FLIP_Z, false) ? -deg : deg;
        return (float) Math.toRadians(d);
    }

    private void applyIdle(float t) {
        resetPose();
        this.body.xRot = fx(sample(IDLE_BODY_T, IDLE_BODY_X, t));
        this.body.yRot = fy(sample(IDLE_BODY_T, IDLE_BODY_Y, t));
        this.body.zRot = fz(sample(IDLE_BODY_T, IDLE_BODY_Z, t));
        this.tail.xRot = fx(sample(IDLE_TAIL_T, IDLE_TAIL_X, t));
        this.tail.yRot = fy(sample(IDLE_TAIL_T, IDLE_TAIL_Y, t));
        this.tail.zRot = fz(sample(IDLE_TAIL_T, IDLE_TAIL_Z, t));
        this.bag.xRot = fx(sample(IDLE_BAG_T, IDLE_BAG_X, t));
        this.bag.yRot = fy(sample(IDLE_BAG_T, IDLE_BAG_Y, t));
        this.bag.zRot = fz(sample(IDLE_BAG_T, IDLE_BAG_Z, t));
        this.cigar.xRot = fx(sample(IDLE_CIGAR_T, IDLE_CIGAR_X, t));
        this.cigar.yRot = fy(sample(IDLE_CIGAR_T, IDLE_CIGAR_Y, t));
        this.cigar.zRot = fz(sample(IDLE_CIGAR_T, IDLE_CIGAR_Z, t));
        this.chain.xRot = fx(sample(IDLE_CHAIN_T, IDLE_CHAIN_X, t));
        this.chain.yRot = fy(sample(IDLE_CHAIN_T, IDLE_CHAIN_Y, t));
        this.chain.zRot = fz(sample(IDLE_CHAIN_T, IDLE_CHAIN_Z, t));
        this.rightArm.xRot = fx(sample(IDLE_RIGHTARM_T, IDLE_RIGHTARM_X, t));
        this.rightArm.yRot = fy(sample(IDLE_RIGHTARM_T, IDLE_RIGHTARM_Y, t));
        this.rightArm.zRot = fz(sample(IDLE_RIGHTARM_T, IDLE_RIGHTARM_Z, t));
        this.leftArm.xRot = fx(sample(IDLE_LEFTARM_T, IDLE_LEFTARM_X, t));
        this.leftArm.yRot = fy(sample(IDLE_LEFTARM_T, IDLE_LEFTARM_Y, t));
        this.leftArm.zRot = fz(sample(IDLE_LEFTARM_T, IDLE_LEFTARM_Z, t));
    }

    private void applyWalk(float t) {
        resetPose();
        this.rightArm.xRot = fx(sample(WALK_RIGHTARM_T, WALK_RIGHTARM_X, t));
        this.rightArm.yRot = fy(sample(WALK_RIGHTARM_T, WALK_RIGHTARM_Y, t));
        this.rightArm.zRot = fz(sample(WALK_RIGHTARM_T, WALK_RIGHTARM_Z, t));
        this.leftLeg.xRot = fx(sample(WALK_LEFTLEG_T, WALK_LEFTLEG_X, t));
        this.leftLeg.yRot = fy(sample(WALK_LEFTLEG_T, WALK_LEFTLEG_Y, t));
        this.leftLeg.zRot = fz(sample(WALK_LEFTLEG_T, WALK_LEFTLEG_Z, t));
        this.leftArm.xRot = fx(sample(WALK_LEFTARM_T, WALK_LEFTARM_X, t));
        this.leftArm.yRot = fy(sample(WALK_LEFTARM_T, WALK_LEFTARM_Y, t));
        this.leftArm.zRot = fz(sample(WALK_LEFTARM_T, WALK_LEFTARM_Z, t));
        this.rightLeg.xRot = fx(sample(WALK_RIGHTLEG_T, WALK_RIGHTLEG_X, t));
        this.rightLeg.yRot = fy(sample(WALK_RIGHTLEG_T, WALK_RIGHTLEG_Y, t));
        this.rightLeg.zRot = fz(sample(WALK_RIGHTLEG_T, WALK_RIGHTLEG_Z, t));
        this.body.xRot = fx(sample(WALK_BODY_T, WALK_BODY_X, t));
        this.body.yRot = fy(sample(WALK_BODY_T, WALK_BODY_Y, t));
        this.body.zRot = fz(sample(WALK_BODY_T, WALK_BODY_Z, t));
        this.tail.xRot = fx(sample(WALK_TAIL_T, WALK_TAIL_X, t));
        this.tail.yRot = fy(sample(WALK_TAIL_T, WALK_TAIL_Y, t));
        this.tail.zRot = fz(sample(WALK_TAIL_T, WALK_TAIL_Z, t));
        this.bag.xRot = fx(sample(WALK_BAG_T, WALK_BAG_X, t));
        this.bag.yRot = fy(sample(WALK_BAG_T, WALK_BAG_Y, t));
        this.bag.zRot = fz(sample(WALK_BAG_T, WALK_BAG_Z, t));
    }

    private void applyRun(float t) {
        resetPose();
        this.rightArm.xRot = fx(sample(RUN_RIGHTARM_T, RUN_RIGHTARM_X, t));
        this.rightArm.yRot = fy(sample(RUN_RIGHTARM_T, RUN_RIGHTARM_Y, t));
        this.rightArm.zRot = fz(sample(RUN_RIGHTARM_T, RUN_RIGHTARM_Z, t));
        this.leftLeg.xRot = fx(sample(RUN_LEFTLEG_T, RUN_LEFTLEG_X, t));
        this.leftLeg.yRot = fy(sample(RUN_LEFTLEG_T, RUN_LEFTLEG_Y, t));
        this.leftLeg.zRot = fz(sample(RUN_LEFTLEG_T, RUN_LEFTLEG_Z, t));
        this.leftArm.xRot = fx(sample(RUN_LEFTARM_T, RUN_LEFTARM_X, t));
        this.leftArm.yRot = fy(sample(RUN_LEFTARM_T, RUN_LEFTARM_Y, t));
        this.leftArm.zRot = fz(sample(RUN_LEFTARM_T, RUN_LEFTARM_Z, t));
        this.rightLeg.xRot = fx(sample(RUN_RIGHTLEG_T, RUN_RIGHTLEG_X, t));
        this.rightLeg.yRot = fy(sample(RUN_RIGHTLEG_T, RUN_RIGHTLEG_Y, t));
        this.rightLeg.zRot = fz(sample(RUN_RIGHTLEG_T, RUN_RIGHTLEG_Z, t));
        this.body.xRot = fx(sample(RUN_BODY_T, RUN_BODY_X, t));
        this.body.yRot = fy(sample(RUN_BODY_T, RUN_BODY_Y, t));
        this.body.zRot = fz(sample(RUN_BODY_T, RUN_BODY_Z, t));
        this.tail.xRot = fx(sample(RUN_TAIL_T, RUN_TAIL_X, t));
        this.tail.yRot = fy(sample(RUN_TAIL_T, RUN_TAIL_Y, t));
        this.tail.zRot = fz(sample(RUN_TAIL_T, RUN_TAIL_Z, t));
        this.bag.xRot = fx(sample(RUN_BAG_T, RUN_BAG_X, t));
        this.bag.yRot = fy(sample(RUN_BAG_T, RUN_BAG_Y, t));
        this.bag.zRot = fz(sample(RUN_BAG_T, RUN_BAG_Z, t));
        this.cigar.xRot = fx(sample(RUN_CIGAR_T, RUN_CIGAR_X, t));
        this.cigar.yRot = fy(sample(RUN_CIGAR_T, RUN_CIGAR_Y, t));
        this.cigar.zRot = fz(sample(RUN_CIGAR_T, RUN_CIGAR_Z, t));
        this.chain.xRot = fx(sample(RUN_CHAIN_T, RUN_CHAIN_X, t));
        this.chain.yRot = fy(sample(RUN_CHAIN_T, RUN_CHAIN_Y, t));
        this.chain.zRot = fz(sample(RUN_CHAIN_T, RUN_CHAIN_Z, t));
    }

    @Override
    public void setupAnim(RaccoonThiefEntity entity, float limbSwing, float limbSwingAmount,
                          float ageInTicks, float netHeadYaw, float headPitch) {
        resetPose();
        if (!Config.b(Config.RACCOON_ANIM, true)) {
            return;
        }
        float t = ageInTicks / 20f;
        double speed = entity.getDeltaMovement().horizontalDistanceSqr();
        if (speed > 0.02D) {
            applyRun(t % RUN_DURATION);
        } else if (speed > 1.0E-4D) {
            applyWalk(t % WALK_DURATION);
        } else {
            applyIdle(t % 2.0f);
        }
    }

    @Override
    public void renderToBuffer(PoseStack poseStack, VertexConsumer buffer, int packedLight,
                               int packedOverlay, int color) {
        // body 已包含所有子骨骼，递归渲染即可（不要再逐个渲染，否则会重复）
        this.body.render(poseStack, buffer, packedLight, packedOverlay, color);
    }
}
