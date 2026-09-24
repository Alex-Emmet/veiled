package net.methanium.veiled.game.core;

import java.util.Set;

import net.methanium.veiled.game.status.StatusDefinition;
import net.methanium.veiled.game.status.StatusExpiry;
import net.methanium.veiled.game.status.StatusFlag;

public final class CoreStatuses {
    private CoreStatuses() {}

    public static final StatusDefinition POISONED = new StatusDefinition(
        "poisoned", "status.veiled.poisoned", StatusExpiry.END_OF_DAY,
        Set.of(StatusFlag.POISONED), true);
    public static final StatusDefinition WITCH_CURSE = new StatusDefinition(
        "witch_curse", "status.veiled.witch_curse", StatusExpiry.END_OF_DAY, Set.of(), true);
    public static final StatusDefinition VOTE_CURSE = new StatusDefinition(
        "vote_curse", "status.veiled.vote_curse", StatusExpiry.END_OF_DAY, Set.of(), true);
}
