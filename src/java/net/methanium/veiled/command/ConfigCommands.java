package net.methanium.veiled.command;

import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

final class ConfigCommands {
    private ConfigCommands() {}

    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        var config = Commands.literal("config").requires(CommandAccess::administrator);
        config.then(Commands.literal("reload").requires(CommandAccess::canConfigureWaiting).executes(context -> CommandRunner.run(context, "Reload configuration", () -> {
            ServerRuntime.get(context.getSource().getServer()).reloadConfig();
            CommandOutput.send(context.getSource(), Component.translatable("command.veiled.config.reloaded"));
        })));
        config.then(Commands.literal("save").requires(CommandAccess::canConfigureWaiting).executes(context -> CommandRunner.run(context, "Save configuration", () ->
            ServerRuntime.get(context.getSource().getServer()).saveConfig())));
        root.then(config);
    }
}
