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
                .whenCompleteAsync((ignored, failure) -> {
                    if (failure != null) CommandRunner.reportFailure(source, "Show room", failure);
                }, source.getServer());
        })));
        editor.then(Commands.literal("fit-vertical-bounds").executes(context -> CommandRunner.run(context, "Fit vertical bounds", () -> {
            var source = context.getSource();
            CommandManagers.require(source).fitEditorVerticalBounds(source.getPlayerOrException()).whenCompleteAsync((bounds, failure) -> {
                if (failure != null) CommandRunner.reportFailure(source, "Fit vertical bounds", failure);
                else CommandOutput.send(source, net.minecraft.network.chat.Component.translatable(
                    "command.veiled.map.vertical_bounds.proposed", bounds.minY(), bounds.maxY()));
            }, source.getServer());
        })));
        editor.then(Commands.literal("inspect-acoustic").executes(context -> CommandRunner.run(context,
            "Inspect acoustic room", () -> CommandManagers.require(context.getSource())
                .inspectEditorAcoustics(context.getSource().getPlayerOrException()).whenCompleteAsync((lines, failure) -> {
                    if (failure != null) {
                        CommandRunner.reportFailure(context.getSource(), "Inspect acoustic room", failure);
                        return;
                    }
                    CommandOutput.send(context.getSource(), lines);
                }, context.getSource().getServer()))));
        var legacy = MapEditCommands.tree().build();
        legacy.getChildren().stream()
            .filter(child -> !child.getName().equals("id") && !child.getName().equals("edit"))
            .forEach(editor::then);
        return editor;
    }

}
