package net.methanium.veiled.game.action;

import net.methanium.veiled.game.effect.CommittedEffectExpiry;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.win.WinPriority;

public record ExecutionRegistrationWinCommitment(String registeredRoleId, Team winningTeam,
        WinPriority priority, String ruleId, String descriptionTranslationKey,
        CommittedEffectExpiry expiry) {}
