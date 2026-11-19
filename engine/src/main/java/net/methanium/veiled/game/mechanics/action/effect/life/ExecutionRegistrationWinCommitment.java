package net.methanium.veiled.game.mechanics.action.effect.life;

import net.methanium.veiled.game.mechanics.win.model.*;

import net.methanium.veiled.game.mechanics.effect.CommittedEffectExpiry;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.win.model.WinPriority;

public record ExecutionRegistrationWinCommitment(String registeredRoleId, Team winningTeam,
        WinPriority priority, String ruleId, String descriptionTranslationKey,
        CommittedEffectExpiry expiry) {}
