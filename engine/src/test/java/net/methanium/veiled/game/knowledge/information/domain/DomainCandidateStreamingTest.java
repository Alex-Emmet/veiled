package net.methanium.veiled.game.knowledge.information.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.history.information.GrimoireOpportunityRecord;
import net.methanium.veiled.game.knowledge.information.grimoire.GrimoireMark;
import net.methanium.veiled.game.knowledge.information.publicmodel.CandidateRoles;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import org.junit.jupiter.api.Test;

class DomainCandidateStreamingTest {
    @Test
    void lookoutPreservesPermutationOrderAndDuplicateValuesAcrossYields() {
        var inputs = new LookoutInputs(List.of(
            new LookoutInputs.RoleIdentity("chef", Team.GOOD),
            new LookoutInputs.RoleIdentity("imp", Team.BAD),
            new LookoutInputs.RoleIdentity("goon", Team.NEUTRAL),
            new LookoutInputs.RoleIdentity("goon_burdener", Team.NEUTRAL),
            new LookoutInputs.RoleIdentity("monk", Team.GOOD)), Set.of("imp"));
        var expected = new ArrayList<InformationValue>();
        for (String third : List.of("goon", "goon_burdener", "monk")) {
            expected.addAll(permutations("chef", "imp", third));
        }
        expected.addAll(permutations("imp", "goon", "monk"));
        expected.addAll(permutations("imp", "goon_burdener", "monk"));
        assertTrue(new LinkedHashSet<>(expected).size() < expected.size());

        for (long allowance : List.of(1L, 128L)) {
            var actual = new ArrayList<InformationValue>();
            var work = inputs.beginVisit(value -> ExactWork.once(() -> {
                actual.add(value);
                return null;
            }));
            assertFalse(work.advance(new ResolutionWorkBudget(0)));
            assertTrue(actual.isEmpty());
            while (!work.advance(new ResolutionWorkBudget(allowance))) {}
            assertEquals(expected, actual);
        }
    }

    @Test
    void dreamerMatchesFirstSeenOrderAcrossMirroredRegistrationsAndRoleAliases() {
        var content = TestSessionFactory.initializeCoreContent();
        var roles = List.of("goon_burdener", "chef", "heir", "imp", "goon", "apprentice");
        for (var ids : List.of(roles, roles.reversed())) {
            var old = new LinkedHashSet<InformationValue>();
            for (String registered : ids) {
                for (Team team : Team.values()) {
                    Team decoyTeam = team == Team.GOOD ? Team.BAD : Team.GOOD;
                    for (String decoy : ids) {
                        if (registered.equals(decoy) || !CandidateRoles.canRegisterAs(content.role(registered), team)
                                || !CandidateRoles.canRegisterAs(content.role(decoy), decoyTeam)) continue;
                        old.add(InformationValue.roles(team == Team.GOOD
                            ? List.of(registered, decoy) : List.of(decoy, registered)));
                    }
                }
            }

            var streamed = new ArrayList<InformationValue>();
            InformationDomains.dreamerPairs(content, ids).forEachRemaining(value -> {
                if (value != null) streamed.add(value);
            });
            assertEquals(List.copyOf(old), streamed);
        }
    }

    @Test
    void cancellationReachesPendingVisitorBeforeLaterCandidatesStart() {
        var started = new ArrayList<Integer>();
        var cancellations = new AtomicInteger();
        var work = DomainSearch.visit(List.of(1, 2).iterator(), value -> {
            started.add(value);
            return new ExactWork<>() {
                @Override public boolean advance(ResolutionWorkBudget budget) { return false; }
                @Override public Void completedValue() { throw new IllegalStateException(); }
                @Override public void cancel() { cancellations.incrementAndGet(); }
            };
        });
        assertFalse(work.advance(new ResolutionWorkBudget(2)));
        work.cancel();
        assertEquals(List.of(1), started);
        assertEquals(1, cancellations.get());
        assertThrows(IllegalStateException.class, () -> work.advance(new ResolutionWorkBudget(10)));
    }

    @Test
    void grimoireKeepsFirstSeenOrderAcrossIndexPagesAndUsesCapturedSeats() {
        var session = TestSessionFactory.createConfiguredRoles("spy", "monk", "chef", "imp", "poisoner");
        SessionTestAccess.advanceRound(session);
        var seats = session.playersBySeat();
        var opportunity = new GrimoireOpportunityRecord(session.round(), 0, seats.get(1).id(), UUID.randomUUID(),
            "monk_protect", List.of(GrimoireMark.protectedPlayer()), List.of(
                new AbilityTarget.PlayerTarget(seats.get(2).id()),
                new AbilityTarget.PlayerTarget(seats.get(3).id())), true);
        for (int index = 0; index < InformationCandidateSet.PAGE_SIZE; index++) {
            session.ledger().grimoireOpportunity(opportunity);
        }
        var truth = session.grimoire().snapshot();
        var inputs = session.grimoire().beginPlausibleCapture(truth, session.playersBySeat().getFirst().id()).finish();
        var expected = inputs.enumerate();
        assertEquals(truth, expected.getFirst());
        assertTrue(expected.size() > 1);
        session.playersBySeat().getLast().markDead();

        for (long allowance : List.of(1L, 512L)) {
            var store = new TrackingStore();
            var actual = new ArrayList<InformationValue>();
            var work = inputs.beginVisit(store, value -> ExactWork.once(() -> {
                actual.add(value);
                return null;
            }));
            while (!work.advance(new ResolutionWorkBudget(allowance))) {}
            assertEquals(expected, actual);
            assertTrue(store.pages > 1);
            assertEquals(1, store.closes);
        }
    }

    private static final class TrackingStore implements InformationCandidateStore {
        private int pages;
        private int closes;

        @Override
        public Writer open() {
            throw new AssertionError("Candidate writer is outside this visit");
        }

        @Override
        public UniqueValues openUniqueValues() {
            return new TrackingIndex();
        }

        private final class TrackingIndex implements UniqueValues {
            private final UniqueValues index = InformationCandidateStore.residentUniqueValues();

            @Override
            public ExactWork<List<InformationValue>> beginFilter(List<InformationValue> page) {
                assertTrue(page.size() <= InformationCandidateSet.PAGE_SIZE);
                pages++;
                return index.beginFilter(page);
            }

            @Override
            public void close() {
                index.close();
                closes++;
            }
        }
    }

    private static List<InformationValue> permutations(String a, String b, String c) {
        return List.of(List.of(a, b, c), List.of(a, c, b), List.of(b, a, c), List.of(b, c, a),
            List.of(c, a, b), List.of(c, b, a)).stream().map(InformationValue::roles).toList();
    }
}
