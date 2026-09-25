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
import net.methanium.veiled.map.MapRepository;
import net.methanium.veiled.map.MapStore;
import net.methanium.veiled.map.MapValidationService;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.map.ExistingLevelWorldManager;
import net.methanium.veiled.map.WorldManager;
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
    private final WorldManager worldManager;
    private final GameSessionFactory sessions;
    private final ContentCatalog content;
    private GameSession session;

    private static final int INVENTORY_SWEEP_INTERVAL = 20;

    public GameManager(MinecraftServer server) {
        this.server = server;
        MinecraftPresentation.clearStaleMatchTeam(server);
        waitingConfig = ConfigStore.loadWaitingConfig();
        MapValidationService validation = new MapValidationService();
        content = ContentCatalog.fromRegistries();
        maps = new MapRepository(new MapStore(net.fabricmc.loader.api.FabricLoader.getInstance()
            .getConfigDir().resolve("veiled").resolve("maps"), validation), validation);
        worldManager = new ExistingLevelWorldManager(server);
        sessions = new GameSessionFactory(server, hands, worldManager, MatchAuditStore.defaultStore(), content);
        mapAdmin = new MapAdministrationService(new MapEditorService(maps), () -> session == null);
    }

    public void tick() {
        long tick = server.getTickCount();
        if (tick % INVENTORY_SWEEP_INTERVAL == 0) enforceInventories();
        GameSession active = session;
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
        RoleRoster preparedRoster = new RosterAllocator(content).allocate(
            participants, preset, List.of(), new java.util.Random(matchSeed));
        List<String> rosterErrors = net.methanium.veiled.game.role.RosterPreflight.validate(
            preset, preparedRoster, waitingConfig.gameConfig(), content);
        if (!rosterErrors.isEmpty()) throw new VeiledOperationException(rosterErrors);

        GameSession candidate = sessions.create(waitingConfig, preset, participants, maps.require(waitingConfig.mapId()),
            preparedRoster, matchSeed);
        session = candidate;
        try {
            candidate.start();
        } catch (RuntimeException failure) {
            session = null;
            RuntimeException cleanup = null;
            try {
                candidate.shutdown();
            } catch (RuntimeException exception) {
                cleanup = exception;
            }
            if (cleanup != null) failure.addSuppressed(cleanup);
            throw failure;
        }
    }

    public void toggleHand(UUID playerId) {
        if (session != null) session.requireParticipant(playerId);
        HandState state = hands.toggle(playerId);
        broadcastHandState(playerId, state);
        if (session != null) session.views().publishAll();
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
    public GameState state() { return session == null ? GameState.WAITING : GameState.PLAYING; }
    public GameSession session() { return session; }
    public List<net.methanium.veiled.debug.AuditEntry> auditEntries() {
        return session == null ? List.of() : session.auditEntries();
    }
    public WaitingConfig waitingConfig() { return waitingConfig; }

    public List<UUID> lobbyPlayers() {
        return session == null ? waitingParticipants() : session.players().stream().map(GamePlayer::id).toList();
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
        net.methanium.veiled.world.WorldState state;
        try {
            worldManager.requireLoaded(map.worldTemplateId());
            state = net.methanium.veiled.world.WorldState.READY;
        } catch (RuntimeException failure) {
            state = net.methanium.veiled.world.WorldState.UNAVAILABLE;
        }
        return maps.analyzeCompatibility(map, playerCount, waitingConfig.gameConfig(), state);
    }

    public boolean restrictedPlayer(ServerPlayer player) {
        if (player.isCreative() || player.isSpectator()) return false;
        return session != null
            ? session.findPlayer(player.getUUID()) != null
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
        if (player == null) throw new IllegalArgumentException("Player is offline");
        worldManager.teleportEditor(player, map);
    }

    public void ready(UUID playerId) { requireSession().markReady(playerId); }
    public void nominate(UUID nominator, UUID nominee) { requireSession().nominate(nominator, nominee); }
    public void selectAbility(UUID actor, UUID abilityInstance, AbilityTarget target) {
        requireSession().selectAbility(actor, abilityInstance, target);
    }
    public void clearAbilitySelection(UUID actor, UUID abilityInstance) {
        requireSession().clearAbilitySelection(actor, abilityInstance);
    }
    public void answerPrompt(UUID player, UUID prompt, AbilityTarget target) {
        requireSession().answerPrompt(player, prompt, target);
    }
    public void skipPrompt(UUID player, UUID prompt) { requireSession().skipPrompt(player, prompt); }

    public void forceNightProgress() {
        GameSession active = requireSession();
        switch (active.phase()) {
            case NIGHT_SELECTION -> {
                active.actions().lockAllPlayers();
                active.audit("admin_force_night_selection", "forced unresolved selections");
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
        if (session == null) throw new GameRuleException("NO_ACTIVE_GAME");
        return session;
    }

    public void resynchronize(UUID playerId) {
        if (session != null) session.views().publish(playerId);
    }

    public void finishSession(GameSession finished) {
        if (session != finished) return;
        session = null;
        finished.shutdown();
    }

    public GameStartCheck checkStart() {
        requireWaiting();
        List<UUID> participants = List.copyOf(waitingParticipants());
        List<ValidationIssue> issues = new ArrayList<>();
        ConfigValidator.errors(waitingConfig).forEach(message -> issues.add(error("game.config.invalid", "config", message)));
        MapDefinition map = waitingConfig.mapId() == null ? null : maps.get(waitingConfig.mapId());
        if (map == null) issues.add(error("map.selection.missing", "mapId", "No map selected."));
        if (map != null && mapAdmin.hasActiveSessionFor(map.id())) {
            issues.add(error("map.edit.active", "map", "The selected map is currently being edited."));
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
        if (map != null) issues.addAll(analyzeMap(map, playerCount).validation().issues());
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
        if (session != null) throw new GameRuleException("WAITING_STATE_REQUIRED");
    }

    public boolean stopGame() {
        GameSession active = session;
        if (active == null) return false;
        session = null;
        active.shutdown();
        return true;
    }

    public void onConnect(ServerPlayer player) {
        synchronizeHands(player);
        if (inventoryRestricted(player)) InventoryPolicy.clear(player);
        if (session == null) {
            player.setInvisible(false);
            player.setGlowingTag(false);
            return;
        }
        GamePlayer gamePlayer = session.findPlayer(player.getUUID());
        if (gamePlayer == null) {
            player.setGameMode(GameType.ADVENTURE);
            return;
        }
        gamePlayer.setConnected(true);
        session.restoreMatchState(player.getUUID());
    }

    public void onDisconnect(ServerPlayer player) {
        if (inventoryRestricted(player)) InventoryPolicy.clear(player);
        UUID playerId = player.getUUID();
        HandState previous = hands.get(playerId);
        hands.clear(playerId);
        if (previous == HandState.UP) broadcastHandState(playerId, HandState.DOWN);
        if (session == null) {
            mapAdmin.abandon(playerId);
            return;
        }
        GamePlayer gamePlayer = session.findPlayer(playerId);
        if (gamePlayer != null) gamePlayer.setConnected(false);
    }
}
