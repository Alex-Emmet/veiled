package net.methanium.veiled.command;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

final class EditorCommands {
    private EditorCommands() {}

    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        var editor = Commands.literal("editor").requires(CommandAccess::administratorPlayer);
        editor.then(Commands.literal("inspect-acoustic").executes(context -> CommandRunner.run(context,
            "Inspect acoustic room", () -> CommandOutput.send(context.getSource(), CommandManagers.require(context.getSource())
                .inspectEditorAcoustics(context.getSource().getPlayerOrException())))));
        var legacy = MapEditCommands.tree().build();
        legacy.getChildren().stream()
            .filter(child -> !child.getName().equals("id") && !child.getName().equals("edit"))
            .forEach(editor::then);
        root.then(editor);
    }
}
