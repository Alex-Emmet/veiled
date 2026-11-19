package net.methanium.veiled.game.history.role;

import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;

public record RoleSnapshot(String roleId, Team team, RoleArchetype archetype) implements net.methanium.veiled.game.history.HistoryFact {}
