package net.methanium.veiled.server;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.config.ConfigStore;
import net.methanium.veiled.config.ConfigValidator;
import net.methanium.veiled.config.WaitingConfig;
import net.methanium.veiled.debug.MatchAuditStore;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchId;
import net.methanium.veiled.game.ContentCatalog;
import net.methanium.veiled.game.GameState;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.meeting.HandState;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterAllocator;
import net.methanium.veiled.server.match.MinecraftPresentation;
import net.methanium.veiled.map.MapAdministrationService;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.MapEditorService;
import net.methanium.veiled.map.MapEditorWorldController;
import net.methanium.veiled.map.MapRepository;
import net.methanium.veiled.map.MapStore;
import net.methanium.veiled.map.MapValidationService;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.map.RuntimeMap;
import net.methanium.veiled.world.MinecraftDynamicDimensionBackend;
import net.methanium.veiled.world.MinecraftWorldHost;
import net.methanium.veiled.world.WorldConfigStore;
import net.methanium.veiled.world.WorldHost;
import net.methanium.veiled.world.WorldLocation;
import net.methanium.veiled.network.payload.HandStatePayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class GameManager {
    private final MinecraftServer server;
    private WaitingConfig waitingConfig;
    private final HandStateService hands = new HandStateService();
    private final MapRepository maps;
    private final MapAdministrationService mapAdmin;
    private final MapEditorWorldController editorWorlds;
    private final WorldHost worldHost;
    private final GameSessionFactory sessions;
    private final ContentCatalog content;
    private ActiveMatch activeMatch;
    private final java.util.Map<UUID, RuntimeMap> mapPreviews = new java.util.HashMap<>();

    private record ActiveMatch(GameSession session, RuntimeMap runtimeMap) {}

    private static final int INVENTORY_SWEEP_INTERVAL = 20;

    public GameManager(MinecraftServer server) {
        this.server = server;
        MinecraftPresentation.clearStaleMatchTeam(server);
        waitingConfig = ConfigStore.loadWaitingConfig();
        MapValidationService validation = new MapValidationService();
        content = ContentCatalog.fromRegistries();
        maps = new MapRepository(new MapStore(net.fabricmc.loader.api.FabricLoader.getInstance()
            .getConfigDir().resolve("veiled").resolve("maps"), validation), validation);
        var worldConfig = WorldConfigStore.load(net.fabricmc.loader.api.FabricLoader.getInstance()
            .getConfigDir().resolve("veiled").resolve("world.properties"), server.overworld());
        var worldRoot = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("veiled-worlds");
        var levelLifecycle = new net.methanium.veiled.world.MinecraftServerLevelLifecycle(server);
        worldHost = new MinecraftWorldHost(server,
            new MinecraftDynamicDimensionBackend(server, levelLifecycle,
                new net.methanium.veiled.world.WorldTemplateStore(worldRoot.resolve("templates")),
                worldRoot.resolve("runtime")), worldConfig);
        worldHost.lobby();
        sessions = new GameSessionFactory(server, hands, worldHost, MatchAuditStore.defaultStore(), content);
        mapAdmin = new MapAdministrationService(new MapEditorService(maps), () -> session() == null);
        editorWorlds = new MapEditorWorldController(mapAdmin, maps, worldHost);
    }

    public void tick() {
        long tick = server.getTickCount();
        if (tick % INVENTORY_SWEEP_INTERVAL == 0) enforceInventories();
        GameSession active = session();
        if (active == null) return;
        active.tick(tick);
        if (active.finished()) finishSession(active);
    }

    public void startGame() {
        requireWaiting();
        GameStartCheck check = checkStart();
        if (!check.ready()) throw new VeiledOperationException(check.issues().stream()
            .filter(issue -> issue.severity() == IssueSeverity.ERROR).map(ValidationIssue::message).toList());
        List<UUID> participants = List.copyOf(check.players());
        ArchetypePreset preset = content.preset(waitingConfig.presetId());
        long matchSeed = new java.util.SplittableRandom().nextLong();
        MatchId matchId = MatchId.create();
        MapDefinition map = maps.require(waitingConfig.mapId());
        RuntimeMap runtimeMap = null;
        GameSession candidate = null;
        try {
            runtimeMap = worldHost.createMatchWorld(map, matchId);
            java.util.Set<String> rolePool = content.possibleRoleIds(preset).stream()
                .filter(waitingConfig.rolePool()::enabled)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
            RoleRoster preparedRoster = new RosterAllocator(content).allocate(
                participants, preset, rolePool, List.of(), new java.util.Random(matchSeed));
            List<String> rosterErrors = net.methanium.veiled.game.role.RosterPreflight.validate(
                preset, preparedRoster, rolePool, content);
            if (!rosterErrors.isEmpty()) throw new VeiledOperationException(rosterErrors);
            candidate = sessions.create(matchId, waitingConfig, preset, participants, runtimeMap,
                preparedRoster, matchSeed, rolePool);
            activeMatch = new ActiveMatch(candidate, runtimeMap);
            candidate.start();
        } catch (RuntimeException failure) {
            activeMatch = null;
            RuntimeException cleanup = null;
            if (candidate != null) {
                try {
                    candidate.shutdown();
                } catch (RuntimeException exception) {
                    cleanup = exception;
                }
            }
            if (runtimeMap != null) {
                try {
                    worldHost.release(runtimeMap);
                } catch (RuntimeException exception) {
                    if (cleanup == null) cleanup = exception;
                    else cleanup.addSuppressed(exception);
                }
            }
            if (cleanup != null) failure.addSuppressed(cleanup);
            throw failure;
        }
    }

    public void setRoleEnabled(String roleId, boolean enabled) {
        requireWaiting();
        content.role(roleId);
        java.util.Set<String> disabled = new java.util.HashSet<>(waitingConfig.rolePool().disabledRoleIds());
        if (enabled) disabled.remove(roleId);
        else disabled.add(roleId);
        waitingConfig = waitingConfig.withRolePool(new net.methanium.veiled.config.RolePoolConfig(disabled));
        net.methanium.veiled.config.ConfigStore.saveWaitingConfig(waitingConfig);
    }

    public net.methanium.veiled.network.view.RoleSetupView roleSetupView() {
        requireWaiting();
        String presetId = waitingConfig.presetId();
        java.util.Set<String> presetRoles = presetId == null ? java.util.Set.of()
            : content.possibleRoleIds(content.preset(presetId));
        List<net.methanium.veiled.network.view.RoleSetupEntryView> roles = content.allRoles().stream()
            .sorted(java.util.Comparator.comparing(net.methanium.veiled.game.role.RoleDefinition::id))
            .map(role -> new net.methanium.veiled.network.view.RoleSetupEntryView(
                net.methanium.veiled.network.RoleViewProjector.project(role),
                waitingConfig.rolePool().enabled(role.id()), presetRoles.contains(role.id())))
            .toList();
        return new net.methanium.veiled.network.view.RoleSetupView(presetId, roles);
    }

    public void toggleHand(UUID matchId, UUID playerId) {
        requireSession(matchId);
        if (session() != null) session().requireParticipant(playerId);
        HandState state = hands.toggle(playerId);
        broadcastHandState(playerId, state);
        if (session() != null) session().views().publishAll();
    }

    private void broadcastHandState(UUID playerId, HandState state) {
        HandStatePayload payload = new HandStatePayload(playerId, state);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) ServerPlayNetworking.send(player, payload);
    }

    private void synchronizeHands(ServerPlayer target) {
        for (var entry : hands.snapshot().entrySet()) {
            ServerPlayNetworking.send(target, new HandStatePayload(entry.getKey(), entry.getValue()));
        }
    }

    public HandStateService hands() { return hands; }
    public GameState state() { return session() == null ? GameState.WAITING : GameState.PLAYING; }
    public GameSession session() { return activeMatch == null ? null : activeMatch.session(); }
    public List<net.methanium.veiled.debug.AuditEntry> auditEntries() {
        return session() == null ? List.of() : session().auditEntries();
    }
    public WaitingConfig waitingConfig() { return waitingConfig; }

    public List<UUID> lobbyPlayers() {
        return session() == null ? waitingParticipants() : session().players().stream().map(GamePlayer::id).toList();
    }

    public List<UUID> waitingParticipants() {
        return server.getPlayerList().getPlayers().stream()
            .filter(this::eligibleForMatch)
            .map(ServerPlayer::getUUID)
            .toList();
    }

    private boolean eligibleForMatch(ServerPlayer player) {
        GameType gameMode = player.gameMode();
        return gameMode == GameType.SURVIVAL || gameMode == GameType.ADVENTURE;
    }

    public boolean inventoryRestricted(ServerPlayer player) {
        return eligibleForMatch(player);
    }

    private void enforceInventories() {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!inventoryRestricted(player)) continue;
            if (VeiledInventoryPolicy.enforceRestrictedStorage(player)) {
                net.methanium.veiled.Veiled.LOGGER.warn(
                    "Removed items from disabled inventory slots for {}",
                    player.getGameProfile().name()
                );
            }
        }
    }

    public void selectMap(String id) {
        requireWaiting();
        maps.require(id);
        waitingConfig = waitingConfig.withMapId(id);
        ConfigStore.saveWaitingConfig(waitingConfig);
    }

    public void selectPreset(String id) {
        requireWaiting();
        content.preset(id);
        waitingConfig = waitingConfig.withPresetId(id);
        ConfigStore.saveWaitingConfig(waitingConfig);
    }

    public void reloadConfig() {
        requireWaiting();
        WaitingConfig loaded = ConfigStore.loadWaitingConfig();
        if (loaded.mapId() == null || maps.get(loaded.mapId()) == null) throw new IllegalArgumentException("Unknown configured map: " + loaded.mapId());
        content.preset(loaded.presetId());
        ConfigValidator.validate(loaded);
        waitingConfig = loaded;
    }

    public void saveConfig() {
        requireWaiting();
        ConfigValidator.validate(waitingConfig);
        ConfigStore.saveWaitingConfig(waitingConfig);
    }

    public MapRepository maps() { return maps; }
    public MapAdministrationService mapAdmin() { return mapAdmin; }

    public net.methanium.veiled.map.MapCompatibilityReport analyzeMap(MapDefinition map, int playerCount) {
        net.methanium.veiled.world.WorldState state = worldHost.templateState(map);
        return maps.analyzeCompatibility(map, playerCount, waitingConfig.gameConfig(), state);
    }

    public void openMapEditor(ServerPlayer editor, String mapId) { editorWorlds.open(editor, mapId); }
    public void migrateLegacyMap(ServerPlayer administrator, String mapId) {
        requireWaiting();
        if (mapAdmin.hasActiveSessions()) throw new VeiledOperationException("Close active map editors before migrating a map.");
        editorWorlds.migrateLegacy(administrator, mapId);
    }
    public void createMapEditor(ServerPlayer editor, String mapId, double radius) { editorWorlds.create(editor, mapId, radius); }
    public void importMapEditor(ServerPlayer editor, String mapId, String directory, double radius) {
        java.nio.file.Path path = java.nio.file.Path.of(directory);
        if (path.isAbsolute() || path.normalize().startsWith("..")) {
            throw new IllegalArgumentException("Use a world directory inside the server folder");
        }
        editorWorlds.create(editor, mapId, radius,
            new net.methanium.veiled.world.WorldSource.Directory(path, "minecraft:overworld"));
    }
    public void cloneMapEditor(ServerPlayer editor, String mapId, String dimension, double radius) {
        editorWorlds.create(editor, mapId, radius, new net.methanium.veiled.world.WorldSource.ExistingLevel(dimension));
    }
    public void saveMapEditor(ServerPlayer editor) { editorWorlds.save(editor); }
    public void cancelMapEditor(ServerPlayer editor) { editorWorlds.cancel(editor); }
    public void closeMapEditor(ServerPlayer editor) { editorWorlds.close(editor); }

    public boolean restrictedPlayer(ServerPlayer player) {
        if (player.isCreative() || player.isSpectator()) return false;
        return session() != null
            ? session().findPlayer(player.getUUID()) != null
            : eligibleForMatch(player);
    }

    public void reloadMaps() {
        requireWaiting();
        if (mapAdmin.hasActiveSessions()) throw new IllegalStateException("Cannot reload maps while a map is being edited");
        maps.reload();
    }

    public void gotoMap(UUID playerId, String id) {
        requireWaiting();
        MapDefinition map = maps.get(id);
        ServerPlayer player = server.getPlayerList().getPlayer(playerId);
        if (map == null) throw new IllegalArgumentException("Unknown map: " + id);
        requireUsableMapWorld(map);
        if (player == null) throw new IllegalArgumentException("Player is offline");
        releaseMapPreview(playerId);
        RuntimeMap preview = worldHost.createPreviewWorld(map, playerId);
        mapPreviews.put(playerId, preview);
        MinecraftPlayerAdapter.teleport(player, preview.level(), map.daySpawn());
        player.setGameMode(GameType.CREATIVE);
    }

    private void requireUsableMapWorld(MapDefinition map) {
        if (net.methanium.veiled.map.MapDefinitionMigration.isLegacyWorldReference(map)) {
            throw new VeiledOperationException("Map '" + map.id() + "' still uses legacy world '"
                + map.worldTemplateId() + "'. Migrate it with /veiled map migrate-world " + map.id() + ".");
        }
        if (worldHost.templateState(map) != net.methanium.veiled.world.WorldState.AVAILABLE) {
            throw new VeiledOperationException("Map '" + map.id() + "' is missing template "
                + map.worldTemplateId() + "@" + map.revision() + ".");
        }
    }

    public void nominate(UUID matchId, UUID nominator, UUID nominee) { requireSession(matchId).nominate(nominator, nominee); }
    public void selectAbility(UUID matchId, UUID actor, UUID abilityInstance, AbilityTarget target) {
        requireSession(matchId).selectAbility(actor, abilityInstance, target);
    }
    public void clearAbilityDecision(UUID matchId, UUID actor, UUID abilityInstance) {
        requireSession(matchId).clearNightDecision(actor, abilityInstance);
    }

    public void passAbility(UUID matchId, UUID actor, UUID abilityInstance) {
        requireSession(matchId).passAbility(actor, abilityInstance);
    }
    public void readyNight(UUID matchId, UUID playerId) { requireSession(matchId).readyNight(playerId); }
    public void answerPrompt(UUID matchId, UUID player, UUID prompt, AbilityTarget target) {
        requireSession(matchId).answerPrompt(player, prompt, target);
    }
    public void skipPrompt(UUID matchId, UUID player, UUID prompt) { requireSession(matchId).skipPrompt(player, prompt); }

    public void forceNightProgress() {
        GameSession active = requireSession();
        switch (active.phase()) {
            case NIGHT_SELECTION -> {
                active.forceCloseNightSelection();
            }
            case NIGHT_RESOLUTION -> {
                if (!active.prompts().hasPending()) {
                    throw new VeiledOperationException("Night resolution is not waiting for a prompt.");
                }
                int forced = active.prompts().forceResolvePending();
                active.audit("admin_force_night_prompts", Integer.toString(forced));
            }
            default -> throw new VeiledOperationException("The game is not waiting on night input.");
        }
        active.views().publishAll();
    }

    private GameSession requireSession() {
        GameSession active = session();
        if (active == null) throw new GameRuleException("NO_ACTIVE_GAME");
        return active;
    }

    private GameSession requireSession(UUID matchId) {
        GameSession active = requireSession();
        if (!active.matchId().value().equals(matchId)) throw new GameRuleException("STALE_MATCH");
        return active;
    }

    public void resynchronize(UUID playerId) {
        if (session() != null) session().views().publish(playerId);
    }

    public void finishSession(GameSession finished) {
        ActiveMatch active = activeMatch;
        if (active == null || active.session() != finished) return;
        RuntimeException failure = null;
        try {
            finished.shutdown();
        } catch (RuntimeException exception) {
            failure = exception;
        }
        boolean released = false;
        try {
            worldHost.release(active.runtimeMap());
            released = true;
        } catch (RuntimeException exception) {
            if (failure == null) failure = exception;
            else failure.addSuppressed(exception);
        }
        if (released) activeMatch = null;
        if (failure != null) throw failure;
    }

    public GameStartCheck checkStart() {
        requireWaiting();
        List<UUID> participants = List.copyOf(waitingParticipants());
        List<ValidationIssue> issues = new ArrayList<>();
        ConfigValidator.errors(waitingConfig).forEach(message -> issues.add(error("game.config.invalid", "config", message)));
        MapDefinition map = waitingConfig.mapId() == null ? null : maps.get(waitingConfig.mapId());
        if (map == null) issues.add(error("map.selection.missing", "mapId", "No map selected."));
        if (mapAdmin.hasActiveSessions()) {
            issues.add(error("map.edit.active", "map", "Finish or cancel map editing before starting a match."));
        }

        ArchetypePreset preset = null;
        if (waitingConfig.presetId() == null) issues.add(error("preset.selection.missing", "presetId", "No role preset selected."));
        else preset = content.presets().get(waitingConfig.presetId());
        if (waitingConfig.presetId() != null && preset == null) {
            issues.add(error("preset.unknown", "presetId", "Unknown preset: " + waitingConfig.presetId()));
        }
        int playerCount = participants.size();
        if (preset != null && !preset.supports(playerCount)) issues.add(error("preset.player_count.unsupported", "presetId", "Preset does not support " + playerCount + " players."));
        if (preset != null && preset.supports(playerCount) && preset.countsFor(playerCount).total() != playerCount) {
            issues.add(error("preset.player_count.mismatch", "presetId", "Preset role count does not match lobby players."));
        }
        if (map != null) {
            try {
                requireUsableMapWorld(map);
            } catch (VeiledOperationException exception) {
                issues.add(error("map.world.unavailable", "worldTemplateId", exception.getMessage()));
            }
            if (!net.methanium.veiled.map.MapDefinitionMigration.isLegacyWorldReference(map)) {
                issues.addAll(analyzeMap(map, playerCount).validation().issues());
            }
        }
        return new GameStartCheck(participants, issues);
    }

    public List<String> startErrors() {
        return checkStart().issues().stream().filter(issue -> issue.severity() == IssueSeverity.ERROR)
            .map(ValidationIssue::message).toList();
    }

    private static ValidationIssue error(String code, String path, String message) {
        return new ValidationIssue(IssueSeverity.ERROR, code, path, message);
    }

    private void requireWaiting() {
        if (session() != null) throw new GameRuleException("WAITING_STATE_REQUIRED");
    }

    public boolean stopGame() {
        GameSession active = session();
        if (active == null) return false;
        finishSession(active);
        return true;
    }

    public void shutdown() {
        RuntimeException failure = null;
        try {
            stopGame();
        } catch (RuntimeException exception) {
            failure = exception;
        }
        try {
            editorWorlds.shutdown();
        } catch (RuntimeException exception) {
            if (failure == null) failure = exception;
            else failure.addSuppressed(exception);
        }
        try {
            clearMapPreviews();
        } catch (RuntimeException exception) {
            if (failure == null) failure = exception;
            else failure.addSuppressed(exception);
        }
        if (failure != null) throw failure;
    }

    private void releaseMapPreview(UUID playerId) {
        RuntimeMap preview = mapPreviews.remove(playerId);
        if (preview == null) return;
        try {
            ServerPlayer player = server.getPlayerList().getPlayer(playerId);
            if (player != null && player.level() == preview.level()) {
                WorldLocation lobby = worldHost.lobby();
                MinecraftPlayerAdapter.teleport(player, lobby.level(), lobby.position());
            }
            worldHost.release(preview);
        } catch (RuntimeException failure) {
            mapPreviews.putIfAbsent(playerId, preview);
            throw failure;
        }
    }

    private void clearMapPreviews() {
        RuntimeException failure = null;
        for (UUID editor : List.copyOf(mapPreviews.keySet())) {
            try {
                releaseMapPreview(editor);
            } catch (RuntimeException exception) {
                if (failure == null) failure = exception;
                else failure.addSuppressed(exception);
            }
        }
        if (failure != null) throw failure;
    }

    public void onConnect(ServerPlayer player) {
        synchronizeHands(player);
        if (inventoryRestricted(player)) InventoryPolicy.clear(player);
        if (session() == null) {
            player.setInvisible(false);
            player.setGlowingTag(false);
            return;
        }
        GameSession active = session();
        GamePlayer gamePlayer = active.findPlayer(player.getUUID());
        if (gamePlayer == null) {
            player.setGameMode(GameType.ADVENTURE);
            WorldLocation lobby = worldHost.lobby();
            MinecraftPlayerAdapter.teleport(player, lobby.level(), lobby.position());
            return;
        }
        gamePlayer.setConnected(true);
        active.restoreMatchState(player.getUUID());
    }

    public void onDisconnect(ServerPlayer player) {
        if (inventoryRestricted(player)) InventoryPolicy.clear(player);
        UUID playerId = player.getUUID();
        HandState previous = hands.get(playerId);
        hands.clear(playerId);
        if (previous == HandState.UP) broadcastHandState(playerId, HandState.DOWN);
        releaseMapPreview(playerId);
        editorWorlds.abandon(player);
        if (session() == null) {
            mapAdmin.abandon(playerId);
            return;
        }
        GamePlayer gamePlayer = session().findPlayer(playerId);
        if (gamePlayer != null) gamePlayer.setConnected(false);
    }
}
