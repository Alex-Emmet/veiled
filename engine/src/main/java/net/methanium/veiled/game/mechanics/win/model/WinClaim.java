package net.methanium.veiled.game.mechanics.win.model;

import java.util.UUID;
import net.methanium.veiled.game.history.semantics.RuleCommitmentFact;

import net.methanium.veiled.game.content.role.definition.Team;

public record WinClaim(
    Team winningTeam,
    WinPriority priority,
    String ruleId,
    String descriptionTranslationKey,
    UUID owner,
    String ownerRoleId,
    net.methanium.veiled.game.history.role.HistoricalIdentity ownerIdentity
) implements RuleCommitmentFact {
    public WinClaim(Team winningTeam, WinPriority priority, String ruleId, String descriptionTranslationKey,
            UUID owner, String ownerRoleId) {
        this(winningTeam, priority, ruleId, descriptionTranslationKey, owner, ownerRoleId, null);
    }
}
