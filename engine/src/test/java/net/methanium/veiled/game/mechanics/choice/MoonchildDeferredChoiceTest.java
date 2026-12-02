package net.methanium.veiled.game.mechanics.choice;

import static net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import net.methanium.veiled.game.history.action.ActionResolutionRecord;
import net.methanium.veiled.game.history.action.DeferredChoiceCommitted;
import net.methanium.veiled.game.mechanics.resolution.ResolutionStatus;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import org.junit.jupiter.api.Test;

class MoonchildDeferredChoiceTest {
    @Test void daytimeSelectionRecordsCommitmentBeforeEffect() {
        var session = session("moonchild", "monk", "imp", "chef", "soldier", "slayer");
        SessionTestAccess.beginFreeDay(session, 0);
        var owner = session.players().getFirst();
        var victim = session.players().get(1);
        session.executePlayer(owner.id());
        var choice = session.choices().pending().getFirst();

        session.answerPrompt(owner.id(), choice.id(), target(session, 1));
        assertEquals(DeferredChoiceService.State.READY, choice.state());
        assertTrue(session.resolution().stable());
        assertTrue(victim.alive());
        var selected = commitments(session).getFirst();
        assertEquals(MatchPhase.FREE_DAY, selected.selectedAt().phase());
        assertEquals(List.of(), session.ledger().abilityDecisions());

        SessionTestAccess.beginLaterNight(session, 0);
        session.forceCloseNightSelection();
        session.tick(1);
        assertFalse(victim.alive());
        assertEquals(DeferredChoiceService.State.RESOLVED, choice.state());
        var executed = session.ledger().timeline().stream().filter(fact -> fact.value() instanceof ActionResolutionRecord value
            && value.executionId().equals(selected.executionId())).findFirst().orElseThrow();
        assertNotEquals(selected.selectedAt().phase(), executed.context().phase());
        assertEquals(1, commitments(session).size());
        assertEquals(1, session.ledger().publicActions().size());
    }

    @Test void connectedNightDeathWaitsForItsOwnerAfterOrdinaryNightLock() {
        var session = nightDeath("moonchild", "imp", "monk", "chef", "soldier", "slayer");
        var owner = session.players().getFirst();
        var bystander = session.players().get(2);
        var choice = session.choices().pending().getFirst();
        assertEquals(MatchPhase.NIGHT_RESOLUTION, session.phase());
        assertEquals(ResolutionStatus.WAITING_FOR_PROMPT, session.resolution().status());
        assertTrue(session.presentation().publiclyAlive(owner.id()));
        assertTrue(session.choices().canAnswer(owner.id(), choice.id(), session.currentTick()));
        assertFalse(session.choices().visibleTo(bystander.id(), choice.id()));
        assertFalse(session.checkWinConditions());
        assertTrue(session.ledger().publicActions().isEmpty());

        session.answerPrompt(owner.id(), choice.id(), target(session, 2));
        assertEquals(DeferredChoiceService.State.READY, choice.state());
        assertTrue(bystander.alive());
        assertFalse(session.choices().canAnswer(owner.id(), choice.id(), session.currentTick()));
        assertTrue(session.ledger().publicActions().isEmpty());
        long acceptedTick = session.currentTick();
        for (long tick = acceptedTick + 1; tick <= acceptedTick + 10 && session.ledger().publicActions().isEmpty(); tick++)
            session.tick(tick);
        assertFalse(bystander.alive());
        assertEquals(DeferredChoiceService.State.RESOLVED, choice.state());
        assertEquals(1, commitments(session).size());
        assertFalse(choice.fallbackSelected());
        assertEquals(1, session.ledger().publicActions().size());
    }

