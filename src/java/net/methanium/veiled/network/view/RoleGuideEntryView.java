package net.methanium.veiled.network.view;

public record RoleGuideEntryView(
    RolePublicView role,
    RoleGuideCategory category,
    boolean ownRole,
    boolean guessable
) {}
