package net.methanium.veiled.game.mechanics.action.effect.life;

import net.methanium.veiled.game.mechanics.win.model.*;

import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.win.model.WinPriority;

public record ExecutionWinCommitment(java.util.UUID executionTarget, Long nominationId, int expiresAfterRound,
        Team winningTeam, WinPriority priority, String ruleId, String descriptionTranslationKey,
        Long ownerDeathExpiryAfterTick) {
    public ExecutionWinCommitment(java.util.UUID executionTarget, Long nominationId, int expiresAfterRound,
            Team winningTeam, WinPriority priority, String ruleId, String descriptionTranslationKey) {
        this(executionTarget, nominationId, expiresAfterRound, winningTeam, priority, ruleId,
            descriptionTranslationKey, null);
    }
}
