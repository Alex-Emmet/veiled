package net.methanium.veiled.infrastructure.world;

import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.world.preparation.ArtifactResidency;
import net.methanium.veiled.infrastructure.world.runtime.DynamicWorldDiagnostics;

public record WorldHostDiagnostics(int leases, int matchLeases, int editorLeases, int previewLeases,
        int preparationLeases, DynamicWorldDiagnostics backend, int acousticJobs, int acousticCache, int lobbyLeases,
        ArtifactResidency.Status artifactMemory, int pendingArtifactLoads, NavigationAccounting.Usage navigation,
        java.util.List<RetirementStatus> retirements) {
    public WorldHostDiagnostics {
        retirements = java.util.List.copyOf(retirements);
    }
    public WorldHostDiagnostics(int leases, int matchLeases, int editorLeases, int previewLeases,
            int preparationLeases, DynamicWorldDiagnostics backend, int acousticJobs, int acousticCache, int lobbyLeases) {
        this(leases, matchLeases, editorLeases, previewLeases, preparationLeases, backend, acousticJobs, acousticCache,
            lobbyLeases, new ArtifactResidency.Status(0, 0, 0, 0), 0, new NavigationAccounting.Usage(0, 0, 0), java.util.List.of());
    }
    public WorldHostDiagnostics(int leases, int matchLeases, int editorLeases, int previewLeases,
            int preparationLeases, DynamicWorldDiagnostics backend, int acousticJobs, int acousticCache) {
        this(leases, matchLeases, editorLeases, previewLeases, preparationLeases, backend, acousticJobs, acousticCache, 0);
    }
    public WorldHostDiagnostics(int leases, int matchLeases, int editorLeases, int previewLeases,
            int preparationLeases, DynamicWorldDiagnostics backend) {
        this(leases, matchLeases, editorLeases, previewLeases, preparationLeases, backend, 0, 0);
    }
}
