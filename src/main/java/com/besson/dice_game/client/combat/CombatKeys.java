package com.besson.dice_game.client.combat;

import org.lwjgl.glfw.GLFW;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.client.KeyMapping;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import com.mojang.blaze3d.platform.InputConstants;

@SuppressWarnings("removal")
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class CombatKeys {

    public static final String CATEGORY = "key.categories.dice_game";

    public static final KeyMapping ENTER = new KeyMapping(
            "key.dice_game.enter_arena", InputConstants.Type.MOUSE, GLFW.GLFW_MOUSE_BUTTON_RIGHT, CATEGORY);
    public static final KeyMapping SPARE = new KeyMapping(
            "key.dice_game.spare_target", InputConstants.Type.MOUSE, 4, CATEGORY);
    /** 选择器（小键盘 6：打开「能力配置」界面并直接定位到「选择器」栏） */
    public static final KeyMapping TARGET_SETTINGS = new KeyMapping(
            "key.dice_game.target_settings", InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_KP_6, CATEGORY);

    /** 筹码装配（G） */
    public static final KeyMapping CHIP_ASSEMBLY = new KeyMapping(
            "key.dice_game.chip_assembly", InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_G, CATEGORY);

    /** 主动技能（T，§135） */
    public static final KeyMapping ROLE_SKILL = new KeyMapping(
            "key.dice_game.role_skill", InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_T, CATEGORY);

    /**
     * 副技能·暗影猎手（role_09，默认 T）。
     *
     * <p>分角色副技能键：不同角色的副技能各有一个独立 KeyMapping，玩家可以在按键设置里
     * 分别绑到不同物理键。默认都取 T，与主动技能同键。
     * <b>两个键发的是同一个 {@code RoleSkillPayload.subReq()} 包</b>——服务端
     * {@code RoleSkills.useSub} 会按玩家当前装备的那张卡派发对应角色的 {@code onSub}，
     * 所以同一个包对这两个角色都正确；分键的意义仅在于「物理键可各自改绑」。</p>
     */
    public static final KeyMapping SUB_SHADOW_HUNTER = new KeyMapping(
            "key.dice_game.sub_shadow_hunter", InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_T, CATEGORY);

    /**
     * 副技能·青春少女（role_17 摩托，默认 T）。机制同上：与 {@link #SUB_SHADOW_HUNTER}
     * 同发 {@code subReq}，区别仅在 KeyMapping 绑定。
     */
    public static final KeyMapping SUB_YOUTH_GIRL = new KeyMapping(
            "key.dice_game.sub_youth_girl", InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_T, CATEGORY);

    private CombatKeys() {
    }

    /** 判断键盘按下是否命中指定 KeyMapping（尊重改绑、扫描码、组合修饰键与未绑定状态）。 */
    public static boolean matchesKey(KeyMapping mapping, int keyCode, int scanCode) {
        return !mapping.isUnbound()
                && mapping.matches(keyCode, scanCode)
                && mapping.getKeyModifier().isActive(null);
    }

    /** 判断鼠标按键按下是否命中指定 KeyMapping（尊重改绑、组合修饰键与未绑定状态）。 */
    public static boolean matchesMouse(KeyMapping mapping, int button) {
        return !mapping.isUnbound()
                && mapping.matchesMouse(button)
                && mapping.getKeyModifier().isActive(null);
    }

    @SubscribeEvent
    public static void register(RegisterKeyMappingsEvent event) {
        event.register(ENTER);
        event.register(SPARE);
        event.register(TARGET_SETTINGS);
        event.register(CHIP_ASSEMBLY);
        event.register(ROLE_SKILL);
        event.register(SUB_SHADOW_HUNTER);
        event.register(SUB_YOUTH_GIRL);
    }
}
