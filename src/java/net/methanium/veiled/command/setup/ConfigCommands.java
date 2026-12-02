package net.methanium.veiled.command.setup;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.command.CommandAccess;
import net.methanium.veiled.command.CommandOutput;
import net.methanium.veiled.command.CommandRunner;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

public final class ConfigCommands {
    private ConfigCommands() {}

    public static void register(LiteralArgumentBuilder<CommandSourceStack> root) {
        var config = Commands.literal("config").requires(CommandAccess::administrator);
        config.then(Commands.literal("reload").requires(CommandAccess::canConfigureWaiting)
            .executes(context -> CommandRunner.run(context, "Reload configuration", () ->
                report(context, "Reload configuration", "command.veiled.config.reloaded",
                    ServerRuntime.get(context.getSource().getServer()).configuration().reloadConfig()))));
        config.then(Commands.literal("save").requires(CommandAccess::canConfigureWaiting)
            .executes(context -> CommandRunner.run(context, "Save configuration", () ->
                report(context, "Save configuration", "command.veiled.config.saved",
                    ServerRuntime.get(context.getSource().getServer()).configuration().saveConfig()))));
        config.then(Commands.literal("reconcile").requires(CommandAccess::canConfigureWaiting)
            .executes(context -> CommandRunner.run(context, "Reconcile configuration", () ->
                report(context, "Reconcile configuration", "command.veiled.config.reconciled",
                    ServerRuntime.get(context.getSource().getServer()).configuration().reconcileConfig()))));
        root.then(config);
    }

    private static void report(CommandContext<CommandSourceStack> context, String operation, String success,
            CompletableFuture<Void> completion) {
        var source = context.getSource();
        completion.whenComplete((ignored, failure) -> {
            if (failure == null) CommandOutput.send(source, Component.translatable(success));
            else CommandRunner.reportFailure(source, operation, failure);
        });
    }
}
