package net.methanium.veiled.command.diagnostics;

import net.methanium.veiled.command.*;

import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;

public final class AcousticDebugCommands {
    private AcousticDebugCommands() {}
    public static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        var debug = Commands.literal("debug").requires(CommandAccess::administrator);
        debug.then(Commands.literal("acoustic")
                .then(Commands.argument("player-a", EntityArgument.player())
                    .then(Commands.argument("player-b", EntityArgument.player()).executes(context -> CommandRunner.run(context,
                        "Inspect acoustic distance", () -> CommandOutput.send(context.getSource(),
                            CommandManagers.require(context.getSource()).editorAcoustics().acousticDistanceDiagnostics(
                                EntityArgument.getPlayer(context, "player-a"), EntityArgument.getPlayer(context, "player-b"))))))));
        debug.then(Commands.literal("voice").executes(context -> CommandRunner.run(context,
            "Inspect voice routing", () -> CommandOutput.send(context.getSource(),
                CommandManagers.require(context.getSource()).editorAcoustics().voiceRoutingDiagnostics()))));
        root.then(debug);
    }
}
