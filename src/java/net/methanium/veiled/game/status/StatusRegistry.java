package net.methanium.veiled.game.status;

import net.methanium.veiled.game.production.ProductionStatuses;

public final class StatusRegistry {
    public static final StatusDefinition
        INFORMATION_POISON =
            ProductionStatuses.INFORMATION_POISON;

    public static final StatusDefinition WITCH_CURSE = ProductionStatuses.WITCH_CURSE;

    public static void initialize() {}
}
