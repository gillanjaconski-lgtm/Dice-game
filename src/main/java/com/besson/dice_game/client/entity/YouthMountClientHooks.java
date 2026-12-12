package com.besson.dice_game.client.entity;

import com.besson.dice_game.entity.YouthMountEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;

/**
 * 青春少女坐骑的客户端钩子：将所有 {@code net.minecraft.client.*} 引用与
 * {@link YouthMountEntity} 彻底隔离，防止专用服务器加载实体类时触发 {@code NoClassDefFoundError}。
 */
public final class YouthMountClientHooks {

    private YouthMountClientHooks() {
    }

    /**
     * 若当前本地玩家正驾驶 {@code mount}，读取本 tick 的移动与跳跃输入并驱动坐骑客户端权威物理。
     */
    public static void tickLocalDriver(YouthMountEntity mount) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || player.getVehicle() != mount) {
            return;
        }
        Input input = player.input;
        float forward = 0.0F;
        float strafe = 0.0F;
        boolean spaceHeldNow = false;
        // 打开聊天框/背包/暂停菜单等任意界面时忽略骑乘移动与跳跃按键，防聊天按空格触发摩托跳跃。
        if (mc.screen == null) {
            if (input != null) {
                forward = (input.up ? 1.0F : 0.0F) - (input.down ? 1.0F : 0.0F);
                strafe = (input.left ? 1.0F : 0.0F) - (input.right ? 1.0F : 0.0F);
            }
            spaceHeldNow = mc.options.keyJump.isDown();
        }
        mount.applyClientDriverPhysics(player, forward, strafe, spaceHeldNow);
    }

    /** 当前本地玩家是否正驾驶 {@code mount}。 */
    public static boolean isLocalDriver(YouthMountEntity mount) {
        LocalPlayer player = Minecraft.getInstance().player;
        return player != null && player.getVehicle() == mount;
    }
}
