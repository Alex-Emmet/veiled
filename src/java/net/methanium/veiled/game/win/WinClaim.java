package net.methanium.veiled.game.win;

import java.util.UUID;

import net.methanium.veiled.game.role.Team;

public record WinClaim(
    Team winningTeam,
    WinPriority priority,
    String ruleId,
    String descriptionTranslationKey,
    UUID owner,
    String ownerRoleId
) {}
