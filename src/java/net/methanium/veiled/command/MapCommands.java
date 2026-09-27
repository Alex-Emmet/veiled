package net.methanium.veiled.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.server.VeiledPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

final class MapCommands {
    private MapCommands() {}

    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("map").requires(VeiledPermissions::canAdminister)
            .then(Commands.literal("reload").requires(CommandAvailability::adminCanConfigure)
                .executes(context -> CommandRunner.run(context, "Reload maps", () -> {
                    CommandManagers.require(context.getSource()).reloadMaps();
                    CommandOutput.send(context.getSource(), "Maps reloaded.");
                })))
            .then(Commands.literal("select").requires(CommandAvailability::adminCanConfigure)
                .then(Commands.argument("id", StringArgumentType.word()).suggests(MapCommandSuggestions::suggestMapsToSelect)
                    .executes(context -> CommandRunner.run(context, "Select map", () -> {
                        String id = StringArgumentType.getString(context, "id");
                        CommandManagers.require(context.getSource()).selectMap(id);
                        CommandOutput.send(context.getSource(), "Selected map '" + id + "'.");
                    }))))
            .then(Commands.literal("list").executes(context -> {
                var maps = CommandManagers.require(context.getSource()).maps();
                CommandOutput.send(context.getSource(), "Maps: " + maps.all().stream().map(MapDefinition::id).sorted().toList());
                if (!maps.legacyMaps().isEmpty()) {
                    CommandOutput.send(context.getSource(), "Legacy maps requiring migration: " + maps.legacyMaps().stream()
                        .map(map -> map.id() + " -> " + map.worldTemplateId()).sorted().toList());
                }
                return 1;
            }))
            .then(Commands.literal("show")
                .executes(context -> CommandRunner.run(context, "Show map", () ->
                    MapCommandFormatting.showMapInfo(context.getSource(), selectedMap(context.getSource()))))
                .then(Commands.argument("id", StringArgumentType.word()).suggests(MapCommandSuggestions::suggestMapIds)
                    .executes(context -> CommandRunner.run(context, "Show map", () ->
                        MapCommandFormatting.showMapInfo(context.getSource(), CommandManagers.require(context.getSource())
                            .maps().get(StringArgumentType.getString(context, "id")))))))
            .then(Commands.literal("migrate-world").requires(CommandAvailability::adminCanMigrateMapWorld)
                .then(Commands.argument("id", StringArgumentType.word()).suggests(MapCommandSuggestions::suggestLegacyMapIds)
                    .executes(context -> CommandRunner.run(context, "Migrate map world", () -> {
                        var source = context.getSource();
                        String id = StringArgumentType.getString(context, "id");
                        CommandManagers.require(source).migrateLegacyMap(source.getPlayerOrException(), id);
                        CommandOutput.send(source, "Migrated map '" + id + "' to a Veiled template.");
                    }))))
            .then(Commands.literal("cleanup-runtimes").requires(CommandAvailability::adminCanCleanupMapRuntimes)
                .executes(context -> CommandRunner.run(context, "Clean up map runtimes", () -> {
                    int released = CommandManagers.require(context.getSource()).cleanupMapRuntimes();
                    CommandOutput.send(context.getSource(), "Released " + released + " deferred map runtime(s).");
                })))
            .then(Commands.literal("clone").requires(CommandAvailability::adminCanOpenEditor)
                .then(Commands.argument("source-map", StringArgumentType.word()).suggests(MapCommandSuggestions::suggestCloneSourceIds)
                    .then(Commands.argument("new-map", StringArgumentType.word())
                        .executes(context -> CommandRunner.run(context, "Clone map", () -> {
                            var source = context.getSource();
                            CommandManagers.require(source).forkMap(source.getPlayerOrException(),
                                StringArgumentType.getString(context, "source-map"),
                                StringArgumentType.getString(context, "new-map"));
                            CommandOutput.send(source, "Loading the map clone for editing.");
                        })))))
            .then(Commands.literal("goto").requires(CommandAvailability::adminCanConfigure)
                .then(Commands.argument("id", StringArgumentType.word()).suggests(MapCommandSuggestions::suggestUsableMapIds)
                    .executes(context -> CommandRunner.run(context, "Go to map", () -> {
                        var source = context.getSource();
                        CommandManagers.require(source).gotoMap(source.getPlayerOrException().getUUID(),
                            StringArgumentType.getString(context, "id"));
                    }))))
            .then(Commands.literal("validate")
                .then(Commands.argument("id", StringArgumentType.word()).suggests(MapCommandSuggestions::suggestMapIds)
                    .executes(context -> MapCommandValidation.validateMap(context, null))
                    .then(Commands.argument("players", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0))
                        .executes(context -> MapCommandValidation.validateMap(context,
                            com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "players"))))))
            .then(MapEditCommands.tree()));
    }

    private static MapDefinition selectedMap(CommandSourceStack source) {
        String id = CommandManagers.require(source).waitingConfig().mapId();
        return id == null ? null : CommandManagers.require(source).maps().get(id);
    }
}
