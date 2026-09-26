package net.methanium.veiled.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.config.PresetRegistry;
import net.methanium.veiled.config.GameSettingKey;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PlayerSlot;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.GameStartCheck;
import net.methanium.veiled.server.JoinState;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.VeiledPermissions;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.network.payload.RoleSetupPayload;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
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
            .then(Commands.literal("join").requires(CommandAvailability::playerCanConfigure).executes(context -> execute(context, "Join Veiled roster", () -> {
                ServerPlayer player = context.getSource().getPlayerOrException();
                manager(context.getSource()).explicitlyJoin(player.getUUID(), player.getGameProfile().name());
                send(context.getSource(), "You will join the next Veiled match even if you are offline.");
            })))
            .then(Commands.literal("leave").requires(CommandAvailability::playerCanConfigure).executes(context -> execute(context, "Leave Veiled roster", () -> {
                ServerPlayer player = context.getSource().getPlayerOrException();
                manager(context.getSource()).explicitlyLeave(player.getUUID(), player.getGameProfile().name());
                send(context.getSource(), "You will not join Veiled matches until you change your participation state.");
            })))
            .then(Commands.literal("auto").requires(CommandAvailability::playerCanConfigure).executes(context -> execute(context, "Reset Veiled participation", () -> {
                ServerPlayer player = context.getSource().getPlayerOrException();
                manager(context.getSource()).resetJoinState(player.getUUID(), player.getGameProfile().name());
                send(context.getSource(), "Veiled participation now follows whether you are online when the match starts.");
            })))
            .then(adminLiteral("status").executes(context -> execute(context, "Show status", () -> showGameInfo(context.getSource()))))
            .then(Commands.literal("players").requires(VeiledPermissions::canAdminister).executes(context -> execute(context, "Show players", () -> showPlayers(context.getSource())))
                .then(rosterAdminCommand("add", JoinState.EXPLICIT_YES))
                .then(rosterAdminCommand("remove", JoinState.EXPLICIT_NO))
                .then(rosterAdminCommand("auto", JoinState.UNDECIDED)))
            .then(adminLiteral("player").then(Commands.argument("player", EntityArgument.player())
                .executes(context -> execute(context, "Show player", () -> showPlayerInfo(
                    context.getSource(), EntityArgument.getPlayer(context, "player"))))))
            .then(presetCommands())
            .then(roleCommands())
            .then(mapCommands())
            .then(configCommands())
            .then(auditCommands())
            .then(cleanupCommands())
            .then(adminLiteral("check").executes(context -> execute(context, "Check game", () -> {
                GameManager manager = manager(context.getSource());
                GameStartCheck check = manager.checkStart();
                if (check.ready()) {
                    List<String> lines = new ArrayList<>();
                    lines.add("Game is ready to start with " + check.players().size() + " players.");
                    check.issues().stream().filter(issue -> issue.severity()
                        == net.methanium.veiled.map.validation.IssueSeverity.WARNING)
                        .map(net.methanium.veiled.map.validation.ValidationIssue::message)
                        .forEach(warning -> lines.add("Warning: " + warning));
                    send(context.getSource(), lines);
                } else {
                    throw new net.methanium.veiled.server.VeiledOperationException(check.issues().stream()
                        .filter(issue -> issue.severity() == net.methanium.veiled.map.validation.IssueSeverity.ERROR)
                        .map(net.methanium.veiled.map.validation.ValidationIssue::message).toList());
                }
            })))
            .then(adminLiteral("start").requires(CommandAvailability::adminCanStart).executes(context -> execute(context, "Start game", () -> {
                GameManager manager = manager(context.getSource());
                manager.startGame();
                send(context.getSource(), "Loading the match map. Veiled will start when it is ready.");
            })))
            .then(adminLiteral("stop").requires(CommandAvailability::adminCanStop).executes(context -> execute(context, "Stop game", () -> {
                GameManager manager = manager(context.getSource());
                boolean stopped = manager.stopGame();
                send(context.getSource(), stopped ? "Veiled stopped." : "No Veiled game is running.");
            })))
            .then(adminLiteral("night").then(Commands.literal("force").executes(context -> execute(context,
                "Force night progress", () -> {
                    manager(context.getSource()).forceNightProgress();
                    send(context.getSource(), "Forced the current night input barrier to resolve.");
                }))).then(Commands.literal("status").executes(context -> execute(context, "Show night status", () -> showNightStatus(context.getSource()))))
            )
            );
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack>
            rosterAdminCommand(String literal, JoinState state) {
        return Commands.literal(literal).requires(CommandAvailability::adminCanConfigure)
            .then(Commands.argument("player", StringArgumentType.word())
            .suggests((context, builder) -> suggestRosterPlayers(context, builder, state))
            .executes(context -> execute(context, "Set roster player", () -> {
                GameManager manager = manager(context.getSource());
                UUID id = manager.resolveKnownPlayer(StringArgumentType.getString(context, "player"));
                String name = manager.knownPlayerName(id);
                manager.setWaitingJoinState(id, name, state);
                send(context.getSource(), "Set " + name + " participation to " + state + ".");
            })));
    }

    private static CompletableFuture<Suggestions> suggestRosterPlayers(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder,
            JoinState target) {
        return CommandSuggestions.suggest(builder, manager(context.getSource())
            .waitingPlayerStatuses().stream()
            .filter(status -> status.state() != target)
            .flatMap(status -> java.util.stream.Stream.of(status.name(), status.playerId().toString())));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> adminLiteral(String name) {
        return Commands.literal(name).requires(VeiledPermissions::canAdminister);
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> roleCommands() {
        return adminLiteral("role")
            .then(Commands.literal("setup").requires(CommandAvailability::adminCanConfigure).executes(context -> execute(context, "Open role setup", () -> {
                ServerPlayer player = context.getSource().getPlayerOrException();
                GameManager manager = manager(context.getSource());
                ServerPlayNetworking.send(player, new RoleSetupPayload(manager.roleSetupView(), true));
            })))
            .then(Commands.literal("enable").requires(CommandAvailability::adminCanConfigure).then(Commands.argument("id", StringArgumentType.word())
                .suggests(VeiledCommands::suggestRolesToEnable)
                .executes(context -> execute(context, "Enable role", () -> {
                    String id = StringArgumentType.getString(context, "id");
                    manager(context.getSource()).setRoleEnabled(id, true);
                    send(context.getSource(), "Enabled role '" + id + "'.");
                }))))
            .then(Commands.literal("disable").requires(CommandAvailability::adminCanConfigure).then(Commands.argument("id", StringArgumentType.word())
                .suggests(VeiledCommands::suggestRolesToDisable)
                .executes(context -> execute(context, "Disable role", () -> {
                    String id = StringArgumentType.getString(context, "id");
                    manager(context.getSource()).setRoleEnabled(id, false);
                    send(context.getSource(), "Disabled role '" + id + "'.");
                }))))
            .then(Commands.literal("list").executes(context -> {
                GameManager manager = manager(context.getSource());
                var presetRoles = manager.effectiveRolePool();
                send(context.getSource(), net.methanium.veiled.game.role.RoleRegistry.all().stream()
                    .map(role -> role.id() + "=" + (!manager.presetRolePool().contains(role.id())
                        ? "outside-preset" : (presetRoles.contains(role.id()) ? "enabled" : "disabled")))
                    .sorted().toList());
                return 1;
            }));
    }

    private static CompletableFuture<Suggestions> suggestRolesToEnable(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        GameManager manager = manager(context.getSource());
        var enabled = manager.effectiveRolePool();
        return CommandSuggestions.suggest(builder, manager.presetRolePool().stream()
            .filter(id -> !enabled.contains(id)));
    }

    private static CompletableFuture<Suggestions> suggestRolesToDisable(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        return CommandSuggestions.suggest(builder,
            manager(context.getSource()).effectiveRolePool().stream());
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> presetCommands() {
        return adminLiteral("preset")
            .then(Commands.literal("show")
                .executes(context -> execute(context, "Show preset", () -> showPresetInfo(
                    context.getSource(), manager(context.getSource()).waitingConfig().presetId())))
                .then(Commands.argument("id", StringArgumentType.word()).suggests(VeiledCommands::suggestPresetIds)
                    .executes(context -> execute(context, "Show preset", () -> showPresetInfo(
                        context.getSource(), StringArgumentType.getString(context, "id"))))))
            .then(Commands.literal("select").requires(CommandAvailability::adminCanConfigure)
                .then(Commands.argument("id", StringArgumentType.word()).suggests(VeiledCommands::suggestPresetsToSelect)
                    .executes(context -> execute(context, "Select preset", () -> {
                        String id = StringArgumentType.getString(context, "id");
                        manager(context.getSource()).selectPreset(id);
                        send(context.getSource(), "Selected preset '" + id + "'.");
                    }))))
            .then(Commands.literal("list").executes(context -> {
                send(context.getSource(), "Presets: " + PresetRegistry.all().stream()
                    .map(ArchetypePreset::id).sorted().toList());
                return 1;
            }));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> mapCommands() {
        return adminLiteral("map")
            .then(Commands.literal("reload").requires(CommandAvailability::adminCanConfigure).executes(context -> execute(context, "Reload maps", () -> {
                manager(context.getSource()).reloadMaps();
                send(context.getSource(), "Maps reloaded.");
            })))
            .then(Commands.literal("select").requires(CommandAvailability::adminCanConfigure)
                .then(Commands.argument("id", StringArgumentType.word()).suggests(VeiledCommands::suggestMapsToSelect)
                    .executes(context -> execute(context, "Select map", () -> {
                        String id = StringArgumentType.getString(context, "id");
                        manager(context.getSource()).selectMap(id);
                        send(context.getSource(), "Selected map '" + id + "'.");
                    }))))
            .then(Commands.literal("list").executes(context -> {
                var maps = manager(context.getSource()).maps();
                send(context.getSource(), "Maps: " + maps.all().stream().map(MapDefinition::id).sorted().toList());
                if (!maps.legacyMaps().isEmpty()) {
                    send(context.getSource(), "Legacy maps requiring migration: " + maps.legacyMaps().stream()
                        .map(map -> map.id() + " -> " + map.worldTemplateId()).sorted().toList());
                }
                return 1;
            }))
            .then(Commands.literal("show").executes(context -> execute(context, "Show map", () -> showMapInfo(
                        context.getSource(), manager(context.getSource()).waitingConfig().mapId() == null ? null
                            : manager(context.getSource()).maps().get(manager(context.getSource()).waitingConfig().mapId()))))
                .then(Commands.argument("id", StringArgumentType.word()).suggests(VeiledCommands::suggestMapIds)
                    .executes(context -> execute(context, "Show map", () -> showMapInfo(
                        context.getSource(), manager(context.getSource()).maps().get(
                            StringArgumentType.getString(context, "id")))))))
            .then(Commands.literal("migrate-world")
                .then(Commands.argument("id", StringArgumentType.word()).suggests(VeiledCommands::suggestLegacyMapIds)
                    .executes(context -> execute(context, "Migrate map world", () -> {
                        var source = context.getSource();
                        String id = StringArgumentType.getString(context, "id");
                        manager(source).migrateLegacyMap(source.getPlayerOrException(), id);
                        send(source, "Migrated map '" + id + "' to a Veiled template.");
                    }))))
            .then(Commands.literal("cleanup-runtimes")
                .executes(context -> execute(context, "Clean up map runtimes", () -> {
                    int released = manager(context.getSource()).cleanupMapRuntimes();
                    send(context.getSource(), "Released " + released + " deferred map runtime(s).");
                })))
            .then(Commands.literal("clone").requires(CommandAvailability::adminCanOpenEditor)
                .then(Commands.argument("source-map", StringArgumentType.word()).suggests(VeiledCommands::suggestMapIds)
                    .then(Commands.argument("new-map", StringArgumentType.word())
                        .executes(context -> execute(context, "Clone map", () -> {
                            var source = context.getSource();
                            manager(source).forkMap(source.getPlayerOrException(),
                                StringArgumentType.getString(context, "source-map"),
                                StringArgumentType.getString(context, "new-map"));
                            send(source, "Loading the map clone for editing.");
                        })))))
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
            .then(Commands.literal("edit")
                .then(Commands.literal("create").requires(CommandAvailability::adminCanOpenEditor)
                    .then(Commands.argument("id", StringArgumentType.word())
                        .then(Commands.argument("radius", DoubleArgumentType.doubleArg(0.1))
                            .executes(context -> execute(context, "Create map", () -> {
                                var source = context.getSource();
                                manager(source).createMapEditor(source.getPlayerOrException(),
                                    StringArgumentType.getString(context, "id"),
                                    DoubleArgumentType.getDouble(context, "radius"));
                                send(source, "Loading the editor world.");
                            })))))
                .then(Commands.literal("import").requires(CommandAvailability::adminCanOpenEditor)
                    .then(Commands.argument("id", StringArgumentType.word())
                        .then(Commands.argument("directory", StringArgumentType.string())
                            .suggests(VeiledCommands::suggestImportDirectories)
                            .then(Commands.argument("radius", DoubleArgumentType.doubleArg(0.1))
                                .executes(context -> execute(context, "Import map world", () -> {
                                    var source = context.getSource();
                                    manager(source).importMapEditor(source.getPlayerOrException(),
                                        StringArgumentType.getString(context, "id"),
                                        StringArgumentType.getString(context, "directory"),
                                        DoubleArgumentType.getDouble(context, "radius"));
                                    send(source, "Loading the imported editor world.");
                                 }))))))
                .then(Commands.literal("clone-level").requires(CommandAvailability::adminCanOpenEditor)
                    .then(Commands.argument("id", StringArgumentType.word())
                        .then(Commands.argument("dimension", StringArgumentType.word())
                            .suggests(VeiledCommands::suggestLoadedDimensions)
                            .then(Commands.argument("radius", DoubleArgumentType.doubleArg(0.1))
                                .executes(context -> execute(context, "Clone map dimension", () -> {
                                    var source = context.getSource();
                                    manager(source).cloneMapEditor(source.getPlayerOrException(),
                                        StringArgumentType.getString(context, "id"),
                                        StringArgumentType.getString(context, "dimension"),
                                        DoubleArgumentType.getDouble(context, "radius"));
                                    send(source, "Loading the cloned editor world.");
                                }))))))
                .then(Commands.literal("open").requires(CommandAvailability::adminCanOpenEditor)
                    .then(Commands.argument("id", StringArgumentType.word()).suggests(VeiledCommands::suggestMapIds)
                        .executes(context -> execute(context, "Edit map", () -> {
                            var source = context.getSource();
                            manager(source).openMapEditor(source.getPlayerOrException(),
                                StringArgumentType.getString(context, "id"));
                            send(source, "Loading the editor world.");
                        }))))
                .then(Commands.literal("status").requires(CommandAvailability::adminCanUseEditor)
                    .executes(context -> execute(context, "Show map draft", () ->
                        showDraft(context.getSource(), context.getSource().getPlayerOrException()))))
                .then(Commands.literal("validate").requires(CommandAvailability::adminCanUseEditor)
                    .executes(context -> execute(context, "Validate map draft", () ->
                        validateDraft(context.getSource(), context.getSource().getPlayerOrException()))))
                .then(mapSettingsCommands().requires(CommandAvailability::adminCanUseEditor))
                .then(Commands.literal("undo").requires(CommandAvailability::adminCanUseEditor).executes(context -> execute(context, "Undo map edit", () -> {
                    var source = context.getSource();
                    manager(source).mapAdmin().undo(source.getPlayerOrException());
                    send(source, "Map edit undone.");
                })))
                .then(Commands.literal("redo").requires(CommandAvailability::adminCanUseEditor).executes(context -> execute(context, "Redo map edit", () -> {
                    var source = context.getSource();
                    manager(source).mapAdmin().redo(source.getPlayerOrException());
                    send(source, "Map edit redone.");
                })))
                .then(mapAreaCommands().requires(CommandAvailability::adminCanUseEditor))
                .then(Commands.literal("set").requires(CommandAvailability::adminCanUseEditor)
                    .then(Commands.literal("name").then(Commands.argument("name", StringArgumentType.greedyString())
                        .executes(context -> execute(context, "Set map name", () -> {
                            var source = context.getSource();
                            manager(source).mapAdmin().setDisplayName(source.getPlayerOrException(),
                                StringArgumentType.getString(context, "name"));
                            send(source, "Map name updated.");
                        }))))
                    .then(positionCommand("day", (admin, player, radius) -> admin.mapAdmin().setDaySpawn(player, radius))))
                .then(slotCommands().requires(CommandAvailability::adminCanUseEditor))
                .then(positionListCommand("execution", (manager, player, radius) -> manager.mapAdmin().addExecutionPosition(player, radius),
                    (manager, player) -> manager.mapAdmin().clearExecutionPositions(player),
                    (manager, player, index, radius) -> manager.mapAdmin().setExecutionPosition(player, index, radius),
                    (manager, player, index) -> manager.mapAdmin().removeExecutionPosition(player, index))
                    .requires(CommandAvailability::adminCanUseEditor))
                .then(Commands.literal("save").requires(CommandAvailability::adminCanUseEditor).executes(context -> execute(context, "Save map", () -> {
                    manager(context.getSource()).saveMapEditor(context.getSource().getPlayerOrException());
                    send(context.getSource(), "Map saved.");
                })))
                .then(Commands.literal("cancel").requires(CommandAvailability::adminCanCancelEditor).executes(context -> execute(context, "Cancel map edit", () -> {
                    var source = context.getSource();
                    manager(source).cancelMapEditor(source.getPlayerOrException());
                    send(source, "Map edit cancelled.");
                }))))
            ;
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> mapAreaCommands() {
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

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> slotCommands() {
        var root = Commands.literal("slot");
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
            .suggests(VeiledCommands::slotIndices)
            .executes(context -> execute(context, "Remove player slot", () -> {
                var source = context.getSource();
                manager(source).mapAdmin().removeSlot(source.getPlayerOrException(),
                    IntegerArgumentType.getInteger(context, "index"));
                send(source, "Player slot removed.");
            }))));
        root.then(Commands.literal("move").then(Commands.argument("from", IntegerArgumentType.integer(0))
            .suggests(VeiledCommands::slotIndices)
            .then(Commands.argument("to", IntegerArgumentType.integer(0))
                .suggests(VeiledCommands::slotMoveTargets).executes(context -> execute(context,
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

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> slotPositionCommand(
        String name, boolean house) {
        var root = Commands.literal(name);
        root.then(Commands.argument("index", IntegerArgumentType.integer(0)).suggests(VeiledCommands::slotIndices)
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

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> slotPositionClearCommand(
        String name, boolean house) {
        return Commands.literal(name).then(Commands.argument("index", IntegerArgumentType.integer(0))
            .suggests(house ? VeiledCommands::slotsWithHouse : VeiledCommands::slotsWithSeat)
            .executes(context -> execute(context, "Clear slot position", () -> {
                var source = context.getSource();
                var admin = manager(source).mapAdmin();
                int index = IntegerArgumentType.getInteger(context, "index");
                if (house) admin.clearSlotHouse(source.getPlayerOrException(), index);
                else admin.clearSlotSeat(source.getPlayerOrException(), index);
                send(source, "Cleared slot " + (house ? "house" : "seat") + ".");
            })));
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
            .suggests(VeiledCommands::executionIndices)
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
            .suggests(VeiledCommands::executionIndices)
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

    private static net.methanium.veiled.map.MapDraft suggestionDraft(
            CommandContext<CommandSourceStack> context) {
        if (!(context.getSource().getEntity() instanceof ServerPlayer player)) return null;
        return manager(context.getSource()).mapAdmin().findDraft(player.getUUID());
    }

    private static CompletableFuture<Suggestions> slotIndices(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        var draft = suggestionDraft(context);
        if (draft == null) return builder.buildFuture();
        return CommandSuggestions.suggest(builder,
            java.util.stream.IntStream.range(0, draft.playerSlots().size()).mapToObj(Integer::toString));
    }

    private static CompletableFuture<Suggestions> slotsWithHouse(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        var draft = suggestionDraft(context);
        if (draft == null) return builder.buildFuture();
        return CommandSuggestions.suggest(builder,
            java.util.stream.IntStream.range(0, draft.playerSlots().size())
                .filter(index -> draft.playerSlots().get(index).house() != null)
                .mapToObj(Integer::toString));
    }

    private static CompletableFuture<Suggestions> slotsWithSeat(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        var draft = suggestionDraft(context);
        if (draft == null) return builder.buildFuture();
        return CommandSuggestions.suggest(builder,
            java.util.stream.IntStream.range(0, draft.playerSlots().size())
                .filter(index -> draft.playerSlots().get(index).meetingSeat() != null)
                .mapToObj(Integer::toString));
    }

    private static CompletableFuture<Suggestions> slotMoveTargets(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        var draft = suggestionDraft(context);
        if (draft == null) return builder.buildFuture();
        int from = IntegerArgumentType.getInteger(context, "from");
        return CommandSuggestions.suggest(builder,
            java.util.stream.IntStream.range(0, draft.playerSlots().size())
                .filter(index -> index != from).mapToObj(Integer::toString));
    }

    private static CompletableFuture<Suggestions> executionIndices(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        var draft = suggestionDraft(context);
        if (draft == null) return builder.buildFuture();
        return CommandSuggestions.suggest(builder,
            java.util.stream.IntStream.range(0, draft.executionPositions().size()).mapToObj(Integer::toString));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> configCommands() {
        return adminLiteral("config")
            .then(Commands.literal("reload").requires(CommandAvailability::adminCanConfigure).executes(context -> execute(context, "Reload config", () -> {
                manager(context.getSource()).reloadConfig();
                send(context.getSource(), "Configuration reloaded.");
            })))
            .then(Commands.literal("save").requires(CommandAvailability::adminCanConfigure).executes(context -> execute(context, "Save config", () -> {
                manager(context.getSource()).saveConfig();
                send(context.getSource(), "Configuration saved.");
            })))
            .then(Commands.literal("show").executes(context -> execute(context, "Show config info", () ->
                showConfigInfo(context.getSource()))))
            .then(Commands.literal("setup").requires(CommandAvailability::adminCanConfigure).executes(context -> execute(context, "Open game settings", () -> {
                ServerPlayer player = context.getSource().getPlayerOrException();
                GameManager manager = manager(context.getSource());
                ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.GameSettingsPayload(
                    manager.gameSettingsView(), true));
            })))
            .then(Commands.literal("set").requires(CommandAvailability::adminCanConfigure).then(Commands.argument("setting", StringArgumentType.word())
                .suggests(VeiledCommands::suggestGameSettings)
                .then(Commands.argument("value", StringArgumentType.word()).executes(context -> execute(context,
                    "Set game override", () -> {
                        var source = context.getSource();
                        GameSettingKey key = GameSettingKey.require(StringArgumentType.getString(context, "setting"));
                        manager(source).setGameOverride(key, StringArgumentType.getString(context, "value"));
                        send(source, "Set game override '" + key.id() + "'.");
                    })))))
            .then(Commands.literal("clear").requires(CommandAvailability::adminCanConfigure).then(Commands.argument("setting", StringArgumentType.word())
                .suggests(VeiledCommands::suggestOverriddenSettings).executes(context -> execute(context,
                    "Clear game override", () -> {
                        var source = context.getSource();
                        GameSettingKey key = GameSettingKey.require(StringArgumentType.getString(context, "setting"));
                        manager(source).clearGameOverride(key);
                        send(source, "Cleared game override '" + key.id() + "'.");
                    }))))
            .then(Commands.literal("clear-all").requires(CommandAvailability::adminCanConfigure).executes(context -> execute(context, "Clear game overrides", () -> {
                manager(context.getSource()).clearGameOverrides();
                send(context.getSource(), "Cleared all game overrides.");
            })));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> mapSettingsCommands() {
        return Commands.literal("settings").requires(CommandAvailability::adminCanUseEditor)
            .then(Commands.literal("show").executes(context -> execute(context, "Show map settings", () -> {
                var source = context.getSource();
                var draft = manager(source).mapAdmin().draft(source.getPlayerOrException().getUUID());
                if (draft == null) throw new IllegalArgumentException("No map edit in progress");
                send(source, formattedGameConfig(draft.gameDefaults()));
            })))
            .then(Commands.literal("set").then(Commands.argument("setting", StringArgumentType.word())
                .suggests(VeiledCommands::suggestGameSettings)
                .then(Commands.argument("value", StringArgumentType.word()).executes(context -> execute(context,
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

    private static CompletableFuture<Suggestions> suggestOverriddenSettings(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        var overrides = manager(context.getSource()).waitingConfig().gameOverrides();
        return CommandSuggestions.suggest(builder, java.util.Arrays.stream(GameSettingKey.values())
            .filter(key -> key.overrideValue(overrides) != null).map(GameSettingKey::id));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> auditCommands() {
        return adminLiteral("audit")
            .then(Commands.literal("tail").executes(context -> tailAudit(context, 30))
                .then(Commands.argument("count", IntegerArgumentType.integer(1, 500))
                    .executes(context -> tailAudit(context, IntegerArgumentType.getInteger(context, "count")))))
            .then(Commands.literal("save").executes(context -> execute(context, "Save audit", () -> {
                var manager = manager(context.getSource());
                if (manager.session() == null) throw new IllegalStateException("No active game");
                manager.session().saveAudit(java.nio.file.Path.of("logs", "veiled",
                    manager.session().matchId() + "-" + Long.toUnsignedString(manager.session().seed()) + ".jsonl"));
                send(context.getSource(), "Audit saved.");
            })));
    }

    private static int tailAudit(CommandContext<CommandSourceStack> context, int count) {
        GameManager manager = manager(context.getSource());
        List<net.methanium.veiled.debug.AuditEntry> entries = manager.auditEntries();
        int start = Math.max(0, entries.size() - count);
        for (int index = start; index < entries.size(); index++) send(context.getSource(), entries.get(index).toString());
        return entries.size() - start;
    }

    private static CompletableFuture<Suggestions> suggestMapIds(
        CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        return CommandSuggestions.suggest(builder,
            manager(context.getSource()).maps().all().stream().map(MapDefinition::id));
    }

    private static CompletableFuture<Suggestions> suggestMapsToSelect(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        GameManager manager = manager(context.getSource());
        String current = manager.waitingConfig().mapId();
        return CommandSuggestions.suggest(builder, manager.maps().all().stream()
            .map(MapDefinition::id).filter(id -> !id.equals(current)));
    }

    private static CompletableFuture<Suggestions> suggestLoadedDimensions(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        return CommandSuggestions.suggest(builder,
            java.util.stream.StreamSupport.stream(
                context.getSource().getServer().getAllLevels().spliterator(), false)
                .map(level -> level.dimension().identifier().toString()));
    }

    private static CompletableFuture<Suggestions> suggestImportDirectories(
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

    private static CompletableFuture<Suggestions> suggestLegacyMapIds(
        CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        return CommandSuggestions.suggest(builder,
            manager(context.getSource()).maps().legacyMaps().stream().map(MapDefinition::id));
    }

    private static CompletableFuture<Suggestions> suggestPresetIds(
        CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        return CommandSuggestions.suggest(builder,
            PresetRegistry.all().stream().map(ArchetypePreset::id));
    }

    private static CompletableFuture<Suggestions> suggestPresetsToSelect(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        String current = manager(context.getSource()).waitingConfig().presetId();
        return CommandSuggestions.suggest(builder, PresetRegistry.all().stream()
            .map(ArchetypePreset::id).filter(id -> !id.equals(current)));
    }

    private static int validateMap(CommandContext<CommandSourceStack> context, Integer requestedPlayers) {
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

    private static int showDraft(CommandSourceStack source, ServerPlayer player) {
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

    private static void validateDraft(CommandSourceStack source, ServerPlayer player) {
        var report = manager(source).mapAdmin().status(player.getUUID()).validation();
        if (report.issues().isEmpty()) {
            send(source, "Map draft has no validation issues.");
            return;
        }
        for (var issue : report.issues()) {
            send(source, issue.severity() + " " + issue.path() + ": " + issue.message());
        }
    }

    private static void showSlots(CommandSourceStack source, MapDefinition definition) {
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

    private static int showGameInfo(CommandSourceStack source) {
        GameManager manager = manager(source);
        List<String> lines = new ArrayList<>();
        lines.add("State: " + manager.state());
        lines.add("Next-match participants: " + manager.waitingParticipants().size());
        lines.add("Online players: " + source.getServer().getPlayerList().getPlayers().size());
        var failedStart = manager.failedStartCleanupStatus();
        lines.add("Failed-start cleanup: " + (failedStart.isPresent() ? failedStart.get().runtimeId() : "none"));
        lines.add("Pending ancillary cleanup: " + manager.ancillaryCleanupStatuses().size());
        lines.add("Preset: " + valueOrNone(manager.waitingConfig().presetId()));
        MapDefinition selected = manager.waitingConfig().mapId() == null ? null : manager.maps().get(manager.waitingConfig().mapId());
        lines.add("Map: " + (selected == null ? "none" : selected.id()));
        if (selected != null) {
            lines.add("Map capacity: " + mapCapacity(selected));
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

    private static int showNightStatus(CommandSourceStack source) {
        GameSession session = manager(source).session();
        if (session == null) {
            send(source, "No Veiled game is running.");
            return 1;
        }
        List<String> lines = new ArrayList<>();
        lines.add("Night phase: " + session.phase());
        if (session.phase() == net.methanium.veiled.game.MatchPhase.NIGHT_SELECTION) {
            lines.add("Minimum time remaining: " + session.nightMinimumTicksRemaining() + " ticks");
            var blockers = session.actions().nightBlockers();
            lines.add("Players not ready: " + blockers.size());
            for (var blocker : blockers) lines.add("- " + playerName(source, blocker.playerId()) + " ["
                + (blocker.connected() ? "connected" : "disconnected") + "] required="
                + blocker.unresolvedRequired() + " optional=" + blocker.unresolvedOptional());
        }
        if (session.phase() == net.methanium.veiled.game.MatchPhase.NIGHT_RESOLUTION) {
            lines.add("Pending triggered prompts: " + session.prompts().pending().size());
            for (var prompt : session.prompts().pending()) {
                GamePlayer owner = session.player(prompt.player());
                var ability = session.findAbility(owner, prompt.abilityInstance());
                lines.add("- " + playerName(source, owner.id()) + " ["
                    + (owner.connected() ? "connected" : "disconnected") + "] "
                    + ability.definition().id() + " timeout=" + prompt.timeoutTick());
            }
        }
        send(source, lines);
        return 1;
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> cleanupCommands() {
        return adminLiteral("cleanup")
            .then(Commands.literal("status").executes(context -> execute(context, "Show cleanup status",
                () -> showCleanupStatus(context.getSource()))))
            .then(Commands.literal("retry").executes(context -> execute(context, "Retry cleanup", () -> {
                int attempted = manager(context.getSource()).retryCleanupNow();
                send(context.getSource(), "Retried " + attempted + " pending cleanup operation(s).");
            })));
    }

    private static void showCleanupStatus(CommandSourceStack source) {
        GameManager manager = manager(source);
        List<String> lines = new ArrayList<>();
        var failedStart = manager.failedStartCleanupStatus();
        if (failedStart.isPresent()) {
            var status = failedStart.get();
            lines.add("Failed-start cleanup:");
            lines.add("- match=" + status.matchId() + ", runtime=" + status.runtimeId()
                + ", failures=" + status.failures() + ", queued=" + status.queuedTicks() + " ticks"
                + ", retry-in=" + status.nextRetryTicks() + " ticks, last=" + valueOrNone(status.lastFailure()));
        } else lines.add("Failed-start cleanup: none");
        List<GameManager.AncillaryCleanupStatus> ancillary = manager.ancillaryCleanupStatuses();
        if (ancillary.isEmpty()) lines.add("Ancillary cleanup: none");
        else {
            lines.add("Ancillary cleanup (" + ancillary.size() + "):");
            for (var status : ancillary) lines.add("- match=" + status.matchId()
                + ", failures=" + status.failures() + ", pending=" + status.pendingSteps()
                + ", queued=" + status.queuedTicks() + " ticks, retry-in=" + status.nextRetryTicks()
                + " ticks, last=" + valueOrNone(status.lastFailure()));
        }
        send(source, lines);
    }

    private static int showPlayers(CommandSourceStack source) {
        GameManager manager = manager(source);
        List<String> lines = new ArrayList<>();
        lines.add("Veiled participation:");
        List<GameManager.WaitingPlayerStatus> players = manager.waitingPlayerStatuses();
        for (var player : players) lines.add("- " + player.name() + " ["
            + (player.online() ? "online" : "offline") + "] [" + player.state() + "] ["
            + (player.included() ? "included" : "excluded") + "]");
        if (players.isEmpty()) lines.add("- none");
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
        lines.add("Lobby eligible: " + manager.lobbyPlayers().contains(id));
        GameSession session = manager.session();
        if (session != null && session.findPlayer(id) != null) {
            var player = session.findPlayer(id);
            lines.add("Connected: " + player.connected());
            lines.add("Alive: " + player.alive());
            lines.add("Seat: " + player.seatIndex());
            lines.add("Role: " + (player.role() == null ? "none" : player.role().definition().id()));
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

    private static int showConfigInfo(CommandSourceStack source) {
        var gameManager = manager(source);
        var map = gameManager.maps().require(gameManager.waitingConfig().mapId());
        var defaults = map.gameDefaults();
        var overrides = gameManager.waitingConfig().gameOverrides();
        var effective = gameManager.effectiveGameConfig();
        List<String> lines = new ArrayList<>();
        lines.add("Game configuration for map '" + map.id() + "':");
        for (GameSettingKey key : GameSettingKey.values()) {
            Object defaultValue = key.value(defaults);
            Object overrideValue = key.overrideValue(overrides);
            Object effectiveValue = key.value(effective);
            lines.add(key.id() + "=" + key.format(effectiveValue) + (overrideValue == null
                ? " [map]" : " [override; map=" + key.format(defaultValue) + "]"));
        }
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

    private static GameManager manager(CommandSourceStack source) {
        return ServerRuntime.get(source.getServer());
    }

    private static void send(CommandSourceStack source, String message) {
        CommandOutput.send(source, message);
    }

    private static void send(CommandSourceStack source, List<String> lines) {
        send(source, String.join("\n", lines));
    }

    private static String playerName(CommandSourceStack source, UUID id) {
        ServerPlayer player = source.getServer().getPlayerList().getPlayer(id);
        return player == null ? id.toString() : player.getName().getString();
    }

    private static String regionState(PositionRegion region) {
        return region == null ? "missing" : "@ "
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

}
