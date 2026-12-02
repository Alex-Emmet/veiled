package net.methanium.veiled.game.role.voting;

import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.win.rules.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.game.mechanics.event.GameEvent;

class ProsecutorTest {
    @Test
    void committedNominationWinsAfterProsecutorDies() {
        var fixture = committedNomination();
        var session = fixture.session();
        var prosecutor = fixture.prosecutor();
        var target = fixture.target();
        long nominationId = fixture.nominationId();
        assertEquals(1, session.committedEffects().executionWins().size());

        prosecutor.markDead();
        var execution = session.execution().execute(new net.methanium.veiled.game.mechanics.action.effect.life.ExecutionEffect(
            prosecutor.id(), target.id(), true, nominationId));
        assertTrue(execution.execution().died());
        var outcome = new net.methanium.veiled.game.mechanics.win.rules.WinConditionEvaluator(session).evaluate().orElseThrow();
        assertEquals(net.methanium.veiled.game.content.role.definition.Team.BAD, outcome.winningTeam());
        assertEquals("prosecutor_execution", outcome.ruleId());
    }

    @Test
    void committedNominationDoesNotMatchAnotherNominationId() {
        var fixture = committedNomination();
        var session = fixture.session();
        var prosecutor = fixture.prosecutor();
        var target = fixture.target();
        long nominationId = fixture.nominationId();
        session.ledger().nomination(new net.methanium.veiled.game.history.meeting.NominationRecord(
            session.round(), session.currentTick(), prosecutor.id(), target.id(), nominationId + 1));

        var execution = session.execution().execute(new net.methanium.veiled.game.mechanics.action.effect.life.ExecutionEffect(
            prosecutor.id(), target.id(), true, nominationId + 1));
        assertTrue(execution.execution().died());
        assertFalse(new net.methanium.veiled.game.mechanics.win.rules.WinConditionEvaluator(session).evaluate()
            .filter(outcome -> outcome.ruleId().equals("prosecutor_execution")).isPresent());
    }

    @Test
    void nominationOfLearnedTargetQualifies() {
        var fixture = learnedTarget();
        var session = fixture.session();
        var prosecutor = fixture.prosecutor();
        var target = fixture.target();

        var result = triggerNomination(session, prosecutor, target);

        assertTrue(result.successful());
        assertEquals(1, result.effects().executionWins().size());
        assertEquals(target.id(), result.effects().executionWins().getFirst().executionTarget());
    }

    @Test
    void nominationOfOtherPlayersDoesNotQualify() {
        var fixture = learnedTarget();
        var session = fixture.session();
        var prosecutor = fixture.prosecutor();
        var other = session.players().get(2);

        assertFalse(available(session, prosecutor, prosecutor, other));
    }

    @Test
    void nominationsByOtherPlayersDoNotQualify() {
        var fixture = learnedTarget();
        var session = fixture.session();
        var prosecutor = fixture.prosecutor();
        var target = fixture.target();
        var nominator = session.players().get(2);

        assertFalse(available(session, prosecutor, nominator, target));
    }

    @Test
    void bindingRequiresLivingProsecutor() {
        var fixture = learnedTarget();
        var session = fixture.session();
        var prosecutor = fixture.prosecutor();
        var target = fixture.target();
        prosecutor.markDead();

        var result = triggerNomination(session, prosecutor, target);

        assertTrue(result.effects().executionWins().isEmpty());
    }

    private record TargetFixture(GameSession session, net.methanium.veiled.game.participant.player.GamePlayer prosecutor,
            net.methanium.veiled.game.participant.player.GamePlayer target) {}
    private record CommittedFixture(GameSession session, net.methanium.veiled.game.participant.player.GamePlayer prosecutor,
            net.methanium.veiled.game.participant.player.GamePlayer target, long nominationId) {}

    private static TargetFixture learnedTarget() {
        var session = ExpandedRoleTestSupport.session("prosecutor", "monk", "soldier", "spy", "imp");
        var prosecutor = session.players().getFirst();
        var target = session.players().get(1);
        session.memory().set(CoreMemoryKeys.PROSECUTOR_TARGET, target.id());
        return new TargetFixture(session, prosecutor, target);
    }

    private static CommittedFixture committedNomination() {
        var fixture = learnedTarget();
        var session = fixture.session();
        var prosecutor = fixture.prosecutor();
        var target = fixture.target();
        long nominationId = 42L;
        session.ledger().nomination(new net.methanium.veiled.game.history.meeting.NominationRecord(
            session.round(), session.currentTick(), prosecutor.id(), target.id(), nominationId));
        var ability = ExpandedRoleTestSupport.ability(prosecutor, "prosecutor_bind_nomination");
        var resolution = session.executeTriggered(new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(
            prosecutor.id(), ability.instanceId(), new AbilityTarget.NoTarget()),
            new GameEvent.PlayerNominated(prosecutor.id(), target.id(), session.round(), nominationId));
        new net.methanium.veiled.game.mechanics.action.resolution.EffectResolver(session)
            .apply(java.util.List.of(resolution), DeathCause.ABILITY);
        return new CommittedFixture(session, prosecutor, target, nominationId);
    }

    private static net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution triggerNomination(
            GameSession session, net.methanium.veiled.game.participant.player.GamePlayer nominator,
            net.methanium.veiled.game.participant.player.GamePlayer nominee) {
        var prosecutor = session.players().getFirst();
        return session.executeTriggered(new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(prosecutor.id(),
            ExpandedRoleTestSupport.ability(prosecutor, "prosecutor_bind_nomination").instanceId(),
            new AbilityTarget.NoTarget()),
            new GameEvent.PlayerNominated(nominator.id(), nominee.id(), session.round(), 1L));
    }

    private static boolean available(GameSession session,
            net.methanium.veiled.game.participant.player.GamePlayer prosecutor,
            net.methanium.veiled.game.participant.player.GamePlayer nominator,
            net.methanium.veiled.game.participant.player.GamePlayer nominee) {
        var ability = ExpandedRoleTestSupport.ability(prosecutor, "prosecutor_bind_nomination");
        return ability.definition().eventRule().matches(session, prosecutor, ability,
            new GameEvent.PlayerNominated(nominator.id(), nominee.id(), session.round(), 1L));
    }
}
