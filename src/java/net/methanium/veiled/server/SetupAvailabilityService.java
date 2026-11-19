package net.methanium.veiled.server;

import net.methanium.veiled.server.admin.*;

import net.methanium.veiled.server.presentation.*;

import net.methanium.veiled.server.runtime.*;
import net.methanium.veiled.server.setup.*;

import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.runtime.MapEditorWorldController;
import net.methanium.veiled.server.lobby.PublicLobbyCoordinator;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class SetupAvailabilityService {
    private final MinecraftServer server;
    private final BooleanSupplier waiting, activeMatch, startingMatch, failedStartCleanup;
    private final PublicLobbyCoordinator publicLobby;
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
    private boolean startReady;
    private record StartCheckInputs(WaitingConfig config, WaitingRoster.Snapshot roster, MapDefinition map,
            long roleAssignmentRevision) {}
    private StartCheckInputs startCheckInputs;

    SetupAvailabilityService(MinecraftServer server, BooleanSupplier waiting, BooleanSupplier activeMatch,
            BooleanSupplier startingMatch, BooleanSupplier failedStartCleanup, PublicLobbyCoordinator publicLobby,
            MapAdministrationService mapAdmin, MapEditorWorldController editorWorlds, MapPreviewCoordinator previews,
            MatchShutdownCoordinator shutdown, WaitingConfigurationCoordinator configuration, MatchMapSourceAccess matchMapSources,
            PlayerConnectionCoordinator connections, NextMatchRoleAdministration nextMatchRoles, MatchStartupCoordinator startup,
            WaitingRoomCoordinator roomPresence, MatchPacketSender send) {
        this.server = server; this.waiting = waiting; this.activeMatch = activeMatch; this.startingMatch = startingMatch;
        this.failedStartCleanup = failedStartCleanup; this.publicLobby = publicLobby; this.mapAdmin = mapAdmin;
        this.editorWorlds = editorWorlds; this.previews = previews; this.shutdown = shutdown; this.configuration = configuration;
        this.matchMapSources = matchMapSources; this.connections = connections; this.nextMatchRoles = nextMatchRoles;
        this.startup = startup; this.roomPresence = roomPresence; this.send = send;
    }

    public boolean canOpenLobbySetup(ServerPlayer player) {
        return SetupAuthority.mayEdit(server, player, waiting.getAsBoolean())
            && player.level() == publicLobby.currentDestination().level()
            && !mapAdmin.hasActiveSession(player.getUUID());
    }

    public void sendSetupSnapshot(ServerPlayer player, UUID requestId) {
        if (!canOpenLobbySetup(player)) throw new IllegalStateException("Match setup is not available");
        roomPresence.publish(player);
        send.send(player, configuration.setupSnapshot(requestId));
    }

    public AdministrationAvailability administrationAvailability(UUID administrator) {
        boolean active = activeMatch.getAsBoolean();
        boolean starting = startingMatch.getAsBoolean();
        boolean failedCleanup = failedStartCleanup.getAsBoolean();
        boolean editorOpen = administrator != null && mapAdmin.hasActiveSession(administrator);
        var workspace = administrator == null ? null : mapAdmin.workspaceFor(administrator);
        boolean editorLoading = administrator != null && editorWorlds.hasPendingPreparation(administrator);
        boolean operational = waiting.getAsBoolean();
        boolean canStart = operational
            && !mapAdmin.hasActiveSessions()
            && !editorWorlds.hasPendingPreparation()
            && !editorWorlds.hasRegisteredRuntimes()
            && !editorWorlds.hasDeferredCleanup()
            && !previews.hasAnyRuntimeOrCleanup()
            && !shutdown.hasPendingCleanup();
        if (canStart) {
            var map = configuration.waitingConfig().mapId() == null ? null : matchMapSources.matchMap(configuration.waitingConfig().mapId());
            var inputs = new StartCheckInputs(configuration.waitingConfig(), connections.waitingRosterSnapshot(), map, nextMatchRoles.revision());
            // Configuration and roster edits invalidate immediately. Refresh external artifacts once a second.
            if (!inputs.equals(startCheckInputs) || server.getTickCount() - startCheckTick >= 20) {
                boolean templateAvailable = map != null
                    && configuration.mapWorldState(map) == net.methanium.veiled.infrastructure.world.WorldState.AVAILABLE;
                startReady = templateAvailable && startup.checkStart().ready();
                startCheckInputs = inputs;
                startCheckTick = server.getTickCount();
            }
        } else {
            startCheckInputs = null;
        }

        return new AdministrationAvailability(
            operational,
            active,
            starting,
            failedCleanup,
            editorOpen,
            editorLoading,
            editorWorlds.hasDeferredCleanup(),
            canStart && startReady,
            shutdown.hasPendingCleanup(),
            workspace == null ? null : workspace.state(),
            administrator != null && previews.hasActivePreview(administrator),
            administrator != null && previews.hasPendingPreview(administrator)
        );
    }









}
