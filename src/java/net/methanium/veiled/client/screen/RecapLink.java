package net.methanium.veiled.client.screen;

import net.methanium.veiled.game.role.*;

public sealed interface RecapLink {
    record Role(String roleId) implements RecapLink {}
    record Team(net.methanium.veiled.game.role.Team value) implements RecapLink {}
    record Archetype(RoleArchetype value) implements RecapLink {}
    record Term(String termId) implements RecapLink {}
}
