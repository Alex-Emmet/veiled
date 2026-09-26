package net.methanium.veiled.command;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

final class MapEditCommands {
    private MapEditCommands() {}

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("edit")
            .then(Commands.literal("create").requires(CommandAvailability::adminCanOpenEditor)
                .then(Commands.argument("id", StringArgumentType.word())
                    .then(Commands.argument("radius", DoubleArgumentType.doubleArg(0.1))
                        .executes(context -> CommandRunner.run(context, "Create map", () -> {
                            var source = context.getSource();
                            MapCommandSupport.manager(source).createMapEditor(source.getPlayerOrException(),
                                StringArgumentType.getString(context, "id"),
                                DoubleArgumentType.getDouble(context, "radius"));
                            CommandOutput.send(source, "Loading the editor world.");
                        })))))
            .then(Commands.literal("import").requires(CommandAvailability::adminCanOpenEditor)
                .then(Commands.argument("id", StringArgumentType.word())
                    .then(Commands.argument("directory", StringArgumentType.string())
                        .suggests(MapCommandSupport::suggestImportDirectories)
                        .then(Commands.argument("radius", DoubleArgumentType.doubleArg(0.1))
                            .executes(context -> CommandRunner.run(context, "Import map world", () -> {
                                var source = context.getSource();
                                MapCommandSupport.manager(source).importMapEditor(source.getPlayerOrException(),
                                    StringArgumentType.getString(context, "id"),
                                    StringArgumentType.getString(context, "directory"),
                                    DoubleArgumentType.getDouble(context, "radius"));
                                CommandOutput.send(source, "Loading the imported editor world.");
                            }))))))
            .then(Commands.literal("clone-level").requires(CommandAvailability::adminCanOpenEditor)
                .then(Commands.argument("id", StringArgumentType.word())
                    .then(Commands.argument("dimension", StringArgumentType.word())
                        .suggests(MapCommandSupport::suggestLoadedDimensions)
                        .then(Commands.argument("radius", DoubleArgumentType.doubleArg(0.1))
                            .executes(context -> CommandRunner.run(context, "Clone map dimension", () -> {
                                var source = context.getSource();
                                MapCommandSupport.manager(source).cloneMapEditor(source.getPlayerOrException(),
                                    StringArgumentType.getString(context, "id"),
                                    StringArgumentType.getString(context, "dimension"),
                                    DoubleArgumentType.getDouble(context, "radius"));
                                CommandOutput.send(source, "Loading the cloned editor world.");
                            }))))))
            .then(Commands.literal("open").requires(CommandAvailability::adminCanOpenEditor)
                .then(Commands.argument("id", StringArgumentType.word()).suggests(MapCommandSupport::suggestMapIds)
                    .executes(context -> CommandRunner.run(context, "Edit map", () -> {
                        var source = context.getSource();
                        MapCommandSupport.manager(source).openMapEditor(source.getPlayerOrException(),
                            StringArgumentType.getString(context, "id"));
                        CommandOutput.send(source, "Loading the editor world.");
                    }))))
            .then(Commands.literal("status").requires(CommandAvailability::adminCanUseEditor)
                .executes(context -> CommandRunner.run(context, "Show map draft", () ->
                    MapCommandSupport.showDraft(context.getSource(), context.getSource().getPlayerOrException()))))
            .then(Commands.literal("validate").requires(CommandAvailability::adminCanUseEditor)
                .executes(context -> CommandRunner.run(context, "Validate map draft", () ->
                    MapCommandSupport.validateDraft(context.getSource(), context.getSource().getPlayerOrException()))))
            .then(MapCommandSupport.mapSettingsCommands())
            .then(Commands.literal("undo").requires(CommandAvailability::adminCanUseEditor)
                .executes(context -> CommandRunner.run(context, "Undo map edit", () -> {
                    var source = context.getSource();
                    MapCommandSupport.manager(source).mapAdmin().undo(source.getPlayerOrException());
                    CommandOutput.send(source, "Map edit undone.");
                })))
            .then(Commands.literal("redo").requires(CommandAvailability::adminCanUseEditor)
                .executes(context -> CommandRunner.run(context, "Redo map edit", () -> {
                    var source = context.getSource();
                    MapCommandSupport.manager(source).mapAdmin().redo(source.getPlayerOrException());
                    CommandOutput.send(source, "Map edit redone.");
                })))
            .then(MapCommandSupport.mapAreaCommands())
            .then(Commands.literal("set").requires(CommandAvailability::adminCanUseEditor)
                .then(Commands.literal("name").then(Commands.argument("name", StringArgumentType.greedyString())
                    .executes(context -> CommandRunner.run(context, "Set map name", () -> {
                        var source = context.getSource();
                        MapCommandSupport.manager(source).mapAdmin().setDisplayName(
                            source.getPlayerOrException(), StringArgumentType.getString(context, "name"));
                        CommandOutput.send(source, "Map name updated.");
                    }))))
                .then(MapCommandSupport.positionCommand("day",
                    (manager, player, radius) -> manager.mapAdmin().setDaySpawn(player, radius))))
            .then(MapCommandSupport.slotCommands())
            .then(MapCommandSupport.positionListCommand("execution",
                (manager, player, radius) -> manager.mapAdmin().addExecutionPosition(player, radius),
                (manager, player) -> manager.mapAdmin().clearExecutionPositions(player),
                (manager, player, index, radius) -> manager.mapAdmin().setExecutionPosition(player, index, radius),
                (manager, player, index) -> manager.mapAdmin().removeExecutionPosition(player, index)))
            .then(Commands.literal("save").requires(CommandAvailability::adminCanUseEditor)
                .executes(context -> CommandRunner.run(context, "Save map", () -> {
                    MapCommandSupport.manager(context.getSource()).saveMapEditor(
                        context.getSource().getPlayerOrException());
                    CommandOutput.send(context.getSource(), "Map saved.");
                })))
            .then(Commands.literal("cancel").requires(CommandAvailability::adminCanCancelEditor)
                .executes(context -> CommandRunner.run(context, "Cancel map edit", () -> {
                    var source = context.getSource();
                    MapCommandSupport.manager(source).cancelMapEditor(source.getPlayerOrException());
                    CommandOutput.send(source, "Map edit cancelled.");
                })));
    }
}
