package net.methanium.veiled.server;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import net.methanium.veiled.config.ConfigValidator;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ShutdownProgress;
import net.methanium.veiled.game.MatchId;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.map.RuntimeMap;


final class MatchStartupCoordinator {
    private final GameManager manager;
    ActiveMatch activeMatch;
    PendingMatchStart pendingMatchStart;
    boolean cancelPendingMatchStart;
    record ActiveMatch(GameSession session, RuntimeMap runtimeMap) {}
    static final class PendingMatchStart {
        private final MatchId matchId;
        private GameSession session;
        private RuntimeMap runtime;
        private CompletableFuture<Void> ready;

        PendingMatchStart(MatchId matchId) { this.matchId = matchId; }
        MatchId matchId() { return matchId; }
        GameSession session() { return session; }
        RuntimeMap runtime() { return runtime; }
        CompletableFuture<Void> ready() { return ready; }
    }

    MatchStartupCoordinator(GameManager manager) { this.manager = manager; }

    void startGame() {
        manager.requireWaiting();
        GameStartCheck check = checkStart();
        if (!check.ready()) throw new VeiledOperationException(check.issues().stream()
            .filter(issue -> issue.severity() == IssueSeverity.ERROR).map(ValidationIssue::message).toList());
        manager.connections.resetHands();
        List<UUID> participants = List.copyOf(check.players());
        Set<UUID> connectedParticipants = Set.copyOf(check.connectedPlayers());
        Map<UUID, String> participantNames = Map.copyOf(check.playerNames());
        RosterConfiguration rosterConfiguration = manager.configuration.waitingConfig.roster().configuration();
        long matchSeed = new java.util.SplittableRandom().nextLong();
        RoleRoster preparedRoster = manager.rosterAllocator.allocate(
            participants, rosterConfiguration, List.of(),
            new java.util.Random(net.methanium.veiled.game.RandomDomain.ROSTER.seed(matchSeed)));
        List<String> rosterErrors = net.methanium.veiled.game.role.RosterPreflight.validate(
            rosterConfiguration, preparedRoster, manager.content);
        if (!rosterErrors.isEmpty()) throw new IllegalStateException("RosterPlanner produced an invalid roster: " + rosterErrors);
        MatchId matchId = MatchId.create();
        MapDefinition map = manager.maps.require(manager.configuration.waitingConfig.mapId());
        GameConfig effectiveConfig = manager.configuration.resolveGameConfig(map, manager.configuration.waitingConfig.gameOverrides());
        PendingMatchStart pending = new PendingMatchStart(matchId);
        cancelPendingMatchStart = false;
        try {
            pending.ready = manager.worldHost.createMatchWorldAsync(map, matchId).thenCompose(runtime -> {
                pending.runtime = runtime;
                if (cancelPendingMatchStart) return CompletableFuture.completedFuture(null);
                pending.session = manager.sessions.create(matchId, effectiveConfig, rosterConfiguration,
                    participants, connectedParticipants, participantNames, runtime, preparedRoster, matchSeed);
                for (var participant : pending.session.players()) {
                    participant.setConnected(manager.server.getPlayerList().getPlayer(participant.id()) != null);
                }
                return manager.worldHost.prepareMatchWorld(runtime);
            });
            pendingMatchStart = pending;
            manager.refreshAllCommandTreesNow();
        } catch (RuntimeException failure) {
            pendingMatchStart = null;
            RuntimeException cleanupFailure = manager.shutdown.cleanupFailedStart(
                matchId, pending.session(), pending.runtime(), manager.server.getTickCount());
            if (cleanupFailure != null) failure.addSuppressed(cleanupFailure);
            throw failure;
        }
    }

    void finishPendingMatchStart(long tick) {
        PendingMatchStart pending = pendingMatchStart;
        if (pending == null || !pending.ready().isDone()) return;
        pendingMatchStart = null;
        boolean cancelled = cancelPendingMatchStart;
        cancelPendingMatchStart = false;
        try {
            pending.ready().join();
            if (cancelled) {
                RuntimeException failure = manager.shutdown.cleanupFailedStart(
                    pending.matchId(), pending.session(), pending.runtime(), tick);
                if (failure != null) net.methanium.veiled.Veiled.LOGGER.error(
                    "Could not completely clean up cancelled match {}", pending.matchId(), failure);
                return;
            }
            manager.shutdown.finishRetryFailures = 0;
            manager.shutdown.finishRetryNotBeforeTick = 0;
            activeMatch = new ActiveMatch(pending.session(), pending.runtime());
            pending.session().start();
            manager.refreshAllCommandTreesNow();
        } catch (RuntimeException failure) {
            activeMatch = null;
            RuntimeException cleanup = manager.shutdown.cleanupFailedStart(
                pending.matchId(), pending.session(), pending.runtime(), tick);
            if (cleanup != null && cleanup != failure) failure.addSuppressed(cleanup);
            net.methanium.veiled.Veiled.LOGGER.error("Could not start match {} after map preparation",
                pending.matchId(), failure);
        } finally {
            manager.refreshAllCommandTreesNow();
        }
    }

