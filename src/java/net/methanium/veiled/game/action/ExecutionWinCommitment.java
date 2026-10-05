package net.methanium.veiled.game.action;

import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.win.WinPriority;

public record ExecutionWinCommitment(java.util.UUID executionTarget, Long nominationId, int expiresAfterRound,
        Team winningTeam, WinPriority priority, String ruleId, String descriptionTranslationKey,
        Long ownerDeathExpiryAfterTick) {
    public ExecutionWinCommitment(java.util.UUID executionTarget, Long nominationId, int expiresAfterRound,
            Team winningTeam, WinPriority priority, String ruleId, String descriptionTranslationKey) {
        this(executionTarget, nominationId, expiresAfterRound, winningTeam, priority, ruleId,
            descriptionTranslationKey, null);
    }
}
