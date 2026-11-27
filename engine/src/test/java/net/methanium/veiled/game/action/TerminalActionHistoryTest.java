package net.methanium.veiled.game.action;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.history.action.ActionInterruption;
import net.methanium.veiled.game.history.action.ActionResolutionRecord;
import net.methanium.veiled.game.history.action.ActionResolutionStatus;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.effect.role.RoleTransformEffect;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.mechanics.resolution.ResolutionStatus;
import net.methanium.veiled.game.mechanics.status.StatusFlag;
import net.methanium.veiled.game.session.state.GameSession;
import org.junit.jupiter.api.Test;

class TerminalActionHistoryTest {
    @Test
    void endingDuringApplicationPreservesTheCommittedImmunity() {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint", "chef");
        var result = immunity(session);
        var recipient = session.players().getLast();
        var application = session.effects().beginApplication(List.of(result), DeathCause.ABILITY);
        for (int slice = 0; slice < 20 && !session.statuses().hasFlag(recipient, StatusFlag.POISON_IMMUNE); slice++) {
            assertFalse(application.advance(new ResolutionWorkBudget(1)));
        }
        assertTrue(session.statuses().hasFlag(recipient, StatusFlag.POISON_IMMUNE));

        session.beginGameEnd();

        var history = onlyResolution(session);
        assertEquals(result.executionId(), history.executionId());
        assertEquals(result.ability().instanceId(), history.abilityInstanceId());
        assertEquals(ActionResolutionStatus.INTERRUPTED, history.status());
        assertEquals(new ActionInterruption(ActionInterruption.Cause.MATCH_ENDED, ActionInterruption.Stage.APPLICATION,
            null, true), history.interruption());
        assertTrue(session.historySealed());
    }

    @Test
    void aLateApplicationFailureKeepsTheIncidentAndAnEarlierMutation() {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint", "chef");
        var applied = immunity(session);
        var broken = result(session);
        broken.effects().transform(new RoleTransformEffect(broken.intent().actorId(), UUID.randomUUID(), "chef"));

        session.applyAbilityResolutions(List.of(applied, broken));
        assertEquals(ResolutionStatus.FAILED, session.resolution().status());
        session.advanceTerminalPreparation(1);

        var records = session.ledger().factValues(ActionResolutionRecord.class);
        assertEquals(List.of(applied.executionId(), broken.executionId()), records.stream().map(ActionResolutionRecord::executionId).toList());
        var first = records.getFirst().interruption();
        var last = records.getLast().interruption();
        assertEquals(ActionInterruption.Cause.RESOLUTION_FAILED, first.cause());
        assertEquals(first.incidentId(), last.incidentId());
        assertTrue(first.effectsApplied());
        assertFalse(last.effectsApplied());
        assertNotNull(first.incidentId());
    }

    @Test
    void recapWaitsForTheNextFinalizationSlice() {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint", "chef");
        var actions = new ArrayList<AbilityResolution>();
        for (int index = 0; index < 65; index++) actions.add(result(session));
        session.resolution().enqueueResolutions(actions, DeathCause.ABILITY);

        session.beginGameEnd();
        assertFalse(session.historySealed());
        session.advanceTerminalPreparation(session.sampledServerTick());
        assertEquals(64, session.ledger().facts(ActionResolutionRecord.class).size());

        session.advanceTerminalPreparation(session.sampledServerTick() + 1);
        assertTrue(session.historySealed());
        assertEquals(65, session.ledger().facts(ActionResolutionRecord.class).size());
    }

    @Test
    void ledgerReplaysTheSameReceiptAndRefusesAConflictingFinalization() {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint", "chef");
        var action = result(session);
        var context = session.factContext();
        var resolution = action.history(session, ActionResolutionStatus.NO_EFFECT, List.of());

        var committed = session.ledger().recordFact(context, resolution);
        assertSame(committed, session.ledger().recordFact(context, resolution));
        assertThrows(IllegalStateException.class, () -> session.ledger().actionResolution(context,
            action.history(session, ActionResolutionStatus.APPLIED, List.of())));
        assertEquals(resolution, onlyResolution(session));
    }

    private static AbilityResolution immunity(GameSession session) {
        var action = result(session);
        action.effects().status(new StatusApplication(action.intent().actorId(), session.players().getLast().id(),
            CoreStatuses.POISON_PROTECTION, 1));
        return action;
    }

    private static AbilityResolution result(GameSession session) {
        var actor = session.players().getFirst();
        var ability = new AbilityInstance(AbilityRegistry.get("imp_kill"));
        return new AbilityResolution(ability, new AbilityIntent(actor.id(), ability.instanceId(), new AbilityTarget.NoTarget()),
            new ResolutionAccumulator(), true);
    }

    private static ActionResolutionRecord onlyResolution(GameSession session) {
        var records = session.ledger().factValues(ActionResolutionRecord.class);
        assertEquals(1, records.size());
        return records.getFirst();
    }
}