    @Test void lateChoiceWaitsWhileConnectedAndRecoversExactlyOnceOnDisconnect() {
        var session = nightDeath("moonchild", "imp", "monk", "chef", "soldier", "slayer");
        var choice = session.choices().pending().getFirst();
        long tick = session.currentTick() + session.config().triggeredPromptTimeoutTicks() * 2 + 1;
        session.tick(tick);
        assertTrue(session.choices().canAnswer(choice.owner(), choice.id(), tick));
        assertEquals(Long.MAX_VALUE, choice.input().timeoutTick());
        assertTrue(commitments(session).isEmpty());

        session.player(choice.owner()).setConnected(false);
        for (int followup = 1; followup < 5; followup++) session.tick(tick + followup);

        assertEquals(DeferredChoiceService.State.RESOLVED, choice.state());
        assertEquals(1, commitments(session).size());
        var commitment = commitments(session).getFirst();
        assertEquals(ChoiceRecoveryReason.DISCONNECT, commitment.recoveryReason());
        var selected = assertInstanceOf(net.methanium.veiled.game.mechanics.prompt.PromptAnswer.Target.class, choice.answer());
        assertNotEquals(choice.owner(), selected.value().explicitPlayers().getFirst());
    }

    @Test void chainedNightDeathGetsItsOwnInputInTheSameCascade() {
        var session = nightDeath("moonchild", "imp", "moonchild", "chef", "soldier", "slayer", "monk");
        var first = session.choices().pending().getFirst();
        session.answerPrompt(first.owner(), first.id(), target(session, 2));
        session.tick(session.currentTick() + 1);
        var chained = session.choices().pending().getFirst();
        assertNotEquals(first.id(), chained.id());
        assertEquals(first.timing().effectDue(), chained.timing().effectDue());
        assertTrue(session.choices().canAnswer(chained.owner(), chained.id(), session.currentTick()));
        assertEquals(ResolutionStatus.WAITING_FOR_PROMPT, session.resolution().status());

        session.answerPrompt(chained.owner(), chained.id(), target(session, 3));
        session.tick(session.currentTick() + 1);
        assertFalse(session.players().get(3).alive());
        assertEquals(2, commitments(session).size());
        assertTrue(session.choices().pending().isEmpty());
        assertFalse(chained.fallbackSelected());
    }

    @Test void acquiredNightChoiceSurvivesReplacementAndRevivalAndUsesPublicLife() {
        var session = nightDeath("moonchild", "imp", "monk", "chef", "soldier", "slayer");
        var choice = session.choices().pending().getFirst();
        var actor = session.player(choice.owner());
        var unrevealed = session.players().get(2);
        unrevealed.markDead();
        assertTrue(session.presentation().publiclyAlive(unrevealed.id()));

        session.resolveEvent(session.roles().transform(actor.id(), session.content().role("chef")));
        session.life().revive(actor.id()).ifPresent(session::resolveEvent);
        assertTrue(actor.alive());
        assertTrue(session.choices().canAnswer(actor.id(), choice.id(), session.currentTick()));
        session.answerPrompt(actor.id(), choice.id(), target(session, 2));
        session.tick(session.currentTick() + 1);

        assertEquals(DeferredChoiceService.State.RESOLVED, choice.state());
        assertEquals(1, commitments(session).size());
        assertEquals(1, session.ledger().deaths().size());
    }

    private static GameSession nightDeath(String... roles) {
        var session = session(roles);
        SessionTestAccess.beginLaterNight(session, 0);
        var imp = session.players().get(1);
        session.actions().select(imp.id(), ability(imp, "imp_kill").instanceId(), target(session, 0));
        session.forceCloseNightSelection();
        for (int tick = 1; tick <= 10 && session.choices().pending().isEmpty(); tick++) session.tick(tick);
        return session;
    }

    private static List<DeferredChoiceCommitted> commitments(GameSession session) {
        return session.ledger().timeline().stream().map(net.methanium.veiled.game.history.RecordedFact::value)
            .filter(DeferredChoiceCommitted.class::isInstance).map(DeferredChoiceCommitted.class::cast).toList();
    }
}
