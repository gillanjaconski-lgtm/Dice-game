package com.besson.dice_game.adv;

import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import com.besson.dice_game.DiceGameMod;

/**
 * 原版进度（成就）发放工具。
 *
 * <p>进度定义在 {@code src/main/resources/data/dice_game/advancement/*.json}，
 * 其中「代码触发」的那些用 {@code minecraft:impossible} 作为条件，
 * 由这里按 {@code (进度路径, 条件名)} 授予。</p>
 *
 * <p>找不到进度或条件时静默跳过：写错路径只会让成就领不到，不会把游戏流程带崩。</p>
 */
public final class Achievements {

    private Achievements() {
    }

    /** @param path 进度文件名（不含 .json，如 "first_duel"） @param criterion 条件名 */
    public static void award(ServerPlayer player, String path, String criterion) {
        if (player == null || criterion == null) {
            return;
        }
        MinecraftServer server = player.server;
        if (server == null) {
            return;
        }
        try {
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, path);
            AdvancementHolder holder = server.getAdvancements().get(id);
            if (holder == null) {
                return;
            }
            player.getAdvancements().award(holder, criterion);
        } catch (Exception e) {
            DiceGameMod.LOGGER.warn("[成就] 授予 {} 失败：{}", path, e.toString());
        }
    }
}
