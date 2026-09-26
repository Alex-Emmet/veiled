package net.methanium.veiled.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.methanium.veiled.config.GameSettingKey;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PlayerSlot;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.GameStartCheck;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.VeiledPermissions;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.network.payload.RoleSetupPayload;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

final class MapCommandSupport {
    private MapCommandSupport() {}

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> mapAreaCommands() {
        return Commands.literal("area").requires(CommandAvailability::adminCanUseEditor)
            .then(Commands.literal("center").executes(context -> execute(context, "Set map area center", () -> {
                var source = context.getSource();
                manager(source).mapAdmin().setPlayAreaCenter(source.getPlayerOrException());
                send(source, "Map area center updated.");
            })))
            .then(Commands.literal("radius")
                .then(Commands.argument("radius", DoubleArgumentType.doubleArg(0.1))
                    .executes(context -> execute(context, "Set map radius", () -> {
                        var source = context.getSource();
                        manager(source).mapAdmin().setMapRadius(
                            source.getPlayerOrException(), DoubleArgumentType.getDouble(context, "radius"));
                        send(source, "Map draft radius updated.");
                    }))));
    }

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> slotCommands() {
        var root = Commands.literal("slot").requires(CommandAvailability::adminCanUseEditor);
        root.then(Commands.literal("add").executes(context -> execute(context, "Add player slot", () -> {
            var source = context.getSource();
            int index = manager(source).mapAdmin().addSlot(source.getPlayerOrException());
            send(source, "Added player slot " + index + ".");
        })));
        root.then(Commands.literal("list").executes(context -> execute(context, "List player slots", () -> {
            var source = context.getSource();
            var draft = manager(source).mapAdmin().draft(source.getPlayerOrException().getUUID());
            if (draft == null) throw new IllegalArgumentException("No map edit in progress");
            showSlots(source, draft.build());
        })));
        root.then(Commands.literal("remove").then(Commands.argument("index", IntegerArgumentType.integer(0))
            .suggests(MapCommandSupport::slotIndices)
            .executes(context -> execute(context, "Remove player slot", () -> {
                var source = context.getSource();
                manager(source).mapAdmin().removeSlot(source.getPlayerOrException(),
                    IntegerArgumentType.getInteger(context, "index"));
                send(source, "Player slot removed.");
            }))));
        root.then(Commands.literal("move").then(Commands.argument("from", IntegerArgumentType.integer(0))
            .suggests(MapCommandSupport::slotIndices)
            .then(Commands.argument("to", IntegerArgumentType.integer(0))
                .suggests(MapCommandSupport::slotMoveTargets).executes(context -> execute(context,
                "Move player slot", () -> {
                    var source = context.getSource();
                    manager(source).mapAdmin().moveSlot(source.getPlayerOrException(),
                        IntegerArgumentType.getInteger(context, "from"),
                        IntegerArgumentType.getInteger(context, "to"));
                    send(source, "Player slot moved.");
                })))));
        root.then(slotPositionCommand("house", true));
        root.then(slotPositionCommand("seat", false));
        root.then(slotPositionClearCommand("house-clear", true));
        root.then(slotPositionClearCommand("seat-clear", false));
        return root;
    }

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> slotPositionCommand(
        String name, boolean house) {
        var root = Commands.literal(name).requires(CommandAvailability::adminCanUseEditor);
        root.then(Commands.argument("index", IntegerArgumentType.integer(0)).suggests(MapCommandSupport::slotIndices)
            .then(Commands.argument("radius", DoubleArgumentType.doubleArg(0.1)).executes(context -> execute(context,
                "Set slot " + name, () -> {
                    var source = context.getSource();
                    var admin = manager(source).mapAdmin();
                    var player = source.getPlayerOrException();
                    int index = IntegerArgumentType.getInteger(context, "index");
                    double radius = DoubleArgumentType.getDouble(context, "radius");
                    if (house) admin.setSlotHouse(player, index, radius);
                    else admin.setSlotSeat(player, index, radius);
                    send(source, "Updated slot " + name + ".");
                }))));
        return root;
    }

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> slotPositionClearCommand(
        String name, boolean house) {
        return Commands.literal(name).then(Commands.argument("index", IntegerArgumentType.integer(0))
            .suggests(house ? MapCommandSupport::slotsWithHouse : MapCommandSupport::slotsWithSeat)
            .executes(context -> execute(context, "Clear slot position", () -> {
                var source = context.getSource();
                var admin = manager(source).mapAdmin();
                int index = IntegerArgumentType.getInteger(context, "index");
                if (house) admin.clearSlotHouse(source.getPlayerOrException(), index);
                else admin.clearSlotSeat(source.getPlayerOrException(), index);
                send(source, "Cleared slot " + (house ? "house" : "seat") + ".");
            })));
    }

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> positionCommand(
        String name, PositionAction action) {
        return Commands.literal(name)
            .then(Commands.argument("radius", DoubleArgumentType.doubleArg(0.1))
                .executes(context -> execute(context, "Set " + name + " position", () -> {
                    var source = context.getSource();
                    action.run(manager(source), source.getPlayerOrException(),
                        DoubleArgumentType.getDouble(context, "radius"));
                    send(source, "Updated " + name + " position.");
                })));
    }

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> positionListCommand(
        String name, PositionAction add, ClearAction clear, IndexedPositionAction set, RemovePositionAction remove) {
        var root = Commands.literal(name).requires(CommandAvailability::adminCanUseEditor);
        root.then(Commands.literal("add").then(Commands.argument("radius", DoubleArgumentType.doubleArg(0.1))
            .executes(context -> execute(context, "Add " + name + " position", () -> {
                var source = context.getSource();
                add.run(manager(source), source.getPlayerOrException(),
                    DoubleArgumentType.getDouble(context, "radius"));
                send(source, "Added " + name + " position.");
            }))));
        root.then(Commands.literal("list").executes(context -> execute(context, "List " + name + " positions", () ->
            showDraftPositions(context.getSource(), context.getSource().getPlayerOrException(), name))));
        root.then(Commands.literal("set").then(Commands.argument("index", IntegerArgumentType.integer(0))
            .suggests(MapCommandSupport::executionIndices)
            .then(Commands.argument("radius", DoubleArgumentType.doubleArg(0.1))
                .executes(context -> execute(context, "Set " + name + " position", () -> {
                    var source = context.getSource();
                    set.run(manager(source), source.getPlayerOrException(),
                        IntegerArgumentType.getInteger(context, "index"),
                        DoubleArgumentType.getDouble(context, "radius"));
                    send(source, "Updated " + name + " position #"
                        + IntegerArgumentType.getInteger(context, "index") + ".");
                })))));
        root.then(Commands.literal("remove").then(Commands.argument("index", IntegerArgumentType.integer(0))
            .suggests(MapCommandSupport::executionIndices)
            .executes(context -> execute(context, "Remove " + name + " position", () -> {
                var source = context.getSource();
                remove.run(manager(source), source.getPlayerOrException(),
                    IntegerArgumentType.getInteger(context, "index"));
                send(source, "Removed " + name + " position #"
                    + IntegerArgumentType.getInteger(context, "index") + ".");
            }))));
        root.then(Commands.literal("clear").executes(context -> execute(context, "Clear " + name + " positions", () -> {
            var source = context.getSource();
            clear.run(manager(source), source.getPlayerOrException());
            send(source, "Cleared " + name + " positions.");
        })));
        return root;
    }

