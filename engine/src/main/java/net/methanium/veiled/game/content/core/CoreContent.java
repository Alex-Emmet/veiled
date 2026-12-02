package net.methanium.veiled.game.content.core;

public final class CoreContent {
    private static boolean initialized;
    private CoreContent() {}

    public static void initialize() {
        if (initialized) return;
        initialized = true;
        CoreAbilities.initialize();
        CoreActionPresentations.initialize();
        CoreRoles.initialize();
    }
}
