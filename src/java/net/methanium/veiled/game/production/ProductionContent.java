package net.methanium.veiled.game.production;

public final class ProductionContent {
    private static boolean initialized;
    private ProductionContent() {}

    public static void initialize() {
        if (initialized) return;
        initialized = true;
        ProductionAbilities.initialize();
        ProductionRoles.initialize();
    }
}
