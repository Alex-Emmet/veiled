package net.methanium.veiled.network.view;

public record RolePublicView(
    String id,
    String name,
    String description,
    String team,
    String archetype,
    int complexity,
    int stability,
    int mimicry
) {}
