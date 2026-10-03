package net.methanium.veiled.world;

public record WorldHostDiagnostics(int leases, int matchLeases, int editorLeases, int previewLeases,
        int preparationLeases, DynamicWorldDiagnostics backend, int acousticJobs, int acousticCache) {
    public WorldHostDiagnostics(int leases, int matchLeases, int editorLeases, int previewLeases,
            int preparationLeases, DynamicWorldDiagnostics backend) {
        this(leases, matchLeases, editorLeases, previewLeases, preparationLeases, backend, 0, 0);
    }
}