    static net.methanium.veiled.map.MapDraft suggestionDraft(
            CommandContext<CommandSourceStack> context) {
        if (!(context.getSource().getEntity() instanceof ServerPlayer player)) return null;
        return manager(context.getSource()).mapAdmin().findDraft(player.getUUID());
    }

    static CompletableFuture<Suggestions> slotIndices(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        var draft = suggestionDraft(context);
        if (draft == null) return builder.buildFuture();
        for (int index = 0; index < draft.playerSlots().size(); index++) {
            PlayerSlot slot = draft.playerSlots().get(index);
            String suggestion = Integer.toString(index);
            if (CommandSuggestions.matches(builder, suggestion)) {
                builder.suggest(suggestion, net.minecraft.network.chat.Component.literal(
                    "house=" + (slot.house() == null ? "missing" : "set")
                        + ", seat=" + (slot.meetingSeat() == null ? "missing" : "set")));
            }
        }
        return builder.buildFuture();
    }

    static CompletableFuture<Suggestions> slotsWithHouse(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        var draft = suggestionDraft(context);
        if (draft == null) return builder.buildFuture();
        return CommandSuggestions.suggest(builder,
            java.util.stream.IntStream.range(0, draft.playerSlots().size())
                .filter(index -> draft.playerSlots().get(index).house() != null)
                .mapToObj(Integer::toString));
    }

