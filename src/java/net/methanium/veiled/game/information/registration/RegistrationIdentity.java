package net.methanium.veiled.game.information.registration;

import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

public record RegistrationIdentity(String roleId, Team team, RoleArchetype archetype) {}
