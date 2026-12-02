package net.methanium.veiled.network.view.gameplay.participant;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


import java.util.Objects;
import java.util.UUID;

import net.methanium.veiled.game.content.role.definition.RoleArchetype;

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
