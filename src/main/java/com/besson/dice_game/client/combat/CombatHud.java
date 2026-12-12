package com.besson.dice_game.client.combat;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.net.CombatEngagePayload;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.TridentItem;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** 「进入星斗场」HUD：准星下方左右两个红/蓝黑色描边像素十字指示器（材质绘制）。 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID, value = Dist.CLIENT)
public final class CombatHud {

    private CombatHud() {
    }

    /** 当前是否符合显示条件 */
    public static boolean active() {
        return active(combatTarget());
    }

    /**
     * 已经拿到准星目标时的重载。
     *
     * <p>渲染每帧都要判一次显示条件：走无参版本会连着算两遍 {@link #combatTarget()}，
     * 这里让调用方把目标传进来，一帧只算一次。</p>
     */
    public static boolean active(LivingEntity target) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null || target == null) {
            return false;
        }
        if (mc.player.getAttackStrengthScale(0.0F) < 1.0F) {
            return false;
        }
        return isWeapon(mc.player.getMainHandItem());
    }

    public static LivingEntity combatTarget() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.crosshairPickEntity instanceof LivingEntity living
                && living != mc.player
                && living.isAlive()
                // 与服务端同一份判定：敌对生物 / 标签登记的自定义生物 / 玩家
                && com.besson.dice_game.combat.ArenaTargets.isValidTarget(living)) {
            return living;
        }
        return null;
    }

    private static boolean isWeapon(ItemStack stack) {
        return com.besson.dice_game.combat.WeaponCategory.isArenaEngageWeapon(stack);
    }

    /** 服务端交战距离：6 格（`CombatServerHandler` 用 36.0 平方距离） */
    private static final double ENGAGE_RANGE_SQR = 36.0D;

    /**
     * 灰态：超出交战距离、冷却中、目标/自己在决斗中、PvP 规则不允许、
     * <b>模组联动排除（车万女仆）</b>。
     *
     * <p>距离在客户端直接算（服务端判定用的也是这个数）；其余几项读服务端同步来的状态。
     * 女仆项同时看两处：服务端回包里的 {@code ineligible}（权威）
     * 与本地 {@link com.besson.dice_game.combat.ArenaTargets#isEngageBlocked}（即时）——
     * 后者让 HUD 在服务端回包到达之前就已经是灰的，不会「先亮一下再变灰」。</p>
     */
    private static boolean cooling(LivingEntity target) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.distanceToSqr(target) > ENGAGE_RANGE_SQR) {
            return true;
        }
        if (com.besson.dice_game.combat.ArenaTargets.isEngageBlocked(target)
                || ArenaClientState.ineligible(target.getId())) {
            return true;   // 车万女仆：正常交战永久灰态
        }
        return ArenaClientState.blocked(target.getId());
    }

    @SubscribeEvent
    public static void onRender(RenderGuiEvent.Post event) {
        LivingEntity target = combatTarget();
        if (!active(target)) {
            // ★ 2026-11-22：没有可交战目标时清掉状态缓存，避免实体 id 复用后读到上一只的旧状态
            ArenaClientState.clearAll();
            return;
        }
        GuiGraphics g = event.getGuiGraphics();
        Minecraft mc = Minecraft.getInstance();
        int cx = mc.getWindow().getGuiScaledWidth() / 2;
        int cy = mc.getWindow().getGuiScaledHeight() / 2;

        int dx = com.besson.dice_game.Config.i(com.besson.dice_game.Config.COMBAT_HUD_DX, 14);
        int dy = com.besson.dice_game.Config.i(com.besson.dice_game.Config.COMBAT_HUD_DY, 18);
        int size = com.besson.dice_game.Config.i(com.besson.dice_game.Config.COMBAT_HUD_SIZE, 7);

        boolean gray = cooling(target);
        ResourceLocation blueTex = gray ? TEX_CROSS_GRAY : TEX_CROSS_BLUE;
        ResourceLocation redTex = gray ? TEX_CROSS_GRAY : TEX_CROSS_RED;

        int drawSize = Math.max(7, size);
        g.blit(blueTex, cx - dx - drawSize / 2, cy + dy, 0, 0, drawSize, drawSize, drawSize, drawSize);
        g.blit(redTex, cx + dx - drawSize / 2, cy + dy, 0, 0, drawSize, drawSize, drawSize, drawSize);

        // 灰态原因不再显示字幕（用户 m16223 要求），只保留指示器本身；
        // 状态仍然按需向服务端问一次，保证灰/亮与服务端判定一致。
        int targetId = target.getId();
        if (ArenaClientState.shouldRequest(targetId) && mc.getConnection() != null) {
            PacketDistributor.sendToServer(
                    new com.besson.dice_game.net.ArenaStateRequestPayload(targetId));
        }
    }

    /** 黑色描边像素十字材质（7x7，红/蓝/灰三套） */
    private static final ResourceLocation TEX_CROSS_BLUE =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "textures/gui/combat_cross_blue.png");
    private static final ResourceLocation TEX_CROSS_RED =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "textures/gui/combat_cross_red.png");
    private static final ResourceLocation TEX_CROSS_GRAY =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "textures/gui/combat_cross_gray.png");

    // ------------------------------------------------------------------
    // 输入
    // ------------------------------------------------------------------

    @SubscribeEvent
    public static void onMouse(InputEvent.MouseButton.Pre event) {
        if (!active() || event.getAction() != 1) {
            return;
        }
        LivingEntity target = combatTarget();
        if (target == null) {
            return;
        }
        if (event.getButton() == org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            event.setCanceled(true);          // 阻止原版右键交互
            engage(target, true);
        }
    }

    /**
     * 按键事件：小键盘 6 打开「能力配置」界面的「选择器」栏、备用键打「备用目标」。
     *
     * <p>以前是每客户端 tick 轮询两个 {@code KeyMapping.consumeClick()}，现在改成事件——
     * 只有真的按下才进这段代码，空闲帧零开销。</p>
     */
    @SubscribeEvent
    public static void onKey(InputEvent.Key event) {
        if (event.getAction() != org.lwjgl.glfw.GLFW.GLFW_PRESS) {
            return;
        }
        if (matches(CombatKeys.TARGET_SETTINGS, com.mojang.blaze3d.platform.InputConstants.Type.KEYSYM,
                event.getKey())) {
            if (Minecraft.getInstance().screen == null) {
                com.besson.dice_game.client.chip.ChipScreens.openSelector();
            }
        } else if (CombatKeys.matchesKey(CombatKeys.CHIP_ASSEMBLY, event.getKey(), event.getScanCode())) {
            if (Minecraft.getInstance().screen == null && Minecraft.getInstance().player != null) {
                net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                        com.besson.dice_game.net.ChipOpenPayload.INSTANCE);
            }
        } else if (matches(CombatKeys.ROLE_SKILL, com.mojang.blaze3d.platform.InputConstants.Type.KEYSYM,
                event.getKey())) {
            // §165/§167：选择器开着时，技能键已经是「确认」，这一下不能再发技能包
            net.minecraft.client.Minecraft mc0 = Minecraft.getInstance();
            if (com.besson.dice_game.client.target.GazeMode.active()
                    || mc0.screen instanceof com.besson.dice_game.client.target.TargetScreen
                    || mc0.screen instanceof com.besson.dice_game.client.target.TilePickScreen) {
                return;
            }
            if (Minecraft.getInstance().screen == null && Minecraft.getInstance().player != null) {
                net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                        com.besson.dice_game.net.RoleSkillPayload.activeReq());
            }
        } else if (matches(CombatKeys.SUB_SHADOW_HUNTER, com.mojang.blaze3d.platform.InputConstants.Type.KEYSYM,
                event.getKey())) {
            // 副技能·暗影猎手独立键：与主动同口径，选择器开着 / 有屏幕时均不发包
            sendSub();
        } else if (matches(CombatKeys.SUB_YOUTH_GIRL, com.mojang.blaze3d.platform.InputConstants.Type.KEYSYM,
                event.getKey())) {
            // 副技能·青春少女独立键：同发 subReq（服务端按当前装备卡派发对应 onSub）
            sendSub();
        } else if (matches(CombatKeys.SPARE, com.mojang.blaze3d.platform.InputConstants.Type.KEYSYM,
                event.getKey())) {
            spare();
        }
    }

    /** 同一个映射被绑到鼠标键时走这条 */
    @SubscribeEvent
    public static void onMouseButton(InputEvent.MouseButton.Pre event) {
        if (event.getAction() != org.lwjgl.glfw.GLFW.GLFW_PRESS) {
            return;
        }
        if (matches(CombatKeys.TARGET_SETTINGS, com.mojang.blaze3d.platform.InputConstants.Type.MOUSE,
                event.getButton())) {
            if (Minecraft.getInstance().screen == null) {
                com.besson.dice_game.client.chip.ChipScreens.openSelector();
            }
        } else if (CombatKeys.matchesMouse(CombatKeys.CHIP_ASSEMBLY, event.getButton())) {
            if (Minecraft.getInstance().screen == null && Minecraft.getInstance().player != null) {
                net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                        com.besson.dice_game.net.ChipOpenPayload.INSTANCE);
            }
        } else if (matches(CombatKeys.SPARE, com.mojang.blaze3d.platform.InputConstants.Type.MOUSE,
                event.getButton())) {
            spare();
        }
    }

    /** 副技能发包（两个分角色键共用）：选择器开着 / 有屏幕时不发。 */
    private static void sendSub() {
        net.minecraft.client.Minecraft mcSub = Minecraft.getInstance();
        if (com.besson.dice_game.client.target.GazeMode.active()
                || mcSub.screen instanceof com.besson.dice_game.client.target.TargetScreen
                || mcSub.screen instanceof com.besson.dice_game.client.target.TilePickScreen) {
            return;
        }
        if (mcSub.screen == null && mcSub.player != null) {
            net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                    com.besson.dice_game.net.RoleSkillPayload.subReq());
        }
    }

    private static boolean matches(net.minecraft.client.KeyMapping mapping,
            com.mojang.blaze3d.platform.InputConstants.Type type, int code) {
        return mapping.getKey().getType() == type && mapping.getKey().getValue() == code;
    }

    private static void spare() {
        if (!active()) {
            return;
        }
        LivingEntity target = combatTarget();
        if (target != null) {
            engage(target, false);
        }
    }

    private static void engage(LivingEntity target, boolean enter) {
        // ★ 2026-12-04 模组联动：车万女仆不能通过 HUD 发起（「进入」与「放过」都不行）。
        //   放这里是因为两条路都汇到本方法；服务端 CombatServerHandler 还有一层同样的兜底，
        //   手改包 / 第三方客户端也过不去。
        if (com.besson.dice_game.combat.ArenaTargets.isEngageBlocked(target)) {
            return;
        }
        // 状态由服务端同步：超距 / 冷却中 / 已在决斗中 / PvP 不允许都不发请求
        if (cooling(target) || !ArenaClientState.canEngage(target.getId())) {
            return;
        }
        com.besson.dice_game.net.ClientNet.send(new CombatEngagePayload(target.getId(), enter));
    }
}
