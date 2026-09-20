package net.methanium.veiled.game.history;

import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

public record RoleSnapshot(String roleId, Team team, RoleArchetype archetype) {}
