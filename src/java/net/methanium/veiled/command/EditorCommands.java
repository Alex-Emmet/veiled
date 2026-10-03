package net.methanium.veiled.command;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

final class EditorCommands {
    private EditorCommands() {}

    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        var editor = Commands.literal("editor").requires(CommandAccess::administratorPlayer);
        editor.then(Commands.literal("inspect-acoustic").executes(context -> CommandRunner.run(context,
            "Inspect acoustic room", () -> CommandManagers.require(context.getSource())
                .inspectEditorAcoustics(context.getSource().getPlayerOrException()).whenCompleteAsync((lines, failure) -> {
                    while (failure instanceof java.util.concurrent.CompletionException && failure.getCause() != null) failure = failure.getCause();
                    Throwable cause = failure;
                    CommandRunner.run(context, "Inspect acoustic room", () -> {
                        if (cause != null) {
                            if (cause instanceof RuntimeException exception) throw exception;
                            throw new RuntimeException(cause);
                        }
                        CommandOutput.send(context.getSource(), lines);
                    });
                }, context.getSource().getServer()))));
        var legacy = MapEditCommands.tree().build();
        legacy.getChildren().stream()
            .filter(child -> !child.getName().equals("id") && !child.getName().equals("edit"))
            .forEach(editor::then);
        root.then(editor);
    }
}
