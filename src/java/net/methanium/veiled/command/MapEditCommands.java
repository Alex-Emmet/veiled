package net.methanium.veiled.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

final class MapEditCommands {
    private MapEditCommands() {}

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> tree() {
        var root = Commands.literal("edit").requires(source -> CommandPolicy.allowed(source, CommandCapability.OPEN_EDITOR)
            || CommandPolicy.allowed(source, CommandCapability.USE_EDITOR) || CommandPolicy.allowed(source, CommandCapability.CANCEL_EDITOR))
            .then(Commands.argument("id", StringArgumentType.word()).requires(CommandAvailability.capability(CommandCapability.OPEN_EDITOR))
                .suggests(MapCommandSuggestions::suggestEditableMapIds)
                .executes(context -> CommandRunner.run(context, "Edit map", () -> {
                    var source = context.getSource();
                    CommandManagers.require(source).openMapEditor(source.getPlayerOrException(), StringArgumentType.getString(context, "id"));
                    CommandOutput.send(source, "Loading the editor world.");
                })))
            .then(Commands.literal("status").requires(CommandAvailability.capability(CommandCapability.USE_EDITOR))
                .executes(context -> CommandRunner.run(context, "Show map draft", () ->
                    MapCommandFormatting.showDraft(context.getSource(), context.getSource().getPlayerOrException()))))
            .then(Commands.literal("validate").requires(CommandAvailability.capability(CommandCapability.USE_EDITOR))
                .executes(context -> CommandRunner.run(context, "Validate map draft", () ->
                    MapCommandValidation.validateDraft(context.getSource(), context.getSource().getPlayerOrException()))))
            .then(MapEditCommandBuilders.mapSettingsCommands())
            .then(Commands.literal("undo").requires(CommandAvailability.capability(CommandCapability.UNDO_EDITOR))
                .executes(context -> CommandRunner.run(context, "Undo map edit", () -> {
                    var source = context.getSource();
                    CommandManagers.require(source).mapAdmin().undo(source.getPlayerOrException());
                    CommandOutput.send(source, "Map edit undone.");
                })))
            .then(Commands.literal("redo").requires(CommandAvailability.capability(CommandCapability.REDO_EDITOR))
                .executes(context -> CommandRunner.run(context, "Redo map edit", () -> {
                    var source = context.getSource();
                    CommandManagers.require(source).mapAdmin().redo(source.getPlayerOrException());
                    CommandOutput.send(source, "Map edit redone.");
                })))
            .then(MapEditCommandBuilders.mapAreaCommands())
            .then(Commands.literal("set").requires(CommandAvailability.capability(CommandCapability.USE_EDITOR))
                .then(Commands.literal("name").then(Commands.argument("name", StringArgumentType.greedyString())
                    .executes(context -> CommandRunner.run(context, "Set map name", () -> {
                        var source = context.getSource();
                        CommandManagers.require(source).mapAdmin().setDisplayName(
                            source.getPlayerOrException(), StringArgumentType.getString(context, "name"));
                        CommandOutput.send(source, "Map name updated.");
                    }))))
                .then(MapEditCommandBuilders.positionCommand("day",
                    (manager, player, radius) -> manager.mapAdmin().setDaySpawn(player, radius)))
                .then(MapEditCommandBuilders.positionCommand("meeting",
                    (manager, player, radius) -> manager.mapAdmin().setMeetingArea(player, radius))))
            .then(MapEditCommandBuilders.slotCommands())
            .then(MapEditCommandBuilders.positionListCommand("execution",
                (manager, player, radius) -> manager.mapAdmin().addExecutionPosition(player, radius),
                (manager, player) -> manager.mapAdmin().clearExecutionPositions(player),
                (manager, player, index, radius) -> manager.mapAdmin().setExecutionPosition(player, index, radius),
                (manager, player, index) -> manager.mapAdmin().removeExecutionPosition(player, index)))
            .then(Commands.literal("save").requires(CommandAvailability.capability(CommandCapability.USE_EDITOR))
                .executes(context -> CommandRunner.run(context, "Save map", () -> {
                    CommandManagers.require(context.getSource()).saveMapEditor(
                        context.getSource().getPlayerOrException());
                    CommandOutput.send(context.getSource(), "Map saved.");
                })))
            .then(Commands.literal("cancel").requires(CommandAvailability.capability(CommandCapability.CANCEL_EDITOR))
                .executes(context -> CommandRunner.run(context, "Cancel map edit", () -> {
                    var source = context.getSource();
                    CommandManagers.require(source).cancelMapEditor(source.getPlayerOrException());
                    CommandOutput.send(source, "Map edit cancelled.");
                })));
        MapMarkerCommands.addTo(root);
        return root;
    }
}
