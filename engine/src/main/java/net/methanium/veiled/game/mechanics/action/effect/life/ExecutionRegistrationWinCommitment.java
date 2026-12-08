package net.methanium.veiled.game.mechanics.action.effect.life;

import java.util.Objects;

import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.death.life.LifeBoundary;
import net.methanium.veiled.game.mechanics.effect.CommittedEffectExpiry;
import net.methanium.veiled.game.mechanics.win.model.WinPriority;

public record ExecutionRegistrationWinCommitment(String registeredRoleId, Team winningTeam,
        WinPriority priority, String ruleId, String descriptionTranslationKey,
        CommittedEffectExpiry expiry, LifeBoundary ownerLife) {
    public ExecutionRegistrationWinCommitment {
        if (expiry == CommittedEffectExpiry.OWNER_DEATH) {
            Objects.requireNonNull(ownerLife, "ownerLife");
        }
    }

    public ExecutionRegistrationWinCommitment(String registeredRoleId, Team winningTeam,
            WinPriority priority, String ruleId, String descriptionTranslationKey,
            CommittedEffectExpiry expiry) {
        this(registeredRoleId, winningTeam, priority, ruleId, descriptionTranslationKey, expiry, null);
    }
}
