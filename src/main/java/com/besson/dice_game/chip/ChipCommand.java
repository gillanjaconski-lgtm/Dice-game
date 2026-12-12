package com.besson.dice_game.chip;

import java.util.Collection;

import com.besson.dice_game.DiceGameMod;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * 筹码槽点数管理指令（OP 2 级）：
 * {@code /dicechips}、{@code /dicechips set [targets] <n>}、{@code /dicechips add [targets] <n>}。
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class ChipCommand {

    /** 单次指令允许设置的筹码槽点数上限（防极大参数导致 int 回绕）。 */
    private static final int MAX_CMD_POINTS = 100_000;

    private ChipCommand() {
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("dicechips")
                .requires(src -> src.hasPermission(2))
                .executes(ctx -> querySelf(ctx.getSource()))
                .then(Commands.literal("add")
                        .then(Commands.argument("n", IntegerArgumentType.integer(-MAX_CMD_POINTS, MAX_CMD_POINTS))
                                .executes(ctx -> addSelf(ctx.getSource(),
                                        IntegerArgumentType.getInteger(ctx, "n"))))
                        .then(Commands.argument("targets", EntityArgument.players())
                                .then(Commands.argument("n", IntegerArgumentType.integer(-MAX_CMD_POINTS, MAX_CMD_POINTS))
                                        .executes(ctx -> addTargets(ctx.getSource(),
                                                EntityArgument.getPlayers(ctx, "targets"),
                                                IntegerArgumentType.getInteger(ctx, "n"))))))
                .then(Commands.literal("set")
                        .then(Commands.argument("n", IntegerArgumentType.integer(0, MAX_CMD_POINTS))
                                .executes(ctx -> setSelf(ctx.getSource(),
                                        IntegerArgumentType.getInteger(ctx, "n"))))
                        .then(Commands.argument("targets", EntityArgument.players())
                                .then(Commands.argument("n", IntegerArgumentType.integer(0, MAX_CMD_POINTS))
                                        .executes(ctx -> setTargets(ctx.getSource(),
                                                EntityArgument.getPlayers(ctx, "targets"),
                                                IntegerArgumentType.getInteger(ctx, "n")))))));
    }

    private static int querySelf(CommandSourceStack src) throws CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        int total = ChipLoadout.pointsTotal(p);
        int used = ChipLoadout.pointsUsed(p);
        int free = ChipLoadout.pointsFree(p);
        src.sendSuccess(() -> Component.literal(
                "筹码槽点数: 总计 " + total + " / 已用 " + used + " / 剩余 " + free), false);
        return 1;
    }

    private static int addSelf(CommandSourceStack src, int n) throws CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        ChipLoadout.addBonus(p, n);
        int total = ChipLoadout.pointsTotal(p);
        int used = ChipLoadout.pointsUsed(p);
        int free = ChipLoadout.pointsFree(p);
        src.sendSuccess(() -> Component.literal(
                "筹码槽点数已调整 " + formatDelta(n) + "（总计 " + total + " / 已用 " + used + " / 剩余 " + free + "）"), false);
        return 1;
    }

    private static int addTargets(CommandSourceStack src, Collection<ServerPlayer> targets, int n) {
        for (ServerPlayer p : targets) {
            ChipLoadout.addBonus(p, n);
        }
        if (targets.size() == 1) {
            ServerPlayer single = targets.iterator().next();
            int total = ChipLoadout.pointsTotal(single);
            int used = ChipLoadout.pointsUsed(single);
            int free = ChipLoadout.pointsFree(single);
            src.sendSuccess(() -> Component.literal(
                    "已为 " + single.getName().getString() + " 调整筹码槽点数 " + formatDelta(n)
                            + "（总计 " + total + " / 已用 " + used + " / 剩余 " + free + "）"), true);
        } else {
            src.sendSuccess(() -> Component.literal(
                    "已为 " + targets.size() + " 名玩家调整筹码槽点数 " + formatDelta(n)), true);
        }
        return targets.size();
    }

    private static int setSelf(CommandSourceStack src, int n) throws CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        ChipLoadout.setPointsTotal(p, n);
        int total = ChipLoadout.pointsTotal(p);
        int used = ChipLoadout.pointsUsed(p);
        int free = ChipLoadout.pointsFree(p);
        src.sendSuccess(() -> Component.literal(
                "筹码槽点数已设为 " + total + "（已用 " + used + " / 剩余 " + free + "）"), false);
        return 1;
    }

    private static int setTargets(CommandSourceStack src, Collection<ServerPlayer> targets, int n) {
        for (ServerPlayer p : targets) {
            ChipLoadout.setPointsTotal(p, n);
        }
        if (targets.size() == 1) {
            ServerPlayer single = targets.iterator().next();
            int total = ChipLoadout.pointsTotal(single);
            int used = ChipLoadout.pointsUsed(single);
            int free = ChipLoadout.pointsFree(single);
            src.sendSuccess(() -> Component.literal(
                    "已将 " + single.getName().getString() + " 的筹码槽点数设为 " + total
                            + "（已用 " + used + " / 剩余 " + free + "）"), true);
        } else {
            src.sendSuccess(() -> Component.literal(
                    "已将 " + targets.size() + " 名玩家的筹码槽点数设为 " + Math.max(0, n)), true);
        }
        return targets.size();
    }

    private static String formatDelta(int n) {
        return n >= 0 ? "+" + n : Integer.toString(n);
    }
}