    static CompletableFuture<Suggestions> slotsWithSeat(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        var draft = suggestionDraft(context);
        if (draft == null) return builder.buildFuture();
        return CommandSuggestions.suggest(builder,
            java.util.stream.IntStream.range(0, draft.playerSlots().size())
                .filter(index -> draft.playerSlots().get(index).meetingSeat() != null)
                .mapToObj(Integer::toString));
    }

    static CompletableFuture<Suggestions> slotMoveTargets(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        var draft = suggestionDraft(context);
        if (draft == null) return builder.buildFuture();
        int from = IntegerArgumentType.getInteger(context, "from");
        return CommandSuggestions.suggest(builder,
            java.util.stream.IntStream.range(0, draft.playerSlots().size())
                .filter(index -> index != from).mapToObj(Integer::toString));
    }

    static CompletableFuture<Suggestions> executionIndices(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        var draft = suggestionDraft(context);
        if (draft == null) return builder.buildFuture();
        return CommandSuggestions.suggest(builder,
            java.util.stream.IntStream.range(0, draft.executionPositions().size()).mapToObj(Integer::toString));
    }

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> mapSettingsCommands() {
        return Commands.literal("settings").requires(CommandAvailability::adminCanUseEditor)
            .then(Commands.literal("show").executes(context -> execute(context, "Show map settings", () -> {
                var source = context.getSource();
                var draft = manager(source).mapAdmin().draft(source.getPlayerOrException().getUUID());
                if (draft == null) throw new IllegalArgumentException("No map edit in progress");
                send(source, formattedGameConfig(draft.gameDefaults()));
            })))
            .then(Commands.literal("set").then(Commands.argument("setting", StringArgumentType.word())
                .suggests(MapCommandSupport::suggestGameSettings)
                .then(Commands.argument("value", StringArgumentType.word())
                    .suggests(MapCommandSupport::suggestCurrentMapSettingValue)
                    .executes(context -> execute(context,
                    "Set map game default", () -> {
                        var source = context.getSource();
                        GameSettingKey key = GameSettingKey.require(StringArgumentType.getString(context, "setting"));
                        manager(source).setMapGameDefault(source.getPlayerOrException(), key,
                            StringArgumentType.getString(context, "value"));
                        send(source, "Updated map setting '" + key.id() + "'.");
                    })))));
    }

    private static CompletableFuture<Suggestions> suggestGameSettings(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        return CommandSuggestions.suggest(builder,
            java.util.Arrays.stream(GameSettingKey.values()).map(GameSettingKey::id));
    }

    private static CompletableFuture<Suggestions> suggestCurrentMapSettingValue(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        try {
            ServerPlayer player = context.getSource().getPlayerOrException();
            var draft = manager(context.getSource()).mapAdmin().findDraft(player.getUUID());
            if (draft == null) return builder.buildFuture();
            GameSettingKey key = GameSettingKey.require(StringArgumentType.getString(context, "setting"));
            String value = key.inputValue(key.value(draft.gameDefaults()));
            if (CommandSuggestions.matches(builder, value)) {
                builder.suggest(value, net.minecraft.network.chat.Component.literal("current map default"));
            }
        } catch (Exception ignored) {
            // The setting argument may not name a valid key yet.
        }
        return builder.buildFuture();
    }

    static CompletableFuture<Suggestions> suggestMapIds(
        CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        manager(context.getSource()).maps().all().stream().filter(map ->
            CommandSuggestions.matches(builder, map.id())).forEach(map -> builder.suggest(map.id(),
                net.minecraft.network.chat.Component.literal(map.displayName() + " | slots: " + map.capacity())));
        return builder.buildFuture();
    }

    static CompletableFuture<Suggestions> suggestMapsToSelect(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        GameManager manager = manager(context.getSource());
        String current = manager.waitingConfig().mapId();
        manager.maps().all().stream().filter(map -> !map.id().equals(current))
            .filter(map -> CommandSuggestions.matches(builder, map.id()))
            .forEach(map -> builder.suggest(map.id(), net.minecraft.network.chat.Component.literal(
                map.displayName() + " | slots: " + map.capacity())));
        return builder.buildFuture();
    }

