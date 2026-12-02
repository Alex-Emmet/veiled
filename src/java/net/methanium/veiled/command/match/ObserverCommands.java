package net.methanium.veiled.command.match;

import net.methanium.veiled.command.*;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.audience.ObserverMode;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

public final class ObserverCommands {
    private ObserverCommands() {}

    public static void register(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("observe").requires(CommandAccess::player)
            .executes(context -> CommandRunner.run(context, "Observe match", () -> {
                ServerRuntime.get(context.getSource().getServer()).observerLifecycle().observe(
                    context.getSource().getPlayerOrException(), ObserverMode.NORMAL);
                CommandOutput.sendTranslated(context.getSource(), "command.veiled.observe.joined");
            }))
            .then(Commands.literal("admin").requires(CommandAccess::administratorPlayer)
                .executes(context -> CommandRunner.run(context, "Observe as administrator", () -> {
                    ServerRuntime.get(context.getSource().getServer()).observerLifecycle().observe(
                        context.getSource().getPlayerOrException(), ObserverMode.ADMIN);
                    CommandOutput.sendTranslated(context.getSource(), "command.veiled.observe.admin");
                })))
            .then(Commands.literal("leave")
                .executes(context -> CommandRunner.run(context, "Leave observation", () -> {
                    var manager = ServerRuntime.get(context.getSource().getServer());
                    var player = context.getSource().getPlayerOrException();
                    manager.declineAutomaticObservation(player);
                    manager.observerLifecycle().leave(player);
                    CommandOutput.sendTranslated(context.getSource(), "command.veiled.observe.left");
                }))));
    }
}
