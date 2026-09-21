package net.methanium.veiled.game.history;

import net.methanium.veiled.game.information.registration.RegistrationIdentity;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

public record RegistrationSnapshot(String roleId, Team team, RoleArchetype archetype) {
    public static RegistrationSnapshot from(RegistrationIdentity identity) {
        return new RegistrationSnapshot(identity.roleId(), identity.team(), identity.archetype());
    }
}
