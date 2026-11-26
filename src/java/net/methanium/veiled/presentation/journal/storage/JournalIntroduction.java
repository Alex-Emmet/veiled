package net.methanium.veiled.presentation.journal.storage;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.knowledge.information.lunatic.LunaticPresentedIdentity;
import net.methanium.veiled.game.session.state.GameSession;

record JournalIntroduction(RosterCounts counts, int ghostVotes, int executionSlots, boolean advocate, boolean agitator,
        List<Role> possibleRoles, List<Player> players, List<RecordedFact<LunaticPresentedIdentity.Assigned>> presentations)
        implements JournalWork {
    JournalIntroduction {
        possibleRoles = List.copyOf(possibleRoles);
        players = List.copyOf(players);
        presentations = List.copyOf(presentations);
    }

    record Role(String id, String nameKey, String abilityKey, Team team, RoleArchetype archetype) {
        static Role from(RoleDefinition role) {
            return new Role(role.id(), role.nameTranslationKey(), role.abilityTranslationKey(), role.team(), role.archetype());
        }
    }

    record Player(UUID id, String name, Role actual, Role apparent) {}

    static JournalIntroduction capture(GameSession session) {
        var config = session.config();
        var roles = session.possibleRoleIds();
        return new JournalIntroduction(session.publicRosterCounts(), config.deadYesVoteLimit(),
            config.configuredExecutionSlots(), roles.contains("advocate"), roles.contains("agitator"),
            session.publicRoleDomain().orderedIds().stream().map(session.content()::role).map(Role::from).toList(),
            session.playersBySeat().stream().map(player -> new Player(player.id(), session.playerName(player.id()),
                Role.from(player.role().startingDefinition()), Role.from(player.role().apparentDefinition()))).toList(),
            session.ledger().facts(LunaticPresentedIdentity.Assigned.class));
    }
}
