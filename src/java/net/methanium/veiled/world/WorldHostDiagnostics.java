package net.methanium.veiled.world;

public record WorldHostDiagnostics(int leases, int matchLeases, int editorLeases, int previewLeases,
        int preparationLeases, DynamicWorldDiagnostics backend) {}
