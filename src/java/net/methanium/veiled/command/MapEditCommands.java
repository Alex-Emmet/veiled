package net.methanium.veiled.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

final class MapEditCommands {
    private MapEditCommands() {}

    static void registerInspectionCommands(LiteralArgumentBuilder<CommandSourceStack> editor) {
        editor.then(Commands.literal("status").requires(CommandAccess::canInspectEditor)
            .executes(context -> CommandRunner.run(context, "Show map draft", () ->
                MapCommandFormatting.showDraft(context.getSource(), context.getSource().getPlayerOrException()))));
        editor.then(Commands.literal("validate").requires(CommandAccess::canInspectEditor)
            .executes(context -> CommandRunner.run(context, "Validate map draft", () ->
                MapCommandValidation.validateDraft(context.getSource(), context.getSource().getPlayerOrException()))));
    }

    static void registerMutationCommands(LiteralArgumentBuilder<CommandSourceStack> editor) {
        editor.then(MapEditCommandBuilders.mapSettingsCommands().requires(CommandAccess::canModifyEditor))
            .then(Commands.literal("undo").requires(CommandAccess::canModifyEditor)
                .executes(context -> CommandRunner.run(context, "Undo map edit", () -> {
                    var source = context.getSource();
                    CommandManagers.require(source).mapAdmin().undo(source.getPlayerOrException());
                    CommandOutput.sendTranslated(source, "command.veiled.maps.undone");
                })))
            .then(Commands.literal("redo").requires(CommandAccess::canModifyEditor)
                .executes(context -> CommandRunner.run(context, "Redo map edit", () -> {
                    var source = context.getSource();
                    CommandManagers.require(source).mapAdmin().redo(source.getPlayerOrException());
                    CommandOutput.sendTranslated(source, "command.veiled.maps.redone");
                })))
            .then(MapEditCommandBuilders.mapAreaCommands().requires(CommandAccess::canModifyEditor))
            .then(Commands.literal("set").requires(CommandAccess::canModifyEditor)
                .then(Commands.literal("name").then(Commands.argument("name", StringArgumentType.greedyString())
                    .executes(context -> CommandRunner.run(context, "Set map name", () -> {
                        var source = context.getSource();
                        CommandManagers.require(source).mapAdmin().setDisplayName(
                            source.getPlayerOrException(), StringArgumentType.getString(context, "name"));
                        CommandOutput.sendTranslated(source, "command.veiled.maps.name_updated");
                    }))))
                .then(MapEditCommandBuilders.positionCommand("day",
                    (manager, player, radius) -> manager.mapAdmin().setDaySpawn(player, radius)))
                .then(MapEditCommandBuilders.positionCommand("meeting",
                    (manager, player, radius) -> manager.mapAdmin().setMeetingArea(player, radius))))
            .then(MapEditCommandBuilders.slotCommands().requires(CommandAccess::canModifyEditor))
            .then(MapEditCommandBuilders.positionListCommand("execution",
                (manager, player, radius) -> manager.mapAdmin().addExecutionPosition(player, radius),
                (manager, player) -> manager.mapAdmin().clearExecutionPositions(player),
                (manager, player, index, radius) -> manager.mapAdmin().setExecutionPosition(player, index, radius),
                (manager, player, index) -> manager.mapAdmin().removeExecutionPosition(player, index)).requires(CommandAccess::canModifyEditor));
        MapMarkerCommands.addTo(editor);
    }

    static void registerLifecycleCommands(LiteralArgumentBuilder<CommandSourceStack> editor) {
        editor.then(Commands.literal("save-draft").requires(CommandAccess::canModifyEditor)
                .executes(context -> CommandRunner.run(context, "Save map draft", () -> {
                    reportSave(context.getSource(), CommandManagers.require(context.getSource()).saveMapDraft(context.getSource().getPlayerOrException()),
                        "Save map draft", "command.veiled.maps.draft_saved");
                })))
            .then(Commands.literal("save").requires(CommandAccess::canModifyEditor)
                .executes(context -> CommandRunner.run(context, "Save map", () -> {
                    var source = context.getSource();
                    reportSave(source, CommandManagers.require(source).saveMapEditor(source.getPlayerOrException()),
                        "Save map", "command.veiled.maps.saved");
                })))
            .then(Commands.literal("save-draft-exit").requires(CommandAccess::canModifyEditor)
                .executes(context -> CommandRunner.run(context, "Save draft and exit", () -> {
                    var source = context.getSource();
                    reportSave(source, CommandManagers.require(source).saveDraftAndExitMapEditor(source.getPlayerOrException()),
                        "Save draft and exit", "command.veiled.maps.draft_saved_closed");
                })))
            .then(Commands.literal("exit").requires(CommandAccess::canModifyEditor)
                .executes(context -> CommandRunner.run(context, "Exit editor", () ->
                    CommandManagers.require(context.getSource()).exitMapEditor(context.getSource().getPlayerOrException()))))
            .then(Commands.literal("save-exit").requires(CommandAccess::canModifyEditor)
                .executes(context -> CommandRunner.run(context, "Save map and exit editor", () -> {
                    var source = context.getSource();
                    reportSave(source, CommandManagers.require(source).saveAndExitMapEditor(source.getPlayerOrException()),
                        "Save map and exit editor", "command.veiled.maps.saved_closed");
                })))
            .then(Commands.literal("cancel").requires(CommandAccess::canCancelEditor)
                .executes(context -> CommandRunner.run(context, "Cancel map edit", () -> {
                    var source = context.getSource();
                    CommandManagers.require(source).cancelMapEditor(source.getPlayerOrException());
                    CommandOutput.sendTranslated(source, "command.veiled.maps.canceled");
                })));
    }

    private static void reportSave(CommandSourceStack source, java.util.concurrent.CompletableFuture<Void> save,
            String operation, String successKey) {
        var status = source.getEntity() == null ? null : CommandManagers.require(source).mapAdmin().status(source.getEntity().getUUID());
        String label = status == null ? operation : operation + " '" + status.definition().id() + "'";
        save.whenCompleteAsync((ignored, failure) -> {
            if (failure == null) CommandOutput.sendTranslated(source, successKey);
            else CommandRunner.reportFailure(source, label, failure);
        }, source.getServer());
    }
}
