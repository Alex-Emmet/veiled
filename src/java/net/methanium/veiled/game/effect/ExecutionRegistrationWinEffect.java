package net.methanium.veiled.game.effect;

import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.win.WinPriority;

public record ExecutionRegistrationWinEffect(CommittedEffectSource source, String registeredRoleId,
        Team winningTeam, WinPriority priority, String ruleId, String descriptionTranslationKey,
        CommittedEffectExpiry expiry, int expiresAfterRound, long ownerLifeSinceTick) {}
