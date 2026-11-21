package net.methanium.veiled.game.knowledge.information.publicmodel;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.history.FactContext;
import net.methanium.veiled.game.history.role.RoleChangeRecord;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.state.SessionTestAccess;

class RoleTransitionTableTest {
    @Test
    void normalizedTablesMatchTheRawRoleChangeList() {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "chef", "saint", "poisoner");
        SessionTestAccess.advanceRound(session);
        SessionTestAccess.advanceRound(session);
        var first = session.players().get(1).id();
        var second = session.players().get(2).id();
        var ledger = session.ledger();
        ledger.roleChanged(new FactContext(0, MatchPhase.FREE_DAY, 1), new RoleChangeRecord(0, first, "monk", "chef"));
        ledger.roleChanged(new FactContext(1, MatchPhase.NIGHT_RESOLUTION, 2), new RoleChangeRecord(1, first, "chef", "saint"));
        ledger.roleChanged(new FactContext(1, MatchPhase.NIGHT_RESOLUTION, 3), new RoleChangeRecord(1, second, "imp", "monk"));
        ledger.roleChanged(new FactContext(2, MatchPhase.FREE_DAY, 4), new RoleChangeRecord(2, first, "saint", "imp"));
        ledger.roleChanged(new FactContext(2, MatchPhase.FREE_DAY, 5), new RoleChangeRecord(2, second, "poisoner", "chef"));

        var facts = IntStream.rangeClosed(1, (int) ledger.latestFactId()).mapToObj(id -> (long) id).collect(Collectors.toSet());
        var rounds = Set.of(0, 1, 2, 3);
        var inputs = PublicWorldQuery.beginCapture(session, session.players().getFirst().id(), facts, rounds).finish();

        var boundaries = new ArrayList<PublicWorldQuery.RoleBoundary>();
        boundaries.add(new PublicWorldQuery.RoleBoundary.Current());
        rounds.forEach(round -> boundaries.add(new PublicWorldQuery.RoleBoundary.BeforeNightResolution(round)));
        facts.forEach(id -> boundaries.add(new PublicWorldQuery.RoleBoundary.BeforeFact(id)));
        int transformed = 0;
        for (var player : session.playersBySeat()) for (var start : pool(session)) for (var boundary : boundaries) {
            var expected = raw(session, player.id(), start, boundary);
            assertEquals(expected.id(), inputs.roleAt(player.id(), start, boundary).id(), player.id() + " " + start.id() + " " + boundary);
            if (!expected.id().equals(start.id())) transformed++;
        }
        assertTrue(transformed > 0);
        assertThrows(IllegalStateException.class, () -> inputs.roleAt(first, session.content().role("monk"),
            new PublicWorldQuery.RoleBoundary.BeforeNightResolution(9)));
    }

    private static List<RoleDefinition> pool(GameSession session) {
        return session.possibleRoleIds().stream().sorted().map(session.content()::role).toList();
    }

    // The previous roleAt and roleAtFact scans, kept as the parity oracle.
    private static RoleDefinition raw(GameSession session, UUID player, RoleDefinition starting, PublicWorldQuery.RoleBoundary boundary) {
        var role = starting;
        for (var fact : session.ledger().roleChangesFor(player)) {
            switch (boundary) {
                case PublicWorldQuery.RoleBoundary.Current ignored -> {}
                case PublicWorldQuery.RoleBoundary.BeforeFact before -> { if (fact.id() >= before.exclusiveFactId()) return role; }
                case PublicWorldQuery.RoleBoundary.BeforeNightResolution night -> {
                    if (fact.context().round() > night.selectedRound() || fact.context().round() == night.selectedRound()
                        && fact.context().phase() == MatchPhase.NIGHT_RESOLUTION) continue;
                }
            }
            if (fact.value().previousRole().equals(role.id())) role = session.content().role(fact.value().newRole());
        }
        return role;
    }
}
