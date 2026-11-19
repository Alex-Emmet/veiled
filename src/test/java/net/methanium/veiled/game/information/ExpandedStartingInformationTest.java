package net.methanium.veiled.game.information;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;

import static net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.policy.AbilityExecutionMode;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;

class ExpandedStartingInformationTest {
    @Test
    void stewardAndKnightUseRegistrationAndExcludeSelf() {
        for (String role : List.of("steward", "knight")) {
            var session = session(role, "imp", "poisoner", "spy", "monk");
            boolean returnedBadPlayer = false;
            for (int sample = 0; sample < 100; sample++) {
                ability(session.players().getFirst(), role + "_info").resetUses();
                var result = resolve(session, 0, role + "_info", new AbilityTarget.NoTarget());
                var request = result.effects().observations().getFirst();
                var ids = role.equals("steward") ? List.of(request.mechanicalValue().player()) : request.mechanicalValue().players();
                assertEquals(role.equals("steward") ? 1 : 2, Set.copyOf(ids).size());
                assertFalse(ids.contains(session.players().getFirst().id()));
                for (var id : ids) {
                    var registration = result.effects().registrationTrace().stream()
                        .filter(check -> check.subject().equals(id)).findFirst().orElseThrow().registeredIdentity();
                    if (role.equals("steward")) assertEquals(Team.GOOD, registration.team());
                    else assertNotEquals(RoleArchetype.INSTIGATOR, registration.archetype());
                    returnedBadPlayer |= session.player(id).role().definition().team() == Team.BAD;
                }
            }
            assertTrue(returnedBadPlayer);
        }
    }

    @Test
    void knightNeverReturnsRegisteredInstigator() {
        var session = session("knight", "monk", "chef", "imp", "poisoner");
        var reading = resolve(session, 0, "knight_info", new AbilityTarget.NoTarget()).effects().observations().getFirst();
        assertEquals(2, Set.copyOf(reading.mechanicalValue().players()).size());
        assertFalse(reading.mechanicalValue().players().contains(session.players().get(3).id()));
    }

    @Test
    void nobleHasExactlyOneEvilAndDoesNotEncodeItsPosition() {
        var session = session("noble", "monk", "chef", "imp", "poisoner", "soldier");
        Set<Integer> evilPositions = new java.util.HashSet<>();
        for (int sample = 0; sample < 100; sample++) {
            ability(session.players().getFirst(), "noble_info").resetUses();
            var values = resolve(session, 0, "noble_info", new AbilityTarget.NoTarget()).effects().observations().getFirst().mechanicalValue().players();
            assertEquals(3, Set.copyOf(values).size());
            assertFalse(values.contains(session.players().getFirst().id()));
            assertEquals(1, values.stream().filter(id -> session.player(id).role().definition().team() == Team.BAD).count());
            for (int index = 0; index < values.size(); index++) {
                if (session.player(values.get(index)).role().definition().team() == Team.BAD) evilPositions.add(index);
            }
        }
        assertEquals(Set.of(0, 1, 2), evilPositions);
    }

    @Test
    void shugenjaHandlesBothDirectionsWrapAroundAndRandomTies() {
        var clockwise = session("shugenja", "imp", "monk", "chef", "soldier");
        assertTrue(resolve(clockwise, 0, "shugenja_info", new AbilityTarget.NoTarget()).effects().observations().getFirst().mechanicalValue().booleanValue());
        var anticlockwise = session("shugenja", "monk", "chef", "soldier", "imp");
        assertFalse(resolve(anticlockwise, 0, "shugenja_info", new AbilityTarget.NoTarget()).effects().observations().getFirst().mechanicalValue().booleanValue());
        var wrap = session("monk", "imp", "chef", "soldier", "shugenja");
        assertTrue(resolve(wrap, 4, "shugenja_info", new AbilityTarget.NoTarget()).effects().observations().getFirst().mechanicalValue().booleanValue());
        var tie = session("shugenja", "monk", "imp", "chef");
        Set<Boolean> directions = new java.util.HashSet<>();
        for (int sample = 0; sample < 100; sample++) {
            ability(tie.players().getFirst(), "shugenja_info").resetUses();
            directions.add(resolve(tie, 0, "shugenja_info", new AbilityTarget.NoTarget())
                .effects().observations().getFirst().mechanicalValue().booleanValue());
        }
        assertEquals(Set.of(true, false), directions);
    }

    @Test
    void dysfunctionalStartingReadingsHaveGenuineAlternatives() {
        for (String role : List.of("steward", "knight", "noble", "shugenja")) {
            var session = session(role, "monk", "chef", "imp", "poisoner");
            ability(session.players().getFirst(), role + "_info").setExecutionMode(AbilityExecutionMode.DUD);
            var result = resolve(session, 0, role + "_info", new AbilityTarget.NoTarget());
            assertTrue(result.effects().unreliableInformationForced());
            var request = result.effects().observations().getFirst();
            assertTrue(request.domain().validatedCandidates(session, request).stream()
                .anyMatch(value -> !value.equals(request.mechanicalValue())));
            if (role.equals("steward")) assertTrue(request.domain().candidates(session, request)
                .contains(InformationValue.player(session.players().get(3).id())));
        }
    }
}