    static CompletableFuture<Suggestions> suggestCloneSourceIds(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        GameManager manager = manager(context.getSource());
        manager.maps().all().stream().filter(manager::hasUsableMapWorld)
            .filter(map -> CommandSuggestions.matches(builder, map.id()))
            .forEach(map -> builder.suggest(map.id(), net.minecraft.network.chat.Component.literal(
                map.displayName() + " | slots: " + map.capacity())));
        return builder.buildFuture();
    }

    static CompletableFuture<Suggestions> suggestLoadedDimensions(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        return CommandSuggestions.suggest(builder,
            java.util.stream.StreamSupport.stream(
                context.getSource().getServer().getAllLevels().spliterator(), false)
                .map(level -> level.dimension().identifier().toString()));
    }

    static CompletableFuture<Suggestions> suggestImportDirectories(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        var gameDir = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir();
        try (var entries = java.nio.file.Files.list(gameDir)) {
            return CommandSuggestions.suggest(builder, entries
                .filter(java.nio.file.Files::isDirectory)
                .filter(path -> java.nio.file.Files.exists(path.resolve("level.dat")))
                .map(gameDir::relativize)
                .map(java.nio.file.Path::toString).toList().stream());
        } catch (java.io.IOException exception) {
            return builder.buildFuture();
        }
    }

    static CompletableFuture<Suggestions> suggestLegacyMapIds(
        CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        return CommandSuggestions.suggest(builder,
            manager(context.getSource()).maps().legacyMaps().stream().map(MapDefinition::id));
    }

    static int validateMap(CommandContext<CommandSourceStack> context, Integer requestedPlayers) {
        return execute(context, "Validate map", () -> {
            GameManager manager = manager(context.getSource());
            String id = StringArgumentType.getString(context, "id");
            MapDefinition map = manager.maps().get(id);
            if (map == null) throw new IllegalArgumentException("Unknown map '" + id + "'. Available maps: "
                + manager.maps().all().stream().map(MapDefinition::id).sorted().toList());
            int playerCount = requestedPlayers == null ? 0 : requestedPlayers;
            var report = manager.analyzeMap(map, playerCount).validation();
            if (report.valid()) {
                send(context.getSource(), requestedPlayers == null
                    ? "Map '" + id + "' definition is valid. Capacity: " + mapCapacity(map) + "."
                    : "Map '" + id + "' is valid for " + playerCount + " players. Capacity: "
                        + mapCapacity(map) + ".");
                return;
            }
            var errors = report.issues().stream().map(issue -> "Map '" + id + "': " + issue.message()).toList();
            throw new net.methanium.veiled.server.VeiledOperationException(errors);
        });
    }

    static int showDraft(CommandSourceStack source, ServerPlayer player) {
        var status = manager(source).mapAdmin().status(player.getUUID());
        if (status == null) throw new net.methanium.veiled.server.VeiledOperationException("No map edit in progress.");
        MapDefinition draft = status.definition();
        long errors = status.validation().issues().stream()
            .filter(issue -> issue.severity() == net.methanium.veiled.map.validation.IssueSeverity.ERROR).count();
        long warnings = status.validation().issues().stream()
            .filter(issue -> issue.severity() == net.methanium.veiled.map.validation.IssueSeverity.WARNING).count();
        send(source, List.of(
            "Draft: " + draft.id() + " (" + draft.displayName() + ")",
            "Template: " + draft.worldTemplateId(),
            "Editor revision: " + status.editorRevision(),
            "Dirty: " + status.dirty(),
            "Undo: " + status.canUndo() + ", redo: " + status.canRedo(),
            "Play area: " + (draft.playArea() == null ? "missing" : draft.playArea().radius()),
            "Day: " + regionState(draft.daySpawn()),
            "Player slots: " + draft.playerSlots().size(),
            "Execution positions: " + draft.executionPositions().size(),
            "Validation: " + errors + " error(s), " + warnings + " warning(s)"));
        return 1;
    }

    static void validateDraft(CommandSourceStack source, ServerPlayer player) {
        var report = manager(source).mapAdmin().status(player.getUUID()).validation();
        if (report.issues().isEmpty()) {
            send(source, "Map draft has no validation issues.");
            return;
        }
        for (var issue : report.issues()) {
            send(source, issue.severity() + " " + issue.path() + ": " + issue.message());
        }
    }

