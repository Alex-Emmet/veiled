package net.methanium.veiled.game.mechanics.effect;

import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.death.life.LifeBoundary;
import net.methanium.veiled.game.mechanics.win.model.WinPriority;

public record ExecutionRegistrationWinEffect(CommittedEffectSource source, String registeredRoleId,
        Team winningTeam, WinPriority priority, String ruleId, String descriptionTranslationKey,
        CommittedEffectExpiry expiry, int expiresAfterRound, LifeBoundary ownerLife) {}
