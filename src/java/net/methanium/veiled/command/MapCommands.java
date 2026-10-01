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
            .then(Commands.literal("reload").requires(CommandAvailability.capability(CommandCapability.CONFIGURE_WAITING))
                .executes(context -> CommandRunner.run(context, "Reload maps", () -> {
                    CommandManagers.require(context.getSource()).reloadMaps();
                    CommandOutput.send(context.getSource(), "Maps reloaded.");
                })))
            .then(Commands.literal("select").requires(CommandAvailability.capability(CommandCapability.CONFIGURE_WAITING))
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
            .then(Commands.literal("migrate-world").requires(CommandAvailability.capability(CommandCapability.MIGRATE_MAP_WORLD))
                .then(Commands.argument("id", StringArgumentType.word()).suggests(MapCommandSuggestions::suggestLegacyMapIds)
                    .executes(context -> CommandRunner.run(context, "Migrate map world", () -> {
                        var source = context.getSource();
                        String id = StringArgumentType.getString(context, "id");
                        CommandManagers.require(source).migrateLegacyMap(source.getPlayerOrException(), id);
                         CommandOutput.send(source, "Loading map '" + id + "' for migration.");
                    }))))
            .then(Commands.literal("cleanup-runtimes").requires(CommandAvailability.capability(CommandCapability.CLEANUP_MAP_RUNTIMES))
                .executes(context -> CommandRunner.run(context, "Clean up map runtimes", () -> {
                    int released = CommandManagers.require(context.getSource()).cleanupMapRuntimes();
                    CommandOutput.send(context.getSource(), "Released " + released + " deferred map runtime(s).");
                })))
            .then(Commands.literal("copy").requires(CommandAvailability.capability(CommandCapability.OPEN_EDITOR))
                .then(Commands.argument("source-map", StringArgumentType.word()).suggests(MapCommandSuggestions::suggestCloneSourceIds)
                    .then(Commands.argument("new-map", StringArgumentType.word())
                        .executes(context -> CommandRunner.run(context, "Clone map", () -> {
                            var source = context.getSource();
                            CommandManagers.require(source).forkMap(source.getPlayerOrException(),
                                StringArgumentType.getString(context, "source-map"),
                                StringArgumentType.getString(context, "new-map"));
                            CommandOutput.send(source, "Loading the map clone for editing.");
                        })))))
            .then(Commands.literal("preview").requires(source -> CommandPolicy.allowed(source, CommandCapability.OPEN_PREVIEW)
                    || CommandPolicy.allowed(source, CommandCapability.CLOSE_PREVIEW))
                .then(Commands.literal("exit").requires(CommandAvailability.capability(CommandCapability.CLOSE_PREVIEW))
                    .executes(context -> CommandRunner.run(context, "Exit map preview", () -> {
                        var source = context.getSource();
                        CommandManagers.require(source).exitMapPreview(source.getPlayerOrException().getUUID());
                        CommandOutput.send(source, "Preview closed. Loading previews will close when preparation finishes.");
                    })))
                .then(Commands.argument("id", StringArgumentType.word()).requires(CommandAvailability.capability(CommandCapability.OPEN_PREVIEW)).suggests(MapCommandSuggestions::suggestUsableMapIds)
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
            .then(MapCreateCommands.tree())
            .then(Commands.literal("delete").requires(CommandAvailability.capability(CommandCapability.DELETE_MAP))
                .then(Commands.argument("id", StringArgumentType.word()).suggests((context, builder) -> {
                    var manager = CommandManagers.require(context.getSource());
                    return CommandSuggestions.suggest(builder, manager.maps().all().stream()
                        .filter(map -> !map.id().equals(manager.waitingConfig().mapId()))
                        .filter(map -> !manager.maps().templateUsedByOtherMap(map.worldTemplateId(), map.id())).map(MapDefinition::id));
                })
                    .then(Commands.literal("confirm").executes(context -> CommandRunner.run(context, "Delete map", () -> {
                        CommandManagers.require(context.getSource()).deleteMap(StringArgumentType.getString(context, "id"));
                        CommandOutput.send(context.getSource(), "Map metadata and template deleted.");
                    })))))
            .then(MapEditCommands.tree()));
    }

    private static MapDefinition selectedMap(CommandSourceStack source) {
        String id = CommandManagers.require(source).waitingConfig().mapId();
        return id == null ? null : CommandManagers.require(source).maps().get(id);
    }
}
