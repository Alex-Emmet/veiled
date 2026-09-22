package net.methanium.veiled.game.production;

import java.util.Set;

import net.methanium.veiled.game.status.StatusDefinition;
import net.methanium.veiled.game.status.StatusExpiry;
import net.methanium.veiled.game.status.StatusFlag;

public final class ProductionStatuses {
    private ProductionStatuses() {}

    public static final StatusDefinition POISONED = new StatusDefinition(
        "poisoned", "status.veiled.poisoned", StatusExpiry.END_OF_DAY,
        Set.of(StatusFlag.POISONED));
    public static final StatusDefinition WITCH_CURSE = new StatusDefinition(
        "witch_curse", "status.veiled.witch_curse", StatusExpiry.END_OF_DAY, Set.of());
}