    GameStartCheck checkStart() {
        if (manager.session() != null) throw new GameRuleException("WAITING_STATE_REQUIRED");
        WaitingRoster.Snapshot roster = manager.connections.waitingRosterSnapshot();
        List<UUID> participants = roster.participants();
        List<ValidationIssue> issues = new ArrayList<>();
        for (UUID participant : participants) {
            if (!roster.connectedParticipants().contains(participant)) issues.add(new ValidationIssue(
                IssueSeverity.WARNING, "player.roster.offline_explicit", "players", "Player "
                    + roster.names().getOrDefault(participant, participant.toString())
                    + " is explicitly included but currently offline."));
        }
        if (manager.shutdown.pendingFailedStartCleanup != null) issues.add(error("game.cleanup.pending", "runtime",
            "A failed match startup is still being cleaned up: " + manager.shutdown.failedStartCleanupStatus().orElseThrow().runtimeId()));
        if (pendingMatchStart != null) issues.add(error("game.start.pending", "runtime", "A match map is still loading."));
        if (!manager.previews.pendingPreviews.isEmpty()) issues.add(error("map.preview.pending", "runtime", "A map preview is still loading."));
        if (!manager.previews.mapPreviews.isEmpty()) issues.add(error("map.preview.active", "runtime", "Exit active map previews before starting a match."));
        if (!manager.previews.deferredPreviewCleanup.isEmpty()) issues.add(error("map.preview.cleanup", "runtime", "Map preview cleanup is pending."));
        ConfigValidator.errors(manager.configuration.waitingConfig).forEach(message -> issues.add(error("game.config.invalid", "config", message)));
        MapDefinition map = manager.configuration.waitingConfig.mapId() == null ? null : manager.maps.get(manager.configuration.waitingConfig.mapId());
        if (map == null) issues.add(error("map.selection.missing", "mapId", "No map selected."));
        if (manager.mapAdmin.hasActiveSessions()) {
            issues.add(error("map.edit.active", "map", "Finish or cancel map editing before starting a match."));
        }
        if (manager.editorWorlds.hasRegisteredRuntimes() && !manager.mapAdmin.hasActiveSessions()) {
            issues.add(error("map.edit.runtime_registered", "runtime", "A map editor runtime is still registered. "
                + "Clean it up before starting a match."));
        }
        if (manager.editorWorlds.hasDeferredCleanup()) {
            issues.add(error("map.cleanup.pending", "runtime", "A map editor runtime is still awaiting cleanup."));
        }
        if (manager.editorWorlds.hasPendingPreparation()) {
            issues.add(error("map.edit.pending", "runtime", "A map editor world is still loading."));
        }

        int playerCount = participants.size();
        RosterConfiguration rosterConfiguration = manager.configuration.waitingConfig.roster().configuration();
        manager.configuration.validateRosterConfiguration(rosterConfiguration, playerCount).issues().forEach(issue ->
            issues.add(error(issue.code(), "roster", issue.message())));
        if (map != null) {
            net.methanium.veiled.world.WorldState state = manager.configuration.mapWorldState(map);
            if (net.methanium.veiled.map.MapDefinitionMigration.isLegacyWorldReference(map)) {
                issues.add(error("map.world.legacy", "worldTemplateId", "Map '" + map.id()
                    + "' still uses legacy world '" + map.worldTemplateId() + "'. Migrate it before starting."));
            } else {
                issues.addAll(manager.configuration.analyzeMap(map, playerCount, state).validation().issues());
            }
        }
        return new GameStartCheck(participants, roster.connectedParticipants(), roster.names(), issues);
    }

    List<String> startErrors() {
        return checkStart().issues().stream().filter(issue -> issue.severity() == IssueSeverity.ERROR)
            .map(ValidationIssue::message).toList();
    }

    static ValidationIssue error(String code, String path, String message) {
        return new ValidationIssue(IssueSeverity.ERROR, code, path, message);
    }
}
