package com.besson.dice_game.compat.create;

import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.AllPartialModels;
import com.simibubi.create.content.kinetics.base.KineticBlockEntityRenderer;

import net.createmod.catnip.render.CachedBuffers;
import net.createmod.catnip.render.SuperByteBuffer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 永动曲柄的渲染器：画出<b>轴</b>与<b>会转的手柄</b>。
 *
 * <h2>为什么需要它</h2>
 * <p>{@link CreateCrankBlock#getRenderShape} 返回 {@code ENTITYBLOCK_ANIMATED}，
 * 意味着方块模型<b>不参与区块渲染</b>，全部内容都得由本渲染器画。要画两段：</p>
 * <ul>
 *   <li><b>轴</b> —— 方块模型（{@code models/block/create_crank.json}，经
 *       {@code "parent": "create:block/hand_crank/block"} 继承到 Create 的
 *       {@code Axis} 元素）；</li>
 *   <li><b>手柄</b> —— partial model {@code AllPartialModels.HAND_CRANK_HANDLE}，
 *       <b>不在</b> block 模型里，只能在这里单独画。</li>
 * </ul>
 *
 * <h2>★ 2026-11-16 修复：方块完全隐形</h2>
 * <p>症状是「放下后只有一个碰撞箱线框，看不到任何外观」。根因是<b>两条早退同时成立</b>：</p>
 * <ol>
 *   <li>{@code super.renderSafe(...)}（即 {@link KineticBlockEntityRenderer#renderSafe}）
 *       的第一条字节码就是
 *       {@code VisualizationManager.supportsVisualization(be.getLevel())} → {@code ifeq} →
 *       {@code return}。<b>装了 Flywheel 时它直接什么都不画</b>；</li>
 *   <li>本类原来在 {@code super.renderSafe(...)} 之后也有一模一样的早退
 *       （照抄 Create 的 {@code HandCrankRenderer}）。</li>
 * </ol>
 * <p>Create 的手摇曲柄为什么没事？因为它在 {@code HandCrankVisual} 里注册了 Flywheel
 * 可视化器，早退之后由 Flywheel 接手绘制。而<b>我们从未注册任何可视化器</b>
 * （{@code CreateCrankClient} 只注册 BER），于是 Flywheel 不画、BER 又早退 ——
 * <b>两边都不画</b>。</p>
 *
 * <p><b>修法</b>：既然没有 Flywheel 可视化器，就不该走「交给 Flywheel」那条路。
 * 具体做法是<b>两个早退都不走</b>：</p>
 * <ul>
 *   <li>不调 {@code super.renderSafe(...)}（它自己会早退），改为直接调用父类
 *       <b>早退之后</b>的那几行等价 API：{@code getRotatedModel} /
 *       {@code getRenderType} / {@code renderRotatingBuffer}，把轴自己画出来；</li>
 *   <li>删掉本类自己的 {@code supportsVisualization} 早退，手柄照常画。</li>
 * </ul>
 *
 * <p>之所以不用「删掉本类早退、继续调 super」的最省事写法：那样轴仍然画不出来
 * （super 内部还有一道早退），结果是「只有手柄、没有轴」。所以必须绕过 super。</p>
 *
 * <p><b>会不会画两遍？</b>不会。Flywheel 只为「注册了可视化器的 BE 类型」创建
 * visual（{@code BlockEntityTypeMixin#flywheel$getVisualizer()} 返回 null 时不建），
 * 我们的 BE 类型没有注册，Flywheel 侧没有任何绘制。</p>
 *
 * <h2>素材合规</h2>
 * <p>{@code AllPartialModels.HAND_CRANK_HANDLE} 是<b>运行时引用</b> Create 的
 * partial model，本模组<b>不复制</b> {@code handle.json} 或任何贴图
 * （Create 的 {@code assets/} 是 All Rights Reserved）。</p>
 *
 * <h2>实现依据</h2>
 * <p>逐条对照 Create 6.0.10 的 {@code HandCrankRenderer#renderSafe} 与
 * {@code KineticBlockEntityRenderer#renderSafe}（均为 MIT）字节码：</p>
 * <pre>
 * HandCrankRenderer#renderSafe:
 *   1: shouldRenderShaft()  → ifeq 20
 *  17: invokespecial KineticBlockEntityRenderer.renderSafe(...)   ← 画轴
 *  24: VisualizationManager.supportsVisualization(...)
 *  27: ifeq 31                                                    ← 为真则 return
 *  31.. 画手柄
 *
 * KineticBlockEntityRenderer#renderSafe:
 *   0: supportsVisualization(...) → ifeq 11
 *  10: return                                                      ← 为真直接 return
 *  11: getRenderedBlockState / getRenderType / getRotatedModel
 *  47: renderRotatingBuffer(...)                                   ← 真正画轴
 * </pre>
 *
 * <p>旋转角用 {@code getAngleForBe(be, pos, axis)}（Create 的标准动能角度），
 * 而不是 Create 手摇曲柄那个 {@code getIndependentAngle(partialTicks)} ——
 * 后者是给「玩家手摇」用的独立平滑角度，我们恒速旋转走标准动能角更一致，
 * 也省掉独立角度的追赶状态。</p>
 */
public class CreateCrankRenderer extends KineticBlockEntityRenderer<CreateCrankBlockEntity> {

    public CreateCrankRenderer(
            net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    protected void renderSafe(CreateCrankBlockEntity be, float partialTicks, PoseStack ms,
            MultiBufferSource buffer, int light, int overlay) {
        BlockState state = be.getBlockState();
        Direction facing = state.getValue(CreateCrankBlock.FACING);

        // 1) 轴：等价于 KineticBlockEntityRenderer#renderSafe 里 Flywheel 早退之后的代码。
        //    ★ 不能调 super.renderSafe(...) —— 它在 supportsVisualization 为真时直接 return，
        //      装了 Flywheel 的实例上那等于「什么都不画」（这正是本方块隐形的一半原因）。
        BlockState rendered = getRenderedBlockState(be);
        SuperByteBuffer shaft = getRotatedModel(be, rendered);
        renderRotatingBuffer(be, shaft, ms,
                buffer.getBuffer(getRenderType(be, rendered)), light);

        // 2) 手柄：partial model 摆到朝向的反面（手柄朝外伸）。
        //    ★ 这里不再有 supportsVisualization 早退 —— 我们没有 Flywheel 可视化器，
        //      早退会让手柄也消失（隐形的另一半原因）。
        SuperByteBuffer handle = CachedBuffers.partialFacing(
                AllPartialModels.HAND_CRANK_HANDLE, state, facing.getOpposite());

        // 3) 标准动能旋转
        kineticRotationTransform(handle, be, facing.getAxis(),
                getAngleForBe(be, be.getBlockPos(), facing.getAxis()), light)
                .renderInto(ms, buffer.getBuffer(RenderType.solid()));
    }
}
