package net.methanium.veiled.game.death;

import java.util.UUID;

/** Only an actually applied protection creates this fact, never an invalid execution. */
public record ExecutionProtectionPrevented(UUID victim, UUID source, String ruleId,
        net.methanium.veiled.game.history.HistoricalIdentity sourceIdentity,
        net.methanium.veiled.game.history.HistoricalIdentity victimIdentity) {
    public ExecutionProtectionPrevented(UUID victim, UUID source, String ruleId) { this(victim, source, ruleId, null, null); }
}
