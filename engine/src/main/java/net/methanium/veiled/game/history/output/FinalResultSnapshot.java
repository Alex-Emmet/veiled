package net.methanium.veiled.game.history.output;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.game.mechanics.win.model.WinDecision;

public record FinalResultSnapshot(UUID matchId, long evaluatedAfterFactId, long throughFactId, long outcomeFactId,
        WinDecision decision, List<Player> players, List<Role> roles, Map<String, String> settings,
        RosterCounts publicRosterCounts) {
    public FinalResultSnapshot {
        players = List.copyOf(players);
        roles = List.copyOf(roles);
        settings = Map.copyOf(settings);
    }

    public record Player(UUID id, String name, int seat, String startingRole, String finalRole, Team team, boolean alive,
            net.methanium.veiled.game.history.role.RoleSnapshot startingIdentity,
            net.methanium.veiled.game.history.role.RoleSnapshot apparentIdentity,
            net.methanium.veiled.game.history.role.RoleSnapshot finalIdentity) {}
    public record Role(String id, String nameKey, String timingKey, String abilityKey, String afterDeathKey,
            Team team, RoleArchetype archetype, String displayedArchetype) {}
}
