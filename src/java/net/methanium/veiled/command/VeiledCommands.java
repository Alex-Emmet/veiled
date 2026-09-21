package net.methanium.veiled.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.config.PresetRegistry;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.MapValidator;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.GameStartException;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public final class VeiledCommands {
    private VeiledCommands() {}

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
            register(dispatcher));
    }

    private static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("veiled")
            .requires(Commands.hasPermission(Commands.LEVEL_MODERATORS))
            .then(infoCommands())
            .then(playerCommands())
            .then(presetCommands())
            .then(mapCommands())
            .then(configCommands())
            .then(Commands.literal("check").executes(context -> execute(context, "Check game", () -> {
                GameManager manager = manager(context.getSource());
                List<String> errors = manager.startErrors();
                if (errors.isEmpty()) {
                    send(context.getSource(), "Game is ready to start with "
                        + manager.registeredPlayers().size() + " players.");
                } else {
                    errors.forEach(error -> context.getSource().sendFailure(Component.literal("Check: " + error)));
                    throw new CommandFailure();
                }
            })))
            .then(Commands.literal("start").executes(context -> execute(context, "Start game", () -> {
                GameManager manager = manager(context.getSource());
                manager.startGame();
                context.getSource().sendSuccess(() -> Component.literal("Veiled started with "
                    + manager.registeredPlayers().size() + " players."), true);
            })))
            .then(Commands.literal("stop").executes(context -> execute(context, "Stop game", () -> {
                GameManager manager = manager(context.getSource());
                manager.stopGame();
                context.getSource().sendSuccess(() -> Component.literal("Veiled stopped."), true);
            })))
            .then(Commands.literal("storyteller")
                .then(Commands.literal("tinker-kill")
                    .then(Commands.argument("player", StringArgumentType.word())
                        .executes(context -> execute(context, "Kill Tinker", () ->
                            manager(context.getSource()).killTinker(UUID.fromString(
                                StringArgumentType.getString(context, "player")))))))));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> infoCommands() {
        return Commands.literal("info")
            .executes(context -> execute(context, "Show game info", () -> showGameInfo(context.getSource())))
            .then(Commands.literal("game").executes(context -> execute(context, "Show game info", () -> showGameInfo(context.getSource()))))
            .then(Commands.literal("players").executes(context -> execute(context, "Show player info", () -> showPlayers(context.getSource()))))
            .then(Commands.literal("player")
                .then(Commands.argument("player", EntityArgument.player())
                    .executes(context -> execute(context, "Show player info", () -> showPlayerInfo(
                        context.getSource(), EntityArgument.getPlayer(context, "player"))))))
            .then(Commands.literal("preset")
                .executes(context -> execute(context, "Show preset info", () -> showPresetInfo(
                    context.getSource(), manager(context.getSource()).waitingConfig().presetId())))
                .then(Commands.argument("id", StringArgumentType.word()).suggests(VeiledCommands::suggestPresetIds)
                    .executes(context -> execute(context, "Show preset info", () -> showPresetInfo(
                        context.getSource(), StringArgumentType.getString(context, "id"))))))
            .then(Commands.literal("map")
                .executes(context -> execute(context, "Show map info", () -> showMapInfo(
                    context.getSource(), manager(context.getSource()).maps().selected())))
                .then(Commands.argument("id", StringArgumentType.word()).suggests(VeiledCommands::suggestMapIds)
                    .executes(context -> execute(context, "Show map info", () -> showMapInfo(
                        context.getSource(), manager(context.getSource()).maps().get(
                            StringArgumentType.getString(context, "id")))))))
            .then(Commands.literal("config").executes(context -> execute(context, "Show config info", () ->
                showConfigInfo(context.getSource()))));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> playerCommands() {
        return Commands.literal("player")
            .then(Commands.literal("add")
                .executes(context -> registerPlayer(context, context.getSource().getPlayerOrException()))
                .then(Commands.argument("player", EntityArgument.player())
                    .executes(context -> registerPlayer(context, EntityArgument.getPlayer(context, "player")))))
            .then(Commands.literal("remove")
                .executes(context -> unregisterPlayer(context, context.getSource().getPlayerOrException()))
                .then(Commands.argument("player", StringArgumentType.word()).suggests(VeiledCommands::suggestRegisteredPlayers)
                    .executes(VeiledCommands::unregisterRegisteredPlayer)))
            .then(Commands.literal("list").executes(context -> showPlayers(context.getSource())));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> presetCommands() {
        return Commands.literal("preset")
            .then(Commands.literal("select")
                .then(Commands.argument("id", StringArgumentType.word()).suggests(VeiledCommands::suggestPresetIds)
                    .executes(context -> execute(context, "Select preset", () -> {
                        String id = StringArgumentType.getString(context, "id");
                        manager(context.getSource()).selectPreset(id);
                        context.getSource().sendSuccess(() -> Component.literal("Selected preset '" + id + "'."), true);
                    }))))
            .then(Commands.literal("list").executes(context -> {
                send(context.getSource(), "Presets: " + PresetRegistry.all().stream()
                    .map(ArchetypePreset::id).sorted().toList());
                return 1;
            }));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> mapCommands() {
        return Commands.literal("map")
            .then(Commands.literal("select")
                .then(Commands.argument("id", StringArgumentType.word()).suggests(VeiledCommands::suggestMapIds)
                    .executes(context -> execute(context, "Select map", () -> {
                        String id = StringArgumentType.getString(context, "id");
                        manager(context.getSource()).selectMap(id);
                        context.getSource().sendSuccess(() -> Component.literal("Selected map '" + id + "'."), true);
                    }))))
            .then(Commands.literal("list").executes(context -> {
                send(context.getSource(), "Maps: " + manager(context.getSource()).maps().all().keySet().stream().sorted().toList());
                return 1;
            }))
            .then(Commands.literal("goto")
                .then(Commands.argument("id", StringArgumentType.word()).suggests(VeiledCommands::suggestMapIds)
                    .executes(context -> execute(context, "Go to map", () -> {
                        var source = context.getSource();
                        manager(source).gotoMap(source.getPlayerOrException().getUUID(),
                            StringArgumentType.getString(context, "id"));
                    }))))
            .then(Commands.literal("validate")
                .then(Commands.argument("id", StringArgumentType.word()).suggests(VeiledCommands::suggestMapIds)
                    .executes(context -> validateMap(context, null))
                    .then(Commands.argument("players", IntegerArgumentType.integer(0))
                        .executes(context -> validateMap(context,
                            IntegerArgumentType.getInteger(context, "players"))))))
            .then(Commands.literal("create")
                .then(Commands.argument("id", StringArgumentType.word()).suggests(VeiledCommands::suggestMapIds)
                    .then(Commands.argument("radius", DoubleArgumentType.doubleArg(0.1))
                        .executes(context -> execute(context, "Create map", () -> {
                            var source = context.getSource();
                            manager(source).maps().editor().createMap(source.getPlayerOrException(),
                                StringArgumentType.getString(context, "id"),
                                DoubleArgumentType.getDouble(context, "radius"));
                            source.sendSuccess(() -> Component.literal("Map edit started."), true);
                        })))))
            .then(Commands.literal("edit")
                .then(Commands.literal("status")
                    .executes(context -> execute(context, "Show map draft", () ->
                        showDraft(context.getSource(), context.getSource().getPlayerOrException()))))
                .then(Commands.argument("id", StringArgumentType.word()).suggests(VeiledCommands::suggestMapIds)
                    .executes(context -> execute(context, "Edit map", () -> {
                        var source = context.getSource();
                        manager(source).maps().editor().editMap(source.getPlayerOrException(),
                            StringArgumentType.getString(context, "id"));
                        source.sendSuccess(() -> Component.literal("Map edit started."), true);
                    }))))
            .then(Commands.literal("cancel").executes(context -> execute(context, "Cancel map edit", () -> {
                var source = context.getSource();
                manager(source).maps().editor().cancel(source.getPlayerOrException());
                send(source, "Map edit cancelled.");
            })))
            .then(Commands.literal("save").executes(context -> execute(context, "Save map", () -> {
                manager(context.getSource()).maps().editor().save(context.getSource().getPlayerOrException());
                context.getSource().sendSuccess(() -> Component.literal("Map saved."), true);
            })))
            .then(mapPositionCommands())
            .then(positionListCommand("house", (manager, player, radius) -> manager.maps().editor().addHouse(player, radius),
                (manager, player) -> manager.maps().editor().clearHouses(player),
                (manager, player, index, radius) -> manager.maps().editor().setHouse(player, index, radius),
                (manager, player, index) -> manager.maps().editor().removeHouse(player, index)))
            .then(positionListCommand("seat", (manager, player, radius) -> manager.maps().editor().addMeetingSeat(player, radius),
                (manager, player) -> manager.maps().editor().clearMeetingSeats(player),
                (manager, player, index, radius) -> manager.maps().editor().setMeetingSeat(player, index, radius),
                (manager, player, index) -> manager.maps().editor().removeMeetingSeat(player, index)))
            .then(positionListCommand("execution", (manager, player, radius) -> manager.maps().editor().addExecutionPosition(player, radius),
                (manager, player) -> manager.maps().editor().clearExecutionPositions(player),
                (manager, player, index, radius) -> manager.maps().editor().setExecutionPosition(player, index, radius),
                (manager, player, index) -> manager.maps().editor().removeExecutionPosition(player, index)));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> mapPositionCommands() {
        return Commands.literal("set")
            .then(Commands.literal("name")
                .then(Commands.argument("name", StringArgumentType.greedyString())
                    .executes(context -> execute(context, "Set map name", () -> {
                        var source = context.getSource();
                        manager(source).maps().editor().setDisplayName(
                            source.getPlayerOrException(), StringArgumentType.getString(context, "name"));
                        send(source, "Map draft name updated.");
                    }))))
            .then(Commands.literal("radius")
                .then(Commands.argument("radius", DoubleArgumentType.doubleArg(0.1))
                    .executes(context -> execute(context, "Set map radius", () -> {
                        var source = context.getSource();
                        manager(source).maps().editor().setMapRadius(
                            source.getPlayerOrException(), DoubleArgumentType.getDouble(context, "radius"));
                        send(source, "Map draft radius updated.");
                    }))))
            .then(positionCommand("waiting", (manager, player, radius) -> manager.maps().editor().setWaitingSpawn(player, radius)))
            .then(positionCommand("day", (manager, player, radius) -> manager.maps().editor().setDaySpawn(player, radius)))
            .then(positionCommand("candidate", (manager, player, radius) -> manager.maps().editor().setCandidateBlock(player, radius)));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> positionCommand(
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

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> positionListCommand(
        String name, PositionAction add, ClearAction clear, IndexedPositionAction set, RemovePositionAction remove) {
        var root = Commands.literal(name);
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

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> configCommands() {
        return Commands.literal("config")
            .then(Commands.literal("reload").executes(context -> execute(context, "Reload config", () -> {
                manager(context.getSource()).reloadConfig();
                context.getSource().sendSuccess(() -> Component.literal("Configuration reloaded."), true);
            })))
            .then(Commands.literal("save").executes(context -> execute(context, "Save config", () -> {
                manager(context.getSource()).saveConfig();
                context.getSource().sendSuccess(() -> Component.literal("Configuration saved."), true);
            })))
            .then(Commands.literal("show").executes(context -> execute(context, "Show config info", () ->
                showConfigInfo(context.getSource()))));
    }

    private static int registerPlayer(CommandContext<CommandSourceStack> context, ServerPlayer player)
        throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        return execute(context, "Register player", () -> {
            GameManager manager = manager(context.getSource());
            boolean alreadyRegistered = manager.registeredPlayers().contains(player.getUUID());
            manager.registerPlayer(player.getUUID());
            context.getSource().sendSuccess(() -> Component.literal(alreadyRegistered
                ? player.getName().getString() + " is already registered."
                : "Registered " + player.getName().getString() + "."), true);
        });
    }

    private static int unregisterPlayer(CommandContext<CommandSourceStack> context, ServerPlayer player)
        throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        return execute(context, "Unregister player", () -> {
            GameManager manager = manager(context.getSource());
            boolean registered = manager.registeredPlayers().contains(player.getUUID());
            manager.unregisterPlayer(player.getUUID());
            context.getSource().sendSuccess(() -> Component.literal(registered
                ? "Unregistered " + player.getName().getString() + "."
                : player.getName().getString() + " was not registered."), true);
        });
    }

    private static int unregisterRegisteredPlayer(CommandContext<CommandSourceStack> context)
        throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        return execute(context, "Unregister player", () -> {
            GameManager manager = manager(context.getSource());
            String value = StringArgumentType.getString(context, "player");
            UUID id;
            try {
                id = UUID.fromString(value);
            } catch (IllegalArgumentException ignored) {
                id = manager.registeredPlayers().stream()
                    .filter(candidate -> playerName(context.getSource(), candidate).equalsIgnoreCase(value))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Unknown registered player: " + value));
            }
            UUID resolvedId = id;
            boolean registered = manager.registeredPlayers().contains(resolvedId);
            manager.unregisterPlayer(resolvedId);
            context.getSource().sendSuccess(() -> Component.literal(registered
                ? "Unregistered " + playerName(context.getSource(), resolvedId) + "."
                : "Player " + value + " was not registered."), true);
        });
    }

    private static CompletableFuture<Suggestions> suggestMapIds(
        CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        manager(context.getSource()).maps().all().keySet().forEach(builder::suggest);
        return builder.buildFuture();
    }

    private static CompletableFuture<Suggestions> suggestPresetIds(
        CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        PresetRegistry.all().stream().map(ArchetypePreset::id).forEach(builder::suggest);
        return builder.buildFuture();
    }

    private static CompletableFuture<Suggestions> suggestRegisteredPlayers(
        CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        GameManager manager = manager(context.getSource());
        manager.registeredPlayers().forEach(id -> {
            builder.suggest(id.toString());
            String name = playerName(context.getSource(), id);
            if (!name.equals(id.toString())) builder.suggest(name);
        });
        return builder.buildFuture();
    }

    private static int validateMap(CommandContext<CommandSourceStack> context, Integer requestedPlayers) {
        return execute(context, "Validate map", () -> {
            GameManager manager = manager(context.getSource());
            String id = StringArgumentType.getString(context, "id");
            MapDefinition map = manager.maps().get(id);
            if (map == null) throw new IllegalArgumentException("Unknown map '" + id + "'. Available maps: "
                + manager.maps().all().keySet().stream().sorted().toList());
            int playerCount = requestedPlayers == null ? 0 : requestedPlayers;
            var errors = new MapValidator().validateMatch(context.getSource().getServer(), map,
                playerCount, manager.waitingConfig().gameConfig());
            if (errors.isEmpty()) {
                send(context.getSource(), requestedPlayers == null
                    ? "Map '" + id + "' definition is valid. Capacity: " + mapCapacity(map) + "."
                    : "Map '" + id + "' is valid for " + playerCount + " players. Capacity: "
                        + mapCapacity(map) + ".");
                return;
            }
            errors.forEach(error -> context.getSource().sendFailure(Component.literal("Map '" + id + "': " + error)));
            throw new CommandFailure();
        });
    }

    private static int showDraft(CommandSourceStack source, ServerPlayer player) {
        var draft = manager(source).maps().editor().editing(player.getUUID());
        if (draft == null) throw new IllegalArgumentException("No map edit in progress");
        send(source, List.of(
            "Draft: " + draft.id() + " (" + draft.displayName() + ")",
            "Level: " + draft.levelId() + ", radius: " + draft.mapRadius(),
            "Waiting: " + regionState(draft.waitingSpawn()),
            "Day: " + regionState(draft.daySpawn()),
            "Candidate: " + regionState(draft.candidateBlock()),
            "Houses: " + draft.houses().size(),
            "Meeting seats: " + draft.meetingSeats().size(),
            "Execution positions: " + draft.executionPositions().size()));
        return 1;
    }

    private static int showDraftPositions(CommandSourceStack source, ServerPlayer player, String kind) {
        var draft = manager(source).maps().editor().editing(player.getUUID());
        if (draft == null) throw new IllegalArgumentException("No map edit in progress");
        List<PositionRegion> positions = switch (kind) {
            case "house" -> draft.houses();
            case "seat" -> draft.meetingSeats();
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
        return Math.min(size(map.houses()), size(map.meetingSeats()));
    }

    private static int showGameInfo(CommandSourceStack source) {
        GameManager manager = manager(source);
        List<String> lines = new ArrayList<>();
        lines.add("State: " + manager.state());
        lines.add("Registered players: " + manager.registeredPlayers().size());
        lines.add("Online players: " + source.getServer().getPlayerList().getPlayers().size());
        lines.add("Preset: " + valueOrNone(manager.waitingConfig().presetId()));
        lines.add("Map: " + (manager.maps().selected() == null ? "none" : manager.maps().selected().id()));
        if (manager.maps().selected() != null) {
            lines.add("Map capacity: " + mapCapacity(manager.maps().selected()));
        }
        GameSession session = manager.session();
        if (session != null) {
            lines.add("Phase: " + session.phase());
            lines.add("Round: " + session.round());
            lines.add("Tick: " + session.currentTick());
            lines.add("Phase ticks remaining: " + session.phaseTicksRemaining());
            lines.add("Alive players: " + session.players().stream().filter(player -> player.alive()).count());
        }
        send(source, lines);
        return 1;
    }

    private static int showPlayers(CommandSourceStack source) {
        GameManager manager = manager(source);
        List<String> lines = new ArrayList<>();
        lines.add("Registered players (" + manager.registeredPlayers().size() + "):");
        manager.registeredPlayers().stream()
            .sorted(Comparator.comparing(id -> playerName(source, id)))
            .forEach(id -> lines.add("- " + playerName(source, id) + " [" + id + "] ["
                + (source.getServer().getPlayerList().getPlayer(id) == null ? "offline" : "online") + "]"));
        if (manager.registeredPlayers().isEmpty()) lines.add("- none");
        send(source, lines);
        return 1;
    }

    private static int showPlayerInfo(CommandSourceStack source, ServerPlayer target) {
        GameManager manager = manager(source);
        UUID id = target.getUUID();
        List<String> lines = new ArrayList<>();
        lines.add("Name: " + target.getName().getString());
        lines.add("UUID: " + id);
        lines.add("Game mode: " + target.gameMode());
        lines.add("Registered: " + manager.registeredPlayers().contains(id));
        GameSession session = manager.session();
        if (session != null && session.findPlayer(id) != null) {
            var player = session.findPlayer(id);
            lines.add("Connected: " + player.connected());
            lines.add("Alive: " + player.alive());
            lines.add("Seat: " + player.seatIndex());
            lines.add("House: " + player.houseIndex());
            lines.add("Role: " + (player.role() == null ? "none" : player.role().definition().id()));
            lines.add("Night ready: " + player.nightReady());
        }
        send(source, lines);
        return 1;
    }

    private static int showPresetInfo(CommandSourceStack source, String id) {
        ArchetypePreset preset = PresetRegistry.get(id);
        List<String> lines = new ArrayList<>();
        lines.add("Preset: " + preset.id());
        lines.add("Supported player counts: " + preset.countsByPlayerCount().entrySet().stream()
            .sorted(java.util.Map.Entry.comparingByKey())
            .map(entry -> entry.getKey() + "=" + entry.getValue())
            .toList());
        lines.add("Possible roles (" + preset.possibleRoleIds().size() + "): "
            + preset.possibleRoleIds().stream().sorted().toList());
        send(source, lines);
        return 1;
    }

    private static int showMapInfo(CommandSourceStack source, MapDefinition map) {
        if (map == null) throw new IllegalArgumentException("Map not found or no map selected.");
        List<String> lines = new ArrayList<>();
        lines.add("Map: " + map.id());
        lines.add("Display name: " + map.displayName());
        lines.add("Level: " + map.levelId());
        lines.add("Radius: " + map.mapRadius());
        lines.add("Waiting spawn: " + regionState(map.waitingSpawn()));
        lines.add("Day spawn: " + regionState(map.daySpawn()));
        lines.add("Candidate block: " + regionState(map.candidateBlock()));
        lines.add("Houses: " + size(map.houses()));
        lines.add("Meeting seats: " + size(map.meetingSeats()));
        lines.add("Execution positions: " + size(map.executionPositions()));
        lines.add("Player capacity: " + mapCapacity(map));
        send(source, lines);
        return 1;
    }

    private static int showConfigInfo(CommandSourceStack source) {
        var config = manager(source).waitingConfig().gameConfig();
        send(source, List.of(
            "Game configuration:",
            "morningTicks=" + config.morningTicks() + ", freeDayTicks=" + config.freeDayTicks(),
            "meetingPositioningTicks=" + config.meetingPositioningTicks() + ", meetingTicks=" + config.meetingTicks(),
            "postNominationMinimumTicks=" + config.postNominationMinimumTicks()
                + ", voterTurnMinTicks=" + config.voterTurnMinTicks()
                + ", voterTurnMaxTicks=" + config.voterTurnMaxTicks(),
            "eveningTicks=" + config.eveningTicks() + ", returnHomeTicks=" + config.returnHomeTicks(),
            "positionGraceTicks=" + config.positionGraceTicks() + ", positionPullTicks=" + config.positionPullTicks()
                + ", pullStrength=" + config.pullStrength(),
            "nightMinimumTicks=" + config.nightMinimumTicks() + ", nightMaximumTicks=" + config.nightMaximumTicks(),
            "configuredExecutionSlots=" + config.configuredExecutionSlots() + ", deadYesVoteLimit=" + config.deadYesVoteLimit(),
            "instigatorSafeClaimCount=" + config.instigatorSafeClaimCount() + ", gameEndTicks=" + config.gameEndTicks(),
            "nominationDelayTicks=" + config.nominationDelayTicks() + ", executionIntervalTicks=" + config.executionIntervalTicks(),
            "nightResolutionPromptTicks=" + config.nightResolutionPromptTicks()));
        return 1;
    }

    private static int execute(CommandContext<CommandSourceStack> context, String action, CommandAction command) {
        try {
            command.run();
            return 1;
        } catch (GameStartException exception) {
            exception.errors().forEach(error -> context.getSource().sendFailure(Component.literal(action + ": " + error)));
            return 0;
        } catch (CommandFailure exception) {
            return 0;
        } catch (RuntimeException exception) {
            if (!(exception instanceof IllegalArgumentException)
                    && !(exception instanceof IllegalStateException)) {
                Veiled.LOGGER.error("Veiled command failed: {}", action, exception);
            }
            String message = exception.getMessage();
            context.getSource().sendFailure(Component.literal(action + " failed: "
                + (message == null || message.isBlank() ? exception.getClass().getSimpleName() : message)));
            return 0;
        } catch (Exception exception) {
            String message = exception.getMessage();
            context.getSource().sendFailure(Component.literal(action + " failed: "
                + (message == null || message.isBlank() ? exception.getClass().getSimpleName() : message)));
            return 0;
        }
    }

    private static GameManager manager(CommandSourceStack source) {
        return ServerRuntime.get(source.getServer());
    }

    private static void send(CommandSourceStack source, String message) {
        source.sendSuccess(() -> Component.literal(message), false);
    }

    private static void send(CommandSourceStack source, List<String> lines) {
        send(source, String.join("\n", lines));
    }

    private static String playerName(CommandSourceStack source, UUID id) {
        ServerPlayer player = source.getServer().getPlayerList().getPlayer(id);
        return player == null ? id.toString() : player.getName().getString();
    }

    private static String regionState(PositionRegion region) {
        return region == null ? "missing" : region.levelId() + " @ "
            + region.x() + ", " + region.y() + ", " + region.z()
            + " radius=" + region.radius();
    }

    private static int size(List<?> values) {
        return values == null ? 0 : values.size();
    }

    private static String valueOrNone(String value) {
        return value == null ? "none" : value;
    }

    @FunctionalInterface
    private interface PositionAction {
        void run(GameManager manager, ServerPlayer player, double radius);
    }

    @FunctionalInterface
    private interface ClearAction {
        void run(GameManager manager, ServerPlayer player);
    }

    @FunctionalInterface
    private interface IndexedPositionAction {
        void run(GameManager manager, ServerPlayer player, int index, double radius);
    }

    @FunctionalInterface
    private interface RemovePositionAction {
        void run(GameManager manager, ServerPlayer player, int index);
    }

    @FunctionalInterface
    private interface CommandAction {
        void run() throws Exception;
    }

    private static final class CommandFailure extends RuntimeException {}
}
