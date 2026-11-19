package net.methanium.veiled.command.map;

import net.methanium.veiled.command.*;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

public final class EditorCommands {
    private EditorCommands() {}

    public static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(tree());
    }

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> tree() {
        var editor = Commands.literal("editor").requires(CommandAccess::administratorPlayer);
        editor.then(Commands.literal("show-room").requires(CommandAccess::canModifyEditor).executes(context -> CommandRunner.run(context, "Show room", () -> {
            var source = context.getSource();
            CommandManagers.require(source).editorAcoustics().showEditorRoom(source.getPlayerOrException())
                .whenCompleteAsync((ignored, failure) -> {
                    if (failure != null) CommandRunner.reportFailure(source, "Show room", failure);
                }, source.getServer());
        })));
        editor.then(Commands.literal("fit-vertical-bounds").requires(CommandAccess::canModifyEditor).executes(context -> CommandRunner.run(context, "Fit vertical bounds", () -> {
            var source = context.getSource();
            CommandManagers.require(source).editorAcoustics().fitEditorVerticalBounds(source.getPlayerOrException()).whenCompleteAsync((bounds, failure) -> {
                if (failure != null) CommandRunner.reportFailure(source, "Fit vertical bounds", failure);
                else CommandOutput.send(source, net.minecraft.network.chat.Component.translatable(
                    "command.veiled.map.vertical_bounds.proposed", bounds.minY(), bounds.maxY()));
            }, source.getServer());
        })));
        editor.then(Commands.literal("inspect-acoustic").requires(CommandAccess::canModifyEditor).executes(context -> CommandRunner.run(context,
            "Inspect acoustic room", () -> CommandManagers.require(context.getSource()).editorAcoustics().inspectEditorAcoustics(context.getSource().getPlayerOrException()).whenCompleteAsync((lines, failure) -> {
                    if (failure != null) {
                        CommandRunner.reportFailure(context.getSource(), "Inspect acoustic room", failure);
                        return;
                    }
                    CommandOutput.send(context.getSource(), lines);
                 }, context.getSource().getServer()))));
        editor.then(Commands.literal("recompile-acoustics").requires(CommandAccess::canModifyEditor).executes(context -> CommandRunner.run(context,
            "Recompile editor acoustics", () -> {
                var source = context.getSource();
                var player = source.getPlayerOrException();
                var manager = CommandManagers.require(source);
                manager.editorAcoustics().invalidateEditorAcoustics(player);
                manager.editorAcoustics().inspectEditorAcoustics(player).whenCompleteAsync((lines, failure) -> {
                    if (failure != null) CommandRunner.reportFailure(source, "Recompile editor acoustics", failure);
                    else CommandOutput.sendTranslated(source, "command.veiled.editor.acoustics_invalidated");
                }, source.getServer());
            })));
        MapEditCommands.registerInspectionCommands(editor);
        MapEditCommands.registerMutationCommands(editor);
        MapEditCommands.registerLifecycleCommands(editor);
        return editor;
    }

}
