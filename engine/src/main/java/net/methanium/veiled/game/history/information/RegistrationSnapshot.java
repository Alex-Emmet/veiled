package net.methanium.veiled.game.history.information;

import net.methanium.veiled.game.knowledge.information.registration.RegistrationIdentity;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;

public record RegistrationSnapshot(String roleId, Team team, RoleArchetype archetype) implements net.methanium.veiled.game.history.HistoryFact {
    public static RegistrationSnapshot from(RegistrationIdentity identity) {
        return new RegistrationSnapshot(identity.roleId(), identity.team(), identity.archetype());
    }
}
