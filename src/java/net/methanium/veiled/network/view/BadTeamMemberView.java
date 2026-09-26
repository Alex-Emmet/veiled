package net.methanium.veiled.network.view;

import java.util.Objects;
import java.util.UUID;

import net.methanium.veiled.game.role.RoleArchetype;

public record BadTeamMemberView(
    UUID playerId,
    RoleArchetype archetype
) {
    public BadTeamMemberView {
        Objects.requireNonNull(playerId);
        Objects.requireNonNull(archetype);

        if (archetype != RoleArchetype.ACCOMPLICE
                && archetype != RoleArchetype.INSTIGATOR) {
            throw new IllegalArgumentException(
                "Bad-team member must be an Accomplice or Instigator"
            );
        }
    }
}
