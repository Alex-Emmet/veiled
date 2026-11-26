package net.methanium.veiled.server;

import net.methanium.veiled.server.admin.*;

import net.methanium.veiled.server.presentation.*;

import net.methanium.veiled.server.runtime.*;
import net.methanium.veiled.server.setup.*;

import java.util.UUID;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.infrastructure.world.WorldState;
import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.runtime.MapEditorWorldController;
import net.methanium.veiled.server.lobby.PublicLobbyCoordinator;
import net.methanium.veiled.server.spatial.PlayerSceneTransitionService;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class SetupAvailabilityService {
    private final MinecraftServer server;
    private final BooleanSupplier waiting, activeMatch, startingMatch, failedStartCleanup;
    private final PublicLobbyCoordinator publicLobby;
    private final PlayerSceneTransitionService scenes;
    private final boolean hosted;
    private final MapAdministrationService mapAdmin;
    private final MapEditorWorldController editorWorlds;
    private final MapPreviewCoordinator previews;
    private final MatchShutdownCoordinator shutdown;
    private final WaitingConfigurationCoordinator configuration;
    private final MatchMapSourceAccess matchMapSources;
    private final PlayerConnectionCoordinator connections;
    private final NextMatchRoleAdministration nextMatchRoles;
    private final MatchStartupCoordinator startup;
    private final WaitingRoomCoordinator roomPresence;
    private final MatchPacketSender send;
    private int startCheckTick = Integer.MIN_VALUE;
    private List<ValidationIssue> startIssues = List.of();
    private record StartCheckInputs(WaitingConfig config, WaitingRoster.Snapshot roster, MapDefinition map, WorldState publicationState,
            List<String> participationEvidenceIssues, long roleAssignmentRevision, boolean saving, boolean storageUncertain,
            boolean rosterAnalysisFinished) {}
    private StartCheckInputs startCheckInputs;

    SetupAvailabilityService(MinecraftServer server, BooleanSupplier waiting, BooleanSupplier activeMatch,
            BooleanSupplier startingMatch, BooleanSupplier failedStartCleanup, PublicLobbyCoordinator publicLobby,
            PlayerSceneTransitionService scenes, boolean hosted,
            MapAdministrationService mapAdmin, MapEditorWorldController editorWorlds, MapPreviewCoordinator previews,
            MatchShutdownCoordinator shutdown, WaitingConfigurationCoordinator configuration, MatchMapSourceAccess matchMapSources,
            PlayerConnectionCoordinator connections, NextMatchRoleAdministration nextMatchRoles, MatchStartupCoordinator startup,
            WaitingRoomCoordinator roomPresence, MatchPacketSender send) {
        this.server = server; this.waiting = waiting; this.activeMatch = activeMatch; this.startingMatch = startingMatch;
        this.failedStartCleanup = failedStartCleanup; this.publicLobby = publicLobby; this.mapAdmin = mapAdmin;
        this.scenes = scenes; this.hosted = hosted;
        this.editorWorlds = editorWorlds; this.previews = previews; this.shutdown = shutdown; this.configuration = configuration;
        this.matchMapSources = matchMapSources; this.connections = connections; this.nextMatchRoles = nextMatchRoles;
        this.startup = startup; this.roomPresence = roomPresence; this.send = send;
    }

    public boolean canOpenLobbySetup(ServerPlayer player) {
        if (!SetupAuthority.mayEdit(server, player, waiting.getAsBoolean())
                || mapAdmin.hasActiveSession(player.getUUID())) return false;
        if (hosted) return player.level() == publicLobby.currentDestination().level();
        if (previews.hasMapPreview(player.getUUID())) return false;

        return switch (publicLobby.availability().destination()) {
            case FALLBACK -> scenes.isFallbackWaiting(player);
            case PUBLIC_LOBBY -> publicLobby.readyLobby().filter(runtime -> runtime.contains(player)).isPresent();
            case RECOVERY, UNAVAILABLE -> false;
        };
    }

    public void sendSetupSnapshot(ServerPlayer player, UUID requestId) {
        if (!canOpenLobbySetup(player)) throw new IllegalStateException("Match setup is not available");
        roomPresence.publish(player);
        send.send(player, configuration.setupSnapshot(requestId));
    }

    public void sendSetupResult(ServerPlayer player, SetupApplyResultPayload result) {
        if (server.getPlayerList().getPlayer(player.getUUID()) != player || !roomPresence.epoch().equals(result.roomEpoch())) return;
        try {
            send.send(player, result);
            if (canOpenLobbySetup(player)) sendSetupSnapshot(player, SetupSnapshotPayload.PUSH);
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.warn("Setup result delivery failed; the recorded result remains available", failure);
        }
    }

    public AdministrationAvailability administrationAvailability(UUID administrator) {
        boolean active = activeMatch.getAsBoolean();
        boolean starting = startingMatch.getAsBoolean();
        boolean failedCleanup = failedStartCleanup.getAsBoolean();
        boolean editorOpen = administrator != null && mapAdmin.hasActiveSession(administrator);
        var workspace = administrator == null ? null : mapAdmin.workspaceFor(administrator);
        boolean editorLoading = administrator != null && editorWorlds.hasPendingPreparation(administrator);
        boolean operational = waiting.getAsBoolean();

        return new AdministrationAvailability(
            operational,
            active,
            starting,
            failedCleanup,
            editorOpen,
            editorLoading,
            editorWorlds.hasDeferredCleanup(),
            startAssessment().stream().noneMatch(issue -> issue.severity() == IssueSeverity.ERROR),
            shutdown.hasPendingCleanup(),
            workspace == null ? null : workspace.state(),
            administrator != null && previews.hasActivePreview(administrator),
            administrator != null && previews.hasPendingPreview(administrator)
        );
    }

    public List<ValidationIssue> startAssessment() {
        if (!waiting.getAsBoolean()) {
            startCheckInputs = null;
            return List.of(new ValidationIssue(IssueSeverity.ERROR,
                startingMatch.getAsBoolean() ? "game.start.pending" : "game.cleanup.pending", "runtime", List.of()));
        }
        var config = configuration.waitingConfig();
        var map = config.mapId() == null ? null : matchMapSources.matchMap(config.mapId());
        var publicationState = map == null ? null : matchMapSources.publishedMatchState(map).orElse(null);
        var inputs = new StartCheckInputs(config, connections.waitingRosterSnapshot(), map, publicationState,
            connections.participationEvidenceIssues(connections.requestedRosterSnapshot().participants()),
            nextMatchRoles.revision(), connections.rosterSaving() || configuration.saving(), configuration.uncertain(),
            configuration.waitingPublicRoster().completion().isDone());
        int tick = server.getTickCount();
        if (!inputs.equals(startCheckInputs) || tick - startCheckTick >= 20) {
            var issues = new java.util.ArrayList<>(startup.checkStart().issues());
            if (map != null && (publicationState == null ? configuration.mapWorldState(map) : publicationState) != WorldState.AVAILABLE) {
                issues.add(new ValidationIssue(IssueSeverity.ERROR, "game.start.unavailable", "map", List.of()));
            }
            startIssues = List.copyOf(issues);
            startCheckInputs = inputs;
            startCheckTick = tick;
        }
        return startIssues;
    }









}
