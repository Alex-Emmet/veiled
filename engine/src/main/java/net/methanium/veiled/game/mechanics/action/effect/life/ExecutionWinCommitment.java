package net.methanium.veiled.game.mechanics.action.effect.life;

import java.util.UUID;

import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.death.life.LifeBoundary;
import net.methanium.veiled.game.mechanics.win.model.WinPriority;

public record ExecutionWinCommitment(UUID executionTarget, Long nominationId, int expiresAfterRound,
        Team winningTeam, WinPriority priority, String ruleId, String descriptionTranslationKey,
        LifeBoundary ownerLife) {
    public ExecutionWinCommitment(UUID executionTarget, Long nominationId, int expiresAfterRound,
            Team winningTeam, WinPriority priority, String ruleId, String descriptionTranslationKey) {
        this(executionTarget, nominationId, expiresAfterRound, winningTeam, priority, ruleId,
            descriptionTranslationKey, null);
    }
}
