package net.methanium.veiled.command.map;

import net.methanium.veiled.command.*;

import net.methanium.veiled.server.runtime.*;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.server.runtime.VeiledPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

public final class MapCommands {
    private MapCommands() {}

    public static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        LobbyCommands.register(root);
        root.then(Commands.literal("map").requires(VeiledPermissions::canAdminister)
            .then(Commands.literal("export-package")
                .then(Commands.argument("id", StringArgumentType.word()).suggests(MapCommandSuggestions::suggestMapIds)
                    .executes(context -> CommandRunner.run(context, "Export map package", () -> {
                        var source = context.getSource();
                        CommandManagers.require(source).exportMap(StringArgumentType.getString(context, "id"))
                            .whenComplete((directory, failure) -> source.getServer().execute(() -> {
                                if (failure == null) source.sendSuccess(() -> net.minecraft.network.chat.Component.translatable("command.veiled.maps.exported", directory.toString()), false);
                                else {
                                    net.methanium.veiled.Veiled.LOGGER.error("Map package export failed",failure);
                                    source.sendFailure(net.minecraft.network.chat.Component.translatable("command.veiled.maps.export_failed"));
                                }
                            }));
                    }))))
            .then(Commands.literal("reload").requires(CommandAccess::canReloadMaps)
                .executes(context -> CommandRunner.run(context, "Reload maps", () -> {
                    var source = context.getSource();
                    CommandManagers.require(source).mapOperations().reloadMaps().whenCompleteAsync((ignored, failure) -> {
                        if (failure == null) CommandOutput.sendTranslated(source, "command.veiled.maps.reloaded");
                        else source.sendFailure(net.minecraft.network.chat.Component.literal("Map reload failed: " + failure.getMessage()));
                    }, source.getServer());
                })))
            .then(Commands.literal("select").requires(CommandAccess::canConfigureWaiting)
                .then(Commands.argument("id", StringArgumentType.word()).suggests(MapCommandSuggestions::suggestMapsToSelect)
                    .executes(context -> CommandRunner.run(context, "Select map", () -> {
                        String id = StringArgumentType.getString(context, "id");
                        CommandManagers.require(context.getSource()).configuration().selectMap(id);
                        CommandOutput.sendTranslated(context.getSource(), "command.veiled.maps.selected", id);
                    }))))
            .then(Commands.literal("list").executes(context -> {
                var manager = CommandManagers.require(context.getSource());
                var maps = manager.maps();
                CommandOutput.sendTranslated(context.getSource(), "command.veiled.maps.list", maps.all().stream().map(MapDefinition::id).sorted().toList());
                for (var entry : maps.sourceCatalogueEntries()) {
                    String name = entry.identity().name();
                    manager.matchMapSources().unavailablePublicationIssue(name).ifPresent(issue ->
                        context.getSource().sendSuccess(() -> net.minecraft.network.chat.Component.literal(name + " ")
                            .append(net.minecraft.network.chat.Component.translatable("validation.veiled." + issue.code(), issue.arguments().toArray())), false));
                }
                CommandOutput.sendTranslated(context.getSource(), "command.veiled.maps.drafts", maps.editableMaps().stream()
                    .filter(map -> maps.getDraft(map.id()) != null).map(MapDefinition::id).sorted().toList());
                if (!maps.legacyMaps().isEmpty()) {
                    CommandOutput.sendTranslated(context.getSource(), "command.veiled.maps.legacy", maps.legacyMaps().stream()
                        .map(map -> map.id() + " -> " + map.worldTemplateId()).sorted().toList());
                }
                if (!maps.loadProblems().isEmpty()) {
                    CommandOutput.sendTranslated(context.getSource(), "command.veiled.maps.load_problems",
                        maps.loadProblems().stream().map(problem -> problem.id() + "/" + problem.filename()).sorted().toList());
                }
                return 1;
            }))
            .then(Commands.literal("diagnose")
                .then(Commands.argument("id", StringArgumentType.word()).suggests(MapCommandSuggestions::suggestDiagnosticMapIds)
                    .executes(context -> MapCommandValidation.diagnose(context.getSource(),
                        StringArgumentType.getString(context, "id")))))
            .then(Commands.literal("show")
                .executes(context -> CommandRunner.run(context, "Show map", () ->
                    MapCommandFormatting.showMapInfo(context.getSource(), selectedMap(context.getSource()))))
                .then(Commands.argument("id", StringArgumentType.word()).suggests(MapCommandSuggestions::suggestMapIds)
                    .executes(context -> CommandRunner.run(context, "Show map", () ->
                        MapCommandFormatting.showMapInfo(context.getSource(), CommandManagers.require(context.getSource())
                            .maps().get(StringArgumentType.getString(context, "id")))))))
            .then(Commands.literal("clone").requires(CommandAccess::canOpenEditor)
                .then(Commands.argument("source", StringArgumentType.word()).suggests(MapCommandSuggestions::suggestCloneSourceIds)
                    .then(Commands.argument("new", StringArgumentType.word())
                        .executes(context -> CommandRunner.run(context, "Clone map", () -> {
                            var source = context.getSource();
                            var admission = CommandManagers.require(source).mapOperations().forkMap(source.getPlayerOrException(),
                                StringArgumentType.getString(context, "source"),
                                StringArgumentType.getString(context, "new"));
                            MapCreateCommands.reportAdmission(source, "Clone map", admission, "command.veiled.maps.clone_loading");
                        })))))
            .then(Commands.literal("preview").requires(CommandAccess::administratorPlayer)
                .then(Commands.literal("exit").requires(CommandAccess::canExitPreview)
                    .executes(context -> CommandRunner.run(context, "Exit map preview", () -> {
                        var source = context.getSource();
                        CommandManagers.require(source).previews().exitMapPreview(source.getPlayerOrException().getUUID());
                        CommandOutput.sendTranslated(source, "command.veiled.maps.preview_closed");
                    })))
                .then(Commands.argument("id", StringArgumentType.word()).requires(CommandAccess::canOpenPreview).suggests(MapCommandSuggestions::suggestUsableMapIds)
                    .executes(context -> CommandRunner.run(context, "Go to map", () -> {
                        var source = context.getSource();
                        CommandManagers.require(source).previews().gotoMap(source.getPlayerOrException().getUUID(),
                            StringArgumentType.getString(context, "id"));
                    }))))
            .then(Commands.literal("validate")
                .then(Commands.argument("id", StringArgumentType.word()).suggests(MapCommandSuggestions::suggestMapIds)
                    .executes(context -> MapCommandValidation.validateMap(context, null))
                    .then(Commands.argument("players", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0))
                        .executes(context -> MapCommandValidation.validateMap(context,
                            com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "players"))))))
            .then(MapCreateCommands.tree())
            .then(Commands.literal("delete").requires(CommandAccess::canDeleteMap)
                .then(Commands.argument("id", StringArgumentType.word()).suggests((context, builder) -> {
                    var manager = CommandManagers.require(context.getSource());
                    var maps = manager.maps();
                    return CommandSuggestions.suggest(builder, java.util.stream.Stream.concat(
                        maps.editableMaps().stream().map(MapDefinition::id),
                        maps.sourceCatalogueEntries().stream().map(entry -> entry.identity().name()))
                        .distinct().filter(manager.mapOperations()::canDeleteMap));
                })
                    .then(Commands.literal("confirm").executes(context -> CommandRunner.run(context, "Delete map", () -> {
                        var source = context.getSource();
                        CommandManagers.require(source).mapOperations().deleteMap(StringArgumentType.getString(context, "id")).whenCompleteAsync((ignored, failure) -> {
                            if (failure == null) CommandOutput.sendTranslated(source, "command.veiled.maps.deleted");
                            else source.sendFailure(net.minecraft.network.chat.Component.literal("Map deletion failed: " + failure.getMessage()));
                        }, source.getServer());
                    })))))
            .then(MapEditorOpenCommand.tree()));
    }

    private static MapDefinition selectedMap(CommandSourceStack source) {
        String id = CommandManagers.require(source).configuration().waitingConfig().mapId();
        return id == null ? null : CommandManagers.require(source).maps().get(id);
    }
}
