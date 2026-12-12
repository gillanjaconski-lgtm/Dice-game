package com.besson.dice_game.client.chip;

import net.minecraft.client.Minecraft;

/** 客户端打开筹码界面（只在 CLIENT 分发下被调用）。 */
public final class ChipScreens {

    private ChipScreens() {
    }

    public static void open() {
        open(false);
    }

    /** @param roleMode true = 直接进角色属性页（右键技能卡时用） */
    public static void open(boolean roleMode) {
        openRole(roleMode, 0);
    }

    /** 打开角色属性页，{@code pending} = 右键的那张卡编号（0 = 无） */
    public static void openRole(boolean roleMode, int pending) {
        openRole(roleMode, pending, 1, 0);
    }

    /**
     * 打开角色属性页。
     *
     * @param pending   右键的那张卡编号（0 = 无）
     * @param level     该卡当前等级（§140：没装备时也要能显示/升级）
     * @param potential 该卡是否已潜能突破（0/1）
     */
    public static void openRole(boolean roleMode, int pending, int level, int potential) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen == null) {
            ChipAssemblyScreen.enterRoleMode = roleMode;
            ChipAssemblyScreen.pendingEquip = pending;
            ChipAssemblyScreen.pendingLevel = level;
            ChipAssemblyScreen.pendingPotential = potential;
            mc.setScreen(new ChipAssemblyScreen());
        } else if (mc.screen instanceof ChipAssemblyScreen chip) {
            chip.setPending(pending, level, potential);
        }
    }

    /**
     * 小键盘 6：打开「能力配置」界面并直接定位到「选择器」栏（原独立的选择器设置界面已并入这里）。
     *
     * <p>界面立刻在客户端打开（不等服务端回包），同时按 C 键那条路向服务端要一次最新筹码状态；
     * 回包只会刷新数据（{@code ChipScreens.open} 走到 {@code setPending(0, ...)}），不会改变当前所在栏。</p>
     */
    public static void openSelector() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null) {
            return;
        }
        ChipAssemblyScreen.enterSelectorMode = true;
        ChipAssemblyScreen.selectorOpenedAt = System.currentTimeMillis();
        mc.setScreen(new ChipAssemblyScreen());
        if (mc.player != null) {
            net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                    com.besson.dice_game.net.ChipOpenPayload.INSTANCE);
        }
    }
}
