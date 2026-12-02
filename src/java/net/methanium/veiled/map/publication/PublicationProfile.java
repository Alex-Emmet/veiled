package net.methanium.veiled.map.publication;

import net.methanium.veiled.map.model.MapKind;

import net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode;

public enum PublicationProfile {
    MATCH, LOBBY;

    public static PublicationProfile forKind(MapKind kind) {
        return switch (kind) { case MATCH -> MATCH; case LOBBY -> LOBBY; };
    }

    public NavigationPublicationMode navigationMode(NavigationPublicationMode configured) {
        return this == LOBBY ? NavigationPublicationMode.REQUIRED : configured;
    }

    public PublicationRequirements requirements(boolean navigationPresent) {
        if (this == LOBBY && !navigationPresent) throw new IllegalArgumentException("Lobby navigation is required");
        return new PublicationRequirements(true, navigationPresent, true);
    }
}
