package net.methanium.veiled.game.effect;

import java.util.UUID;

import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.win.WinPriority;

public record ExecutionWinEffect(CommittedEffectSource source, UUID executionTarget, Long nominationId,
        int expiresAfterRound, Team winningTeam, WinPriority priority, String ruleId,
        String descriptionTranslationKey, Long ownerDeathExpiryAfterTick) {
    public ExecutionWinEffect(CommittedEffectSource source, UUID executionTarget, long nominationId,
            int expiresAfterRound, Team winningTeam, WinPriority priority, String ruleId,
            String descriptionTranslationKey) {
        this(source, executionTarget, nominationId, expiresAfterRound, winningTeam, priority,
            ruleId, descriptionTranslationKey, null);
    }
}
