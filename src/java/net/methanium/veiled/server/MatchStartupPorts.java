package net.methanium.veiled.server;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.role.roster.search.RosterAllocator;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyValidator;
import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.persistence.MapStorageCoordinator;
import net.methanium.veiled.map.runtime.MapEditorWorldController;
import net.methanium.veiled.server.admin.NextMatchRoleAdministration;
import net.methanium.veiled.server.hosting.map.HostedMapService;
import net.methanium.veiled.server.presentation.MatchClientLifecyclePublisher;
import net.methanium.veiled.server.runtime.RuntimeDiagnostics;
import net.methanium.veiled.server.setup.WaitingRoster;

final class MatchStartupPorts {
    interface Setup {
        WaitingConfigurationCoordinator configuration();
        boolean storageBusy();
        boolean saving();
    }
    interface Roster {
        void resetHands();
        int roomSize();
        WaitingRoster.Snapshot requestedSnapshot();
        void ensureParticipationEvidence();
        List<String> participationEvidenceIssues(List<UUID> participants);
        WaitingRoster.Snapshot snapshot();
        NextMatchRoleAdministration roles();
        RosterAllocator allocator();
        ContentCatalog content();
        RoleSynergyValidator synergy();
    }
    interface Workspaces {
        boolean previewPending();
        boolean previewActive();
        boolean previewCleanup();
        boolean editorActive();
        boolean editorRegistered();
        boolean editorCleanup();
        boolean editorPreparing();
    }
    interface Output {
        PerformanceRegistry performance();
        void ended(UUID match);
    }
    record Ports(Setup setup, Roster roster, Workspaces workspaces, Output output) {}

    private MatchStartupPorts() {}
    static Ports assemble(WaitingConfigurationCoordinator configuration,
            MapStorageCoordinator storage,
            HostedMapService hostedMaps,
            PlayerConnectionCoordinator connections, NextMatchRoleAdministration roles, RosterAllocator allocator,
            ContentCatalog content, RoleSynergyValidator synergy, MapPreviewCoordinator previews,
            MapAdministrationService mapAdmin,
            MapEditorWorldController editorWorlds,
            RuntimeDiagnostics diagnostics,
            MatchClientLifecyclePublisher lifecycle) {
        return new Ports(new Setup() {
            public WaitingConfigurationCoordinator configuration() { return configuration; }
            public boolean storageBusy() { return storage.busy(); }
            public boolean saving() {
                return connections.rosterSaving() || configuration.blocked() || hostedMaps != null && hostedMaps.startBlocked();
            }
        }, new Roster() {
            public void resetHands() { connections.resetHands(); }
            public int roomSize() { return connections.waitingPlayerStatuses().size(); }
            public WaitingRoster.Snapshot requestedSnapshot() { return connections.requestedRosterSnapshot(); }
            public void ensureParticipationEvidence() { connections.ensureParticipationEvidence(); }
            public List<String> participationEvidenceIssues(List<UUID> participants) {
                return connections.participationEvidenceIssues(participants);
            }
            public WaitingRoster.Snapshot snapshot() { return connections.waitingRosterSnapshot(); }
            public NextMatchRoleAdministration roles() { return roles; }
            public RosterAllocator allocator() { return allocator; }
            public ContentCatalog content() { return content; }
            public RoleSynergyValidator synergy() { return synergy; }
        }, new Workspaces() {
            public boolean previewPending() { return !previews.pendingPreviews.isEmpty(); }
            public boolean previewActive() { return !previews.mapPreviews.isEmpty(); }
            public boolean previewCleanup() { return !previews.deferredPreviewCleanup.isEmpty(); }
            public boolean editorActive() { return mapAdmin.hasActiveSessions(); }
            public boolean editorRegistered() { return editorWorlds.hasRegisteredRuntimes(); }
            public boolean editorCleanup() { return editorWorlds.hasDeferredCleanup(); }
            public boolean editorPreparing() { return editorWorlds.hasPendingPreparation(); }
        }, new Output() {
            public PerformanceRegistry performance() { return diagnostics.performance(); }
            public void ended(UUID match) { lifecycle.recordEndedMatch(match); }
        });
    }
}
