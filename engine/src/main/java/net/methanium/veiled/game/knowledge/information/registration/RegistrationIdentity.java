package net.methanium.veiled.game.knowledge.information.registration;

import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;

public record RegistrationIdentity(String roleId, Team team, RoleArchetype archetype) {}
