package net.methanium.veiled.game.session.state;

import net.methanium.veiled.game.content.role.definition.Team;

public record GameOutcome(
    Team winningTeam,
    String ruleId,
    String reasonTranslationKey
) {}
