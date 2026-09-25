package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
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
    void setup() throws ReflectiveOperationException {
        AbilityRegistry.initialize();
        session = TestSessionFactory.create(2);
        actor = session.players().getFirst();
        target = session.players().get(1);
        Field lifecycleField = GameSession.class.getDeclaredField("lifecycle");
        lifecycleField.setAccessible(true);
        var lifecycle = (net.methanium.veiled.game.lifecycle.MatchLifecycleController) lifecycleField.get(session);
        Field phasesField = lifecycle.getClass().getDeclaredField("phases");
        phasesField.setAccessible(true);
        ((PhaseController) phasesField.get(lifecycle)).beginOpenEnded(MatchPhase.NIGHT_SELECTION, 0);
        session.actions().beginNight();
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
        assertTrue(session.actions().nightComplete(target));
        session.tick(1);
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
    void optionalAbilityRequiresSelectionOrPass() {
        var ability = addAbility("assassin_kill");
        assertEquals(NightDecisionState.UNRESOLVED, session.actions().nightDecisionState(actor, ability));
        assertFalse(session.actions().nightComplete(actor));
        session.actions().passNightAbility(actor.id(), ability.instanceId());
        assertEquals(NightDecisionState.PASSED, session.actions().nightDecisionState(actor, ability));
        assertTrue(session.actions().nightComplete(actor));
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
    void emptyPoTargetIsASelectedChargeDecision() throws ReflectiveOperationException {
        Field lifecycleField = GameSession.class.getDeclaredField("lifecycle");
        lifecycleField.setAccessible(true);
        Object lifecycle = lifecycleField.get(session);
        Field roundField = lifecycle.getClass().getDeclaredField("round");
        roundField.setAccessible(true);
        roundField.setInt(lifecycle, 1);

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
        assertTrue(session.actions().allNightDecisionsResolved());
    }

    @Test
    void disconnectedPlayerStillBlocksNight() {
        var ability = addAbility("advocate_choose");
        actor.setConnected(false);
        session.tick(1);
        assertEquals(MatchPhase.NIGHT_SELECTION, session.phase());
        assertEquals(NightDecisionState.UNRESOLVED, session.actions().nightDecisionState(actor, ability));
    }

    @Test
    void minimumNightTimeDoesNotBypassRequiredDecision() {
        var ability = addAbility("advocate_choose");
        session.tick(100);
        assertEquals(MatchPhase.NIGHT_SELECTION, session.phase());
        assertFalse(session.actions().allNightDecisionsResolved());
        assertEquals(NightDecisionState.UNRESOLVED, session.actions().nightDecisionState(actor, ability));
    }

    @Test
    void administratorCanForceDisconnectedDecision() {
        var ability = addAbility("advocate_choose");
        actor.setConnected(false);
        assertEquals(NightDecisionState.UNRESOLVED, session.actions().nightDecisionState(actor, ability));
        session.forceCloseNightSelection();
        assertEquals(NightDecisionState.PASSED, session.actions().nightDecisionState(actor, ability));
        assertEquals(MatchPhase.NIGHT_RESOLUTION, session.phase());
    }

    private net.methanium.veiled.game.ability.AbilityInstance addAbility(String id) {
        var ability = session.newAbilityInstance(actor, AbilityRegistry.get(id));
        actor.abilities().add(ability);
        return ability;
    }
}
