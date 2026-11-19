package net.methanium.veiled.game.mechanics.death.model;

import java.util.UUID;

/** Only an actually applied protection creates this fact, never an invalid execution. */
public record ExecutionProtectionPrevented(UUID victim, UUID source, String ruleId,
        net.methanium.veiled.game.history.role.HistoricalIdentity sourceIdentity,
        net.methanium.veiled.game.history.role.HistoricalIdentity victimIdentity) implements net.methanium.veiled.game.history.HistoryFact {
    public ExecutionProtectionPrevented(UUID victim, UUID source, String ruleId) { this(victim, source, ruleId, null, null); }
}
