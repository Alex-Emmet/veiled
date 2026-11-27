package net.methanium.veiled.game.mechanics.schedule;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.session.state.GameSession;
import org.junit.jupiter.api.Test;

class PhaseSettlementTest {
    @Test void transferredCommitmentsRemainOwnedAcrossAnAdmissionYield() {
        var session = session(1);
        var due = session.schedule().occurrence();
        var victim = session.players().getFirst();
        var death = new ScheduledDeath(UUID.randomUUID(), due, due,
            new DeathRequest(victim.id(), DeathCause.ABILITY, List.of(), false));
        session.schedule().add(death);
        var allowance = session.resolution().workBudgetForTick(session.currentTick());
        while (allowance.trySpend()) { }
        session.schedule().settleDeaths(due);
        assertFalse(session.resolution().stable());
        assertEquals(List.of(death), session.schedule().pending());
        session.resolution().pumpForTick(session.currentTick() + 1);
        assertTrue(victim.alive());
        assertEquals(List.of(death), session.schedule().pending());
        drain(session);
        assertFalse(victim.alive());
        assertTrue(session.schedule().pending().isEmpty());
    }

    @Test void slicedAndUnslicedSettlementPreserveDeathOrderAndBatch() {
        assertEquals(settle(100_000), settle(1));
    }

    private static List<Integer> settle(long allowance) {
        var session = session(allowance);
        var occurrence = session.schedule().occurrence();
        for (int index : List.of(1, 0)) {
            session.schedule().add(new ScheduledDeath(UUID.randomUUID(), occurrence, occurrence,
                new DeathRequest(session.players().get(index).id(), DeathCause.ABILITY, List.of(), false)));
        }
        session.schedule().settleDeaths(occurrence);
        drain(session);
        var deaths = session.ledger().timeline().stream().map(fact -> fact.value())
            .filter(DeathRecord.class::isInstance).map(DeathRecord.class::cast).toList();
        assertEquals(2, deaths.size());
        assertEquals(deaths.getFirst().batchId(), deaths.getLast().batchId());
        return deaths.stream().map(death -> session.players().indexOf(session.player(death.victim()))).toList();
    }

    private static void drain(GameSession session) {
        for (long tick = 2; tick < 2000 && !session.resolution().stable(); tick++) session.resolution().pumpForTick(tick);
        assertTrue(session.resolution().stable(), session.resolution().failure());
    }

    private static GameSession session(long allowance) {
        String property = "veiled.resolution.operationsPerTick";
        String previous = System.getProperty(property);
        System.setProperty(property, Long.toString(allowance));
        try {
            return TestSessionFactory.createConfiguredRoles("monk", "chef", "saint", "imp", "soldier");
        } finally {
            if (previous == null) System.clearProperty(property);
            else System.setProperty(property, previous);
        }
    }
}
