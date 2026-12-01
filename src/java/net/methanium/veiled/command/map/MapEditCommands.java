package net.methanium.veiled.command.map;

import net.methanium.veiled.command.*;

import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.network.receiver.mapeditor.CartographyNetworking;
import net.methanium.veiled.server.runtime.VeiledOperationException;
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
            .then(historyCommand("undo", "Undo map edit", "command.veiled.maps.undone", new MapEditorAction.Undo()))
            .then(historyCommand("redo", "Redo map edit", "command.veiled.maps.redone", new MapEditorAction.Redo()))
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
        editor.then(Commands.literal("migrate-boundary-v2").requires(CommandAccess::canModifyEditor)
            .executes(context -> CommandRunner.run(context, "Migrate match boundary", () -> {
                var source = context.getSource();
                CommandManagers.require(source).mapOperations().migrateEditorBoundaryV2(source.getPlayerOrException())
                    .whenCompleteAsync((ignored, failure) -> {
                        if (failure != null) CommandRunner.reportFailure(source, "Migrate match boundary", failure);
                        else source.sendSuccess(() -> net.minecraft.network.chat.Component.literal(
                            "Draft boundary migrated to V2. Use editor save to validate and publish rebuilt artifacts."), false);
                    }, source.getServer());
            })));
        MapMarkerCommands.addTo(editor);
    }

    static void registerLifecycleCommands(LiteralArgumentBuilder<CommandSourceStack> editor) {
        editor.then(saveCommand("save-draft", "Save map draft", "command.veiled.maps.draft_saved",
                net.methanium.veiled.server.MapOperationsCoordinator::saveMapDraft))
            .then(saveCommand("save", "Save map", "command.veiled.maps.saved",
                net.methanium.veiled.server.MapOperationsCoordinator::saveMapEditor))
            .then(saveCommand("save-draft-exit", "Save draft and exit", "command.veiled.maps.draft_saved_closed",
                net.methanium.veiled.server.MapOperationsCoordinator::saveDraftAndExitMapEditor))
            .then(Commands.literal("exit").requires(CommandAccess::canModifyEditor)
                .executes(context -> CommandRunner.run(context, "Exit editor", () ->
                    CommandManagers.require(context.getSource()).mapOperations().exitMapEditor(context.getSource().getPlayerOrException()))))
            .then(saveCommand("save-exit", "Save map and exit editor", "command.veiled.maps.saved_closed",
                net.methanium.veiled.server.MapOperationsCoordinator::saveAndExitMapEditor))
            .then(Commands.literal("cancel").requires(CommandAccess::canCancelEditor)
                .executes(context -> CommandRunner.run(context, "Cancel map edit", () -> {
                    var source = context.getSource();
                    CommandManagers.require(source).mapOperations().cancelMapEditor(source.getPlayerOrException());
                    CommandOutput.sendTranslated(source, "command.veiled.maps.canceled");
                })));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> historyCommand(String name, String operation, String successKey,
            MapEditorAction.HistoryEdit action) {
        return Commands.literal(name).requires(CommandAccess::canModifyEditor)
            .executes(context -> CommandRunner.run(context, operation, () -> {
                var source = context.getSource();
                var player = source.getPlayerOrException();
                var editor = CommandManagers.require(source).mapAdmin();
                var status = editor.status(player.getUUID());
                if (status == null) throw VeiledOperationException.translated("error.veiled.map.no_edit_in_progress");

                var work = editor.transformCartography(player, status.sessionId(), status.draftRevision(), action,
                    CartographyNetworking.worker(source.getServer()));
                work.whenComplete((commit, failure) -> {
                    if (failure != null) {
                        CommandRunner.reportFailure(source, operation, failure);
                        return;
                    }

                    try {
                        commit.deliverView().run();
                    } catch (RuntimeException deliveryFailure) {
                        net.methanium.veiled.Veiled.LOGGER.error("Could not publish map edit for {}", status.definition().id(), deliveryFailure);
                    }
                    CommandOutput.sendTranslated(source, successKey);
                });
            }));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> saveCommand(String name, String operation, String successKey,
            java.util.function.BiFunction<net.methanium.veiled.server.MapOperationsCoordinator, net.minecraft.server.level.ServerPlayer,
                java.util.concurrent.CompletableFuture<Void>> save) {
        return Commands.literal(name).requires(CommandAccess::canModifyEditor)
            .executes(context -> CommandRunner.run(context, operation, () -> {
                var source = context.getSource();
                reportSave(source, save.apply(CommandManagers.require(source).mapOperations(), source.getPlayerOrException()),
                    operation, successKey);
            }));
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
