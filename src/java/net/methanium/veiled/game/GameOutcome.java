package net.methanium.veiled.game;

import net.methanium.veiled.game.role.Team;

public record GameOutcome(
    Team winningTeam,
    String ruleId,
    String reasonTranslationKey
) {}
