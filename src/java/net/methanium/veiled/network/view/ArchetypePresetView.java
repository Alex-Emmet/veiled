package net.methanium.veiled.network.view;

public record ArchetypePresetView(
    String id,
    int minimumPlayers,
    int maximumPlayers,
    int villagers,
    int burdeners,
    int accomplices,
    int instigators
) {}