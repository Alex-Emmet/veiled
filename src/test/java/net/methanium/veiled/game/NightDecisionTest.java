package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.action.NightDecisionState;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.server.GameRuleException;
import net.methanium.veiled.game.MatchPhase;

class NightDecisionTest {
    private GameSession session;
    private net.methanium.veiled.game.player.GamePlayer actor;
    private net.methanium.veiled.game.player.GamePlayer target;

    @BeforeEach
    void setup() {
        AbilityRegistry.initialize();
        session = TestSessionFactory.createForNightTest(2);
        actor = session.players().getFirst();
        target = session.players().get(1);
        session.beginInitialNightForTesting(0L);
    }

    @Test
    void requiredActionBlocksNightUntilSelected() {
        var ability = addAbility("advocate_choose");
        assertFalse(session.actions().nightComplete(actor));
        assertFalse(session.actions().allNightDecisionsResolved());
        assertEquals(NightDecisionState.UNRESOLVED, session.actions().nightDecisionState(actor, ability));

        session.actions().select(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(target.id()));

        assertEquals(NightDecisionState.SELECTED, session.actions().nightDecisionState(actor, ability));
        assertTrue(session.actions().nightComplete(actor));
        assertFalse(session.actions().nightReady(actor));
        session.actions().readyNight(actor.id());
        session.actions().readyNight(target.id());
        session.tick(5);
        assertEquals(MatchPhase.NIGHT_RESOLUTION, session.phase());
    }

    @Test
    void selectedDecisionRemainsSelectedAfterNightCloses() {
        var ability = addAbility("advocate_choose");
        session.actions().select(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(target.id()));

        session.forceCloseNightSelection();

        assertEquals(NightDecisionState.SELECTED, session.actions().nightDecisionState(actor, ability));
        assertEquals(new AbilityTarget.PlayerTarget(target.id()),
            session.actions().selectedTarget(actor.id(), ability.instanceId()));
    }

    @Test
    void optionalAbilityCanBeSkippedByReadying() {
        var ability = addAbility("assassin_kill");
        assertEquals(NightDecisionState.UNRESOLVED, session.actions().nightDecisionState(actor, ability));
        session.actions().readyNight(actor.id());
        assertEquals(NightDecisionState.PASSED, session.actions().nightDecisionState(actor, ability));
        assertTrue(session.actions().nightReady(actor));
    }

    @Test
    void requiredAbilityBlocksReady() {
        addAbility("advocate_choose");
        assertThrows(GameRuleException.class, () -> session.actions().readyNight(actor.id()));
    }

    @Test
    void optionalActionNeedsSelectionOrPassAndClearRestoresUnresolved() {
        var ability = addAbility("assassin_kill");
        assertFalse(session.actions().nightComplete(actor));

        session.actions().passNightAbility(actor.id(), ability.instanceId());
        assertEquals(NightDecisionState.PASSED, session.actions().nightDecisionState(actor, ability));
        assertTrue(session.actions().nightComplete(actor));

        session.actions().clearNightDecision(actor.id(), ability.instanceId());
        assertEquals(NightDecisionState.UNRESOLVED, session.actions().nightDecisionState(actor, ability));
        assertFalse(session.actions().nightComplete(actor));
    }

    @Test
    void requiredActionCannotBePassed() {
        var ability = addAbility("advocate_choose");
        assertThrows(GameRuleException.class, () ->
            session.actions().passNightAbility(actor.id(), ability.instanceId()));
    }

    @Test
    void forceResolvesUnresolvedNightDecision() {
        var ability = addAbility("advocate_choose");
        assertFalse(session.actions().allNightDecisionsResolved());

        int forced = session.actions().forceResolveNightDecisions();

        assertEquals(1, forced);
        assertEquals(NightDecisionState.PASSED, session.actions().nightDecisionState(actor, ability));
        assertTrue(session.actions().allNightDecisionsResolved());
    }

    @Test
    void emptyPoTargetIsASelectedChargeDecision() {
        session.beginLaterNightForTesting(0L);
        var ability = addAbility("po_kill");
        session.actions().select(actor.id(), ability.instanceId(), new AbilityTarget.PlayerListTarget(List.of()));

        assertEquals(NightDecisionState.SELECTED, session.actions().nightDecisionState(actor, ability));
    }

    @Test
    void unavailableFirstNightAbilityDoesNotBlockCompletion() {
        var ability = addAbility("monk_protect");

        assertEquals(NightDecisionState.NOT_APPLICABLE, session.actions().nightDecisionState(actor, ability));
        assertTrue(session.actions().nightComplete(actor));
    }

    @Test
    void playersWithoutDecisionsAreCompleteAutomatically() {
        assertTrue(session.actions().nightComplete(actor));
        assertTrue(session.actions().nightComplete(target));
    }

    @Test
    void disconnectedPlayerDoesNotBlockReadyPlayers() {
        var ability = addAbility("advocate_choose");
        actor.setConnected(false);
        session.actions().readyNight(target.id());
        assertEquals(NightDecisionState.UNRESOLVED, session.actions().nightDecisionState(actor, ability));
        session.tick(5);
        assertEquals(MatchPhase.NIGHT_RESOLUTION, session.phase());
        assertTrue(session.actions().allNightDecisionsResolved());
    }

    @Test
    void maximumNightDeadlineForcesUnresolvedChoices() {
        session.beginLaterNightForTesting(0L);
        var ability = addAbility("advocate_choose");
        session.tick(19);
        assertEquals(MatchPhase.NIGHT_SELECTION, session.phase());
        assertEquals(NightDecisionState.UNRESOLVED, session.actions().nightDecisionState(actor, ability));
        session.tick(20);

        assertEquals(MatchPhase.NIGHT_RESOLUTION, session.phase());
        assertTrue(session.actions().allNightDecisionsResolved());
    }

    @Test
    void administratorCanForceDisconnectedDecision() {
        addAbility("advocate_choose");
        actor.setConnected(false);
        session.forceCloseNightSelection();
        assertEquals(MatchPhase.NIGHT_RESOLUTION, session.phase());
    }

    private net.methanium.veiled.game.ability.AbilityInstance addAbility(String id) {
        var ability = session.newAbilityInstance(actor, AbilityRegistry.get(id));
        actor.abilities().add(ability);
        return ability;
    }
}
