package net.methanium.veiled.game.action;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.participant.admin.AdminRoleBoundary;
import net.methanium.veiled.game.participant.admin.AdminResult;
import org.junit.jupiter.api.Test;

class DeathPlanningBudgetTest {
    @Test
    void slicedFinalizationKeepsEncounterOrderAndBatchPopulation() {
        assertEquals(finalizeWithAllowance(100_000), finalizeWithAllowance(1));
    }

    private List<String> finalizeWithAllowance(long allowance) {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint");
        var first = session.players().get(1);
        var second = session.players().get(2);
        var deaths = new ArrayList<DeathRecord>();
        var requests = List.of(new DeathRequest(second.id(), DeathCause.ABILITY, List.of(), false),
            new DeathRequest(first.id(), DeathCause.ABILITY, List.of(), false),
            new DeathRequest(second.id(), DeathCause.ABILITY, List.of(), false));
        var work = session.deaths().beginFinalLethal(requests, new ArrayList<>(), (request, fact) -> {
            assertFalse(first.alive());
            assertFalse(second.alive());
        }, deaths::addAll);
        boolean complete = false;
        for (int slice = 0; slice < 500 && !complete; slice++) {
            complete = work.advance(new ResolutionWorkBudget(allowance));
            assertEquals(first.alive(), second.alive());
        }
        assertTrue(complete);
        int factCount = session.ledger().timeline().size();
        assertTrue(work.advance(new ResolutionWorkBudget(1)));
        assertEquals(factCount, session.ledger().timeline().size());
        assertEquals(List.of(second.id(), first.id()), deaths.stream().map(DeathRecord::victim).toList());
        return deaths.stream().map(death -> death.victimRole().roleId() + ":" + death.cause() + ":"
            + death.batchId() + ":" + death.livingBeforeBatch() + ":" + death.livingAfterBatch()).toList();
    }

    @Test
    void queuedDelayedDeathPreparationBlocksAdministrativeRoleChanges() {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint");
        var victim = session.players().get(1);
        var work = session.deaths().beginFinalizeResolved(
            List.of(new DeathRequest(victim.id(), DeathCause.ABILITY, List.of(), false)), null);
        session.resolution().enqueueChoiceEvaluation(work.map(ignored -> List.of()), () -> {});
        assertFalse(work.advance(new ResolutionWorkBudget(1)));
        assertTrue(victim.alive());
        assertFalse(session.resolution().stable());
        assertEquals(AdminResult.Code.LOCKED, AdminRoleBoundary.rejection(session).orElseThrow().code());
    }
}
