package net.methanium.veiled.game.history.life;

import net.methanium.veiled.game.history.HistoryFact;
import net.methanium.veiled.game.history.action.ActionExecutionId;

public record LethalAttemptDeathLink(long attemptFactId, long deathFactId, ActionExecutionId executionId)
        implements HistoryFact {
    public LethalAttemptDeathLink {
        if (attemptFactId <= 0 || deathFactId <= attemptFactId)
            throw new IllegalArgumentException("Invalid lethal attempt and death boundary");
    }
}
