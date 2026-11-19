package net.methanium.veiled.game.content.core;

import java.util.Set;

import net.methanium.veiled.game.mechanics.status.StatusDefinition;
import net.methanium.veiled.game.mechanics.status.StatusExpiry;
import net.methanium.veiled.game.mechanics.status.StatusFlag;

public final class CoreStatuses {
    private CoreStatuses() {}

    public static final StatusDefinition POISON_PROTECTION = new StatusDefinition(
        "poison_protection", "status.veiled.poison_protection", StatusExpiry.START_OF_MORNING,
        Set.of(StatusFlag.POISON_IMMUNE));

    public static final StatusDefinition POISONED = new StatusDefinition(
        "poisoned", "status.veiled.poisoned", StatusExpiry.END_OF_DAY,
        Set.of(StatusFlag.POISONED), true);
    public static final StatusDefinition WITCH_CURSE = new StatusDefinition(
        "witch_curse", "status.veiled.witch_curse", StatusExpiry.END_OF_DAY, Set.of(), true);
    public static final StatusDefinition VOTE_CURSE = new StatusDefinition(
        "vote_curse", "status.veiled.vote_curse", StatusExpiry.END_OF_DAY, Set.of(), true);
    public static final StatusDefinition ADVOCATE_PROTECTION = new StatusDefinition(
        "advocate_protection", "status.veiled.advocate_protection", StatusExpiry.END_OF_DAY, Set.of());
    public static final StatusDefinition AGITATOR_MARK = new StatusDefinition(
        "agitator_mark", "status.veiled.agitator_mark", StatusExpiry.END_OF_DAY, Set.of());
    public static final StatusDefinition PARDONER_PROTECTION = new StatusDefinition(
        "pardoner_protection", "status.veiled.pardoner_protection", StatusExpiry.END_OF_DAY, Set.of());
    public static final StatusDefinition FEARMONGER_MARK = new StatusDefinition(
        "fearmonger_mark", "status.veiled.fearmonger_mark", StatusExpiry.END_OF_DAY, Set.of());
    public static final StatusDefinition DEVOURED = new StatusDefinition(
        "devoured", "status.veiled.devoured", StatusExpiry.PERMANENT,
        Set.of(StatusFlag.DUD_ABILITIES), false);
    public static final StatusDefinition PLAGUE_INFECTED = new StatusDefinition(
        "plague_infected", "status.veiled.plague_infected", StatusExpiry.PERMANENT, Set.of(), true);
}
