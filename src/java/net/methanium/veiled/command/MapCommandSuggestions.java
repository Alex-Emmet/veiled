package net.methanium.veiled.command;

import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.config.GameSettingKey;
import net.methanium.veiled.map.MapDraft;
import net.methanium.veiled.map.PlayerSlot;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

final class MapCommandSuggestions {
    private MapCommandSuggestions() {}

    static CompletableFuture<Suggestions> suggestEditableMapIds(
            CommandContext<CommandSourceStack> context,
            SuggestionsBuilder builder) {
        GameManager manager = CommandManagers.require(context.getSource());
        manager.maps().editableMaps().stream().filter(manager::canOpenMapEditor)
            .filter(map -> CommandSuggestions.matches(builder, map.id()))
            .forEach(map -> suggestMap(builder, map));
        return builder.buildFuture();
    }

    static CompletableFuture<Suggestions> suggestUsableMapIds(
            CommandContext<CommandSourceStack> context,
            SuggestionsBuilder builder) {
        GameManager manager = CommandManagers.require(context.getSource());
        manager.maps().all().stream().filter(manager::hasUsableMapWorld)
            .filter(map -> CommandSuggestions.matches(builder, map.id()))
            .forEach(map -> suggestMap(builder, map));
        return builder.buildFuture();
    }

    static CompletableFuture<Suggestions> suggestMapsToSelect(
            CommandContext<CommandSourceStack> context,
            SuggestionsBuilder builder) {
        GameManager manager = CommandManagers.require(context.getSource());
        String current = manager.waitingConfig().mapId();
        manager.maps().all().stream().filter(map -> !map.id().equals(current))
            .filter(map -> !manager.mapAdmin().hasActiveSessionFor(map.id()))
            .filter(map -> CommandSuggestions.matches(builder, map.id()))
            .forEach(map -> suggestMap(builder, map));
        return builder.buildFuture();
    }

    private static void suggestMap(SuggestionsBuilder builder, MapDefinition map) {
        builder.suggest(map.id(), Component.translatable("command.veiled.suggestion.map", map.displayName(), map.capacity()));
    }

    static MapDraft suggestionDraft(CommandContext<CommandSourceStack> context) {
        if (!(context.getSource().getEntity() instanceof ServerPlayer player)) return null;
        return CommandManagers.require(context.getSource()).mapAdmin().findDraft(player.getUUID());
    }

    static CompletableFuture<Suggestions> slotIndices(CommandContext<CommandSourceStack> context,
            SuggestionsBuilder builder) {
        MapDraft draft = suggestionDraft(context);
        if (draft == null) return builder.buildFuture();
        for (int index = 0; index < draft.playerSlots().size(); index++) {
            PlayerSlot slot = draft.playerSlots().get(index);
            String suggestion = Integer.toString(index);
            if (CommandSuggestions.matches(builder, suggestion)) {
                Component house = Component.translatable(slot.house() == null
                    ? "command.veiled.suggestion.state.missing" : "command.veiled.suggestion.state.set");
                Component seat = Component.translatable(slot.meetingSeat() == null
                    ? "command.veiled.suggestion.state.missing" : "command.veiled.suggestion.state.set");
                builder.suggest(suggestion, Component.translatable("command.veiled.suggestion.slot", house, seat));
            }
        }
        return builder.buildFuture();
    }

    static CompletableFuture<Suggestions> slotInsertTargets(CommandContext<CommandSourceStack> context,
            SuggestionsBuilder builder) {
        MapDraft draft = suggestionDraft(context);
        if (draft == null) return builder.buildFuture();
        return CommandSuggestions.suggest(builder,
            IntStream.rangeClosed(0, draft.playerSlots().size()).mapToObj(Integer::toString));
    }

    static CompletableFuture<Suggestions> slotsWithHouse(CommandContext<CommandSourceStack> context,
            SuggestionsBuilder builder) {
        MapDraft draft = suggestionDraft(context);
        if (draft == null) return builder.buildFuture();
        return CommandSuggestions.suggest(builder, IntStream.range(0, draft.playerSlots().size())
            .filter(index -> draft.playerSlots().get(index).house() != null).mapToObj(Integer::toString));
    }

    static CompletableFuture<Suggestions> slotsWithSeat(CommandContext<CommandSourceStack> context,
            SuggestionsBuilder builder) {
        MapDraft draft = suggestionDraft(context);
        if (draft == null) return builder.buildFuture();
        return CommandSuggestions.suggest(builder, IntStream.range(0, draft.playerSlots().size())
            .filter(index -> draft.playerSlots().get(index).meetingSeat() != null).mapToObj(Integer::toString));
    }

