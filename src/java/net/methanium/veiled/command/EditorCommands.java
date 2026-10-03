package net.methanium.veiled.command;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

final class EditorCommands {
    private EditorCommands() {}

    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(tree());
    }

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> tree() {
        var editor = Commands.literal("editor").requires(CommandAccess::administratorPlayer);
        editor.then(Commands.literal("show-room").executes(context -> CommandRunner.run(context, "Show room", () -> {
            var source = context.getSource();
            CommandManagers.require(source).showEditorRoom(source.getPlayerOrException())
                .whenCompleteAsync((ignored, failure) -> reportFailure(source, failure), source.getServer());
        })));
        editor.then(Commands.literal("fit-vertical-bounds").executes(context -> CommandRunner.run(context, "Fit vertical bounds", () -> {
            var source = context.getSource();
            CommandManagers.require(source).fitEditorVerticalBounds(source.getPlayerOrException()).whenCompleteAsync((bounds, failure) -> {
                if (failure != null) reportFailure(source, failure);
                else CommandOutput.send(source, net.minecraft.network.chat.Component.literal("Proposed vertical bounds: "
                    + bounds.minY() + " to " + bounds.maxY() + ". Scanned the current bounded area. Apply these bounds in the editor."));
            }, source.getServer());
        })));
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
        return editor;
    }

    private static void reportFailure(CommandSourceStack source, Throwable failure) {
        if (failure == null) return;
        while (failure instanceof java.util.concurrent.CompletionException && failure.getCause() != null) failure = failure.getCause();
        source.sendFailure(net.minecraft.network.chat.Component.literal(String.valueOf(failure.getMessage())));
    }
}
