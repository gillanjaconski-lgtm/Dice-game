package com.besson.dice_game.compat.create;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.compat.ModIds;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/**
 * 永动曲柄的客户端渲染器注册。
 *
 * <h2>类加载安全（关键）</h2>
 * <p>{@code @EventBusSubscriber} 会让本类在客户端<b>无条件加载</b>。而未装 Create 时，
 * 任何对 {@code CreateCrankRenderer}（它 import 了 {@code com.simibubi.*}）的
 * <b>符号引用</b>都可能在字节码校验阶段触发类加载，抛
 * {@code NoClassDefFoundError}。</p>
 *
 * <p>所以真正的注册代码放在嵌套静态类 {@link Hooks} 里：JVM 只在
 * <b>首次主动使用</b> {@code Hooks} 时才加载并校验它。外层方法先做
 * 「装了 Create 吗」的门控，通过后才触碰 {@code Hooks}，
 * 于是未装 Create 时 {@code Hooks} 永远不会被加载。</p>
 *
 * <p>这是 Java 里做「可选依赖隔离」的标准手法，比反射干净，也比把整个类标成
 * 条件加载可靠。</p>
 */
@SuppressWarnings("removal")
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class CreateCrankClient {

    private CreateCrankClient() {
    }

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        // 门控：未装 Create 时绝不触碰 Hooks（它的校验会解析 Create 类型）
        if (!ModIds.isLoaded(ModIds.CREATE)) {
            return;
        }
        Hooks.register(event);
    }

    /**
     * 真正持有 Create 类型引用的嵌套类。
     *
     * <p>只在 {@link #registerRenderers} 的门控通过后被加载。</p>
     */
    private static final class Hooks {

        private Hooks() {
        }

        static void register(EntityRenderersEvent.RegisterRenderers event) {
            if (CreateDispatch.CRANK_BE == null) {
                return;
            }
            event.registerBlockEntityRenderer(CreateDispatch.CRANK_BE.get(),
                    CreateCrankRenderer::new);
        }
    }
}