    static CompletableFuture<Suggestions> slotMoveTargets(CommandContext<CommandSourceStack> context,
            SuggestionsBuilder builder) {
        MapDraft draft = suggestionDraft(context);
        if (draft == null) return builder.buildFuture();
        int from = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "from");
        return CommandSuggestions.suggest(builder, IntStream.range(0, draft.playerSlots().size())
            .filter(index -> index != from).mapToObj(Integer::toString));
    }

    static CompletableFuture<Suggestions> executionIndices(CommandContext<CommandSourceStack> context,
            SuggestionsBuilder builder) {
        MapDraft draft = suggestionDraft(context);
        if (draft == null) return builder.buildFuture();
        return CommandSuggestions.suggest(builder, IntStream.range(0, draft.executionPositions().size())
            .mapToObj(Integer::toString));
    }

    static CompletableFuture<Suggestions> suggestMapIds(CommandContext<CommandSourceStack> context,
            SuggestionsBuilder builder) {
        CommandManagers.require(context.getSource()).maps().all().stream()
            .filter(map -> CommandSuggestions.matches(builder, map.id())).forEach(map -> suggestMap(builder, map));
        return builder.buildFuture();
    }

    static CompletableFuture<Suggestions> suggestDiagnosticMapIds(CommandContext<CommandSourceStack> context,
            SuggestionsBuilder builder) {
        return CommandSuggestions.suggest(builder, CommandManagers.require(context.getSource()).maps().loadProblems()
            .stream().map(net.methanium.veiled.map.MapStore.MapLoadProblem::id).distinct());
    }

    static CompletableFuture<Suggestions> suggestCloneSourceIds(CommandContext<CommandSourceStack> context,
            SuggestionsBuilder builder) {
        GameManager manager = CommandManagers.require(context.getSource());
        manager.maps().all().stream().filter(manager::hasUsableMapWorld)
            .filter(map -> CommandSuggestions.matches(builder, map.id())).forEach(map -> suggestMap(builder, map));
        return builder.buildFuture();
    }

    static CompletableFuture<Suggestions> suggestLoadedDimensions(CommandContext<CommandSourceStack> context,
            SuggestionsBuilder builder) {
        return CommandSuggestions.suggest(builder, java.util.stream.StreamSupport.stream(
            context.getSource().getServer().getAllLevels().spliterator(), false)
            .map(level -> level.dimension().identifier().toString()));
    }

    static CompletableFuture<Suggestions> suggestImportDirectories(CommandContext<CommandSourceStack> context,
            SuggestionsBuilder builder) {
        var gameDir = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir();
        try (var entries = java.nio.file.Files.list(gameDir)) {
            return CommandSuggestions.suggest(builder, entries.filter(java.nio.file.Files::isDirectory)
                .filter(path -> java.nio.file.Files.exists(path.resolve("level.dat")))
                .map(gameDir::relativize).map(java.nio.file.Path::toString).toList().stream());
        } catch (java.io.IOException exception) {
            return builder.buildFuture();
        }
    }

    static CompletableFuture<Suggestions> suggestLegacyMapIds(CommandContext<CommandSourceStack> context,
            SuggestionsBuilder builder) {
        return CommandSuggestions.suggest(builder, CommandManagers.require(context.getSource())
            .maps().legacyMaps().stream().map(MapDefinition::id));
    }

    static CompletableFuture<Suggestions> suggestGameSettings(CommandContext<CommandSourceStack> context,
            SuggestionsBuilder builder) {
        return CommandSuggestions.suggest(builder, net.methanium.veiled.config.GameSettingCatalog.all().stream()
            .map(net.methanium.veiled.config.GameSettingDefinition::id));
    }

    static CompletableFuture<Suggestions> suggestCurrentMapSettingValue(CommandContext<CommandSourceStack> context,
            SuggestionsBuilder builder) {
        try {
            ServerPlayer player = context.getSource().getPlayerOrException();
            MapDraft draft = CommandManagers.require(context.getSource()).mapAdmin().findDraft(player.getUUID());
            if (draft == null) return builder.buildFuture();
            var key = net.methanium.veiled.config.GameSettingCatalog.require(
                com.mojang.brigadier.arguments.StringArgumentType.getString(context, "setting"));
            String value = key.inputValue(key.configuredValue(draft.gameDefaults()));
            if (CommandSuggestions.matches(builder, value)) builder.suggest(value,
                Component.translatable("command.veiled.suggestion.current_map_default"));
        } catch (Exception ignored) {
            // The setting argument may not name a valid key yet.
        }
        return builder.buildFuture();
    }
}