    static void showSlots(CommandSourceStack source, MapDefinition definition) {
        List<PlayerSlot> slots = definition.playerSlots();
        if (slots.isEmpty()) {
            send(source, "No player slots have been defined.");
            return;
        }
        for (int index = 0; index < slots.size(); index++) {
            PlayerSlot slot = slots.get(index);
            send(source, "Slot " + index + " | house: " + formatRegion(slot.house())
                + " | seat: " + formatRegion(slot.meetingSeat()));
        }
    }

    private static String formatRegion(PositionRegion region) {
        if (region == null) return "missing";
        return String.format(java.util.Locale.ROOT, "%.1f %.1f %.1f r=%.1f",
            region.x(), region.y(), region.z(), region.radius());
    }

    private static int showDraftPositions(CommandSourceStack source, ServerPlayer player, String kind) {
        var draft = manager(source).mapAdmin().draft(player.getUUID());
        if (draft == null) throw new IllegalArgumentException("No map edit in progress");
        List<PositionRegion> positions = switch (kind) {
            case "house" -> draft.playerSlots().stream().map(PlayerSlot::house).toList();
            case "seat" -> draft.playerSlots().stream().map(PlayerSlot::meetingSeat).toList();
            case "execution" -> draft.executionPositions();
            default -> throw new IllegalArgumentException("Unknown position kind: " + kind);
        };
        if (positions.isEmpty()) send(source, kind + " positions: none");
        else {
            List<String> lines = new ArrayList<>();
            for (int index = 0; index < positions.size(); index++) {
                lines.add("#" + index + ": " + regionState(positions.get(index)));
            }
            send(source, lines);
        }
        return 1;
    }

    private static int mapCapacity(MapDefinition map) {
        return map.capacity();
    }

    static int showMapInfo(CommandSourceStack source, MapDefinition map) {
        if (map == null) throw new IllegalArgumentException("Map not found or no map selected.");
        List<String> lines = new ArrayList<>();
        lines.add("Map: " + map.id());
        lines.add("Display name: " + map.displayName());
        lines.add("World template: " + map.worldTemplateId());
        lines.add("Play area radius: " + (map.playArea() == null ? "missing" : map.playArea().radius()));
        lines.add("Day spawn: " + regionState(map.daySpawn()));
        lines.add("Player slots: " + map.playerSlots().size());
        lines.add("Execution positions: " + size(map.executionPositions()));
        lines.add("Player capacity: " + mapCapacity(map));
        lines.add("Game defaults:");
        lines.addAll(formattedGameConfig(map.gameDefaults()));
        send(source, lines);
        return 1;
    }

    private static List<String> formattedGameConfig(net.methanium.veiled.config.GameConfig config) {
        return java.util.Arrays.stream(GameSettingKey.values())
            .map(key -> key.id() + "=" + key.format(key.value(config))).toList();
    }

    private static int execute(CommandContext<CommandSourceStack> context, String action, CommandAction command) {
        return CommandRunner.run(context, action, command::run);
    }

    static GameManager manager(CommandSourceStack source) {
        return ServerRuntime.get(source.getServer());
    }

    private static void send(CommandSourceStack source, String message) {
        CommandOutput.send(source, message);
    }

    private static void send(CommandSourceStack source, List<String> lines) {
        send(source, String.join("\n", lines));
    }

    private static String regionState(PositionRegion region) {
        return region == null ? "missing" : "@ "
            + region.x() + ", " + region.y() + ", " + region.z()
            + " radius=" + region.radius();
    }

    private static int size(List<?> values) {
        return values == null ? 0 : values.size();
    }

    @FunctionalInterface
    interface PositionAction {
        void run(GameManager manager, ServerPlayer player, double radius);
    }

    @FunctionalInterface
    interface ClearAction {
        void run(GameManager manager, ServerPlayer player);
    }

    @FunctionalInterface
    interface IndexedPositionAction {
        void run(GameManager manager, ServerPlayer player, int index, double radius);
    }

    @FunctionalInterface
    interface RemovePositionAction {
        void run(GameManager manager, ServerPlayer player, int index);
    }

    @FunctionalInterface
    private interface CommandAction {
        void run() throws Exception;
    }

}
