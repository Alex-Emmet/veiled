package net.methanium.veiled.game.action;

import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.win.WinPriority;

public record ExecutionWinCommitment(java.util.UUID executionTarget, long nominationId, int expiresAfterRound,
        Team winningTeam, WinPriority priority, String ruleId, String descriptionTranslationKey) {}
