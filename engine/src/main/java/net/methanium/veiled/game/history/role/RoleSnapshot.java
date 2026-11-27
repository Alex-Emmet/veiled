package net.methanium.veiled.game.history.role;

import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.participant.player.GamePlayer;

public record RoleSnapshot(String roleId, Team team, RoleArchetype archetype) implements net.methanium.veiled.game.history.HistoryFact {
    public static RoleSnapshot from(GamePlayer player) {
        var definition = player.role().definition();
        return new RoleSnapshot(definition.id(), player.effectiveTeam(), definition.archetype());
    }
}
