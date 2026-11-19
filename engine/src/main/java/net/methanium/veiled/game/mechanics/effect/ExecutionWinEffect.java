package net.methanium.veiled.game.mechanics.effect;

import net.methanium.veiled.game.mechanics.win.model.*;

import java.util.UUID;

import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.win.model.WinPriority;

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
