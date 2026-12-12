package com.besson.dice_game.data;

import java.util.Collection;

import com.besson.dice_game.DiceGameMod;
import com.mojang.brigadier.arguments.IntegerArgumentType;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * 金币管理指令（OP 2 级）：
 * {@code /dicecoins}、{@code /dicecoins set [targets] <n>}、{@code /dicecoins add [targets] <n>}。
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class CoinCommand {

    private CoinCommand() {
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("dicecoins")
                .requires(src -> src.hasPermission(2))
                .executes(ctx -> {
                    int v = Coins.get(ctx.getSource().getPlayerOrException());
                    ctx.getSource().sendSuccess(() -> Component.literal("金币: " + v), false);
                    return 1;
                })
                .then(Commands.literal("add")
                        .then(Commands.argument("n", IntegerArgumentType.integer())
                                .executes(ctx -> addSelf(ctx.getSource(),
                                        IntegerArgumentType.getInteger(ctx, "n"))))
                        .then(Commands.argument("targets", EntityArgument.players())
                                .then(Commands.argument("n", IntegerArgumentType.integer())
                                        .executes(ctx -> addTargets(ctx.getSource(),
                                                EntityArgument.getPlayers(ctx, "targets"),
                                                IntegerArgumentType.getInteger(ctx, "n"))))))
                .then(Commands.literal("set")
                        .then(Commands.argument("n", IntegerArgumentType.integer(Coins.MIN))
                                .executes(ctx -> setSelf(ctx.getSource(),
                                        IntegerArgumentType.getInteger(ctx, "n"))))
                        .then(Commands.argument("targets", EntityArgument.players())
                                .then(Commands.argument("n", IntegerArgumentType.integer(Coins.MIN))
                                        .executes(ctx -> setTargets(ctx.getSource(),
                                                EntityArgument.getPlayers(ctx, "targets"),
                                                IntegerArgumentType.getInteger(ctx, "n")))))));
    }

    private static int addSelf(CommandSourceStack src, int n) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        Coins.add(p, n);
        int v = Coins.get(p);
        src.sendSuccess(() -> Component.literal("金币: " + v), false);
        return 1;
    }

    private static int addTargets(CommandSourceStack src, Collection<ServerPlayer> targets, int n) {
        for (ServerPlayer p : targets) {
            Coins.add(p, n);
        }
        if (targets.size() == 1) {
            ServerPlayer single = targets.iterator().next();
            int v = Coins.get(single);
            src.sendSuccess(() -> Component.literal(
                    "已为 " + single.getName().getString() + " 调整金币 " + formatDelta(n) + "（当前: " + v + "）"), true);
        } else {
            src.sendSuccess(() -> Component.literal(
                    "已为 " + targets.size() + " 名玩家调整金币 " + formatDelta(n)), true);
        }
        return targets.size();
    }

    private static int setSelf(CommandSourceStack src, int n) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        Coins.set(p, n);
        int v = Coins.get(p);
        src.sendSuccess(() -> Component.literal("金币: " + v), false);
        return 1;
    }

    private static int setTargets(CommandSourceStack src, Collection<ServerPlayer> targets, int n) {
        for (ServerPlayer p : targets) {
            Coins.set(p, n);
        }
        if (targets.size() == 1) {
            ServerPlayer single = targets.iterator().next();
            int v = Coins.get(single);
            src.sendSuccess(() -> Component.literal(
                    "已将 " + single.getName().getString() + " 的金币设为 " + v), true);
        } else {
            src.sendSuccess(() -> Component.literal(
                    "已将 " + targets.size() + " 名玩家的金币设为 " + n), true);
        }
        return targets.size();
    }

    private static String formatDelta(int n) {
        return n >= 0 ? "+" + n : Integer.toString(n);
    }
}
