package net.methanium.veiled.game.role.protection;

import net.methanium.veiled.game.mechanics.win.model.*;

import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.MatchLedger;
import net.methanium.veiled.game.mechanics.effect.CommittedEffectSource;
import net.methanium.veiled.game.mechanics.effect.ExecutionWinEffect;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.win.model.WinPriority;

class ExecutionSemanticsTest {
    @Test
    void lastSuccessfulExecutionSkipsLaterPreventedAttempt() {
        MatchLedger ledger = new MatchLedger();
        var aliceExecution = ExecutionRecord.successful(3, 100, UUID.randomUUID(), null, 17L, 10L);
        var bobAttempt = ExecutionRecord.prevented(3, 200, UUID.randomUUID(), null, 11L);
        ledger.execution(aliceExecution);
        ledger.execution(bobAttempt);

        assertEquals(aliceExecution, ledger.lastSuccessfulExecutionInRound(3).orElseThrow());
        assertEquals(java.util.List.of(aliceExecution), ledger.successfulExecutionsInRound(3));
        assertEquals(java.util.List.of(aliceExecution, bobAttempt), ledger.executionAttemptsInRound(3));
        assertTrue(ledger.hadSuccessfulExecution(3));
    }

    @Test
    void noSuccessfulExecutionProducesNoUndertakerSubject() {
        MatchLedger ledger = new MatchLedger();
        ledger.execution(ExecutionRecord.prevented(2, 100, UUID.randomUUID(), null, 5L));

        assertTrue(ledger.lastSuccessfulExecutionInRound(2).isEmpty());
    }

    @Test
    void executionEventRejectsPreventedAttempts() {
        var attempt = ExecutionRecord.prevented(1, 0, UUID.randomUUID(), null, null);
        assertThrows(IllegalArgumentException.class, () -> new GameEvent.PlayerExecuted(attempt));
        assertThrows(NullPointerException.class, () -> new GameEvent.PlayerExecuted(null));
        assertThrows(IllegalArgumentException.class,
            () -> ExecutionRecord.successful(1, 0, attempt.player(), null, -1L, null));
        var execution = ExecutionRecord.successful(1, 0, attempt.player(), null, 0L, null);
        assertEquals(execution.player(), new GameEvent.PlayerExecuted(execution).player());
    }

    @Test
    void executionWinRequiresDeathFromTheBoundNomination() {
        var session = TestSessionFactory.createConfiguredRoles("goblin", "chef", "imp");
        var target = session.players().getFirst();
        var source = new CommittedEffectSource(target.id(), target.roleGeneration(), UUID.randomUUID(),
            "goblin", "goblin_claim", Team.BAD, RoleArchetype.ACCOMPLICE);
        session.committedEffects().addWinEffect(new ExecutionWinEffect(source, target.id(), 10L,
            session.round(), Team.BAD, WinPriority.ROLE_OVERRIDE, "goblin_executed", "win.veiled.goblin.executed"));
        session.ledger().execution(ExecutionRecord.prevented(session.round(), 0, target.id(), null, 10L));
        assertTrue(session.committedEffects().activeWinClaims().isEmpty());

        session.ledger().execution(ExecutionRecord.successful(session.round(), 1, target.id(), null, 1L, 11L));
        assertTrue(session.committedEffects().activeWinClaims().isEmpty());

        session.ledger().execution(ExecutionRecord.successful(session.round(), 2, UUID.randomUUID(), null, 2L, 10L));
        assertTrue(session.committedEffects().activeWinClaims().isEmpty());

        session.ledger().execution(ExecutionRecord.successful(session.round(), 3, target.id(), null, 3L, 10L));
        assertEquals("goblin_executed", session.committedEffects().activeWinClaims().getFirst().ruleId());
    }
}
