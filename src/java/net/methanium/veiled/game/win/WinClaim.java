package net.methanium.veiled.game.win;

import java.util.UUID;

import net.methanium.veiled.game.role.Team;

public record WinClaim(
    Team winningTeam,
    WinPriority priority,
    String ruleId,
    String descriptionTranslationKey,
    UUID owner,
    String ownerRoleId,
    net.methanium.veiled.game.history.HistoricalIdentity ownerIdentity
) {
    public WinClaim(Team winningTeam, WinPriority priority, String ruleId, String descriptionTranslationKey,
            UUID owner, String ownerRoleId) {
        this(winningTeam, priority, ruleId, descriptionTranslationKey, owner, ownerRoleId, null);
    }
}
