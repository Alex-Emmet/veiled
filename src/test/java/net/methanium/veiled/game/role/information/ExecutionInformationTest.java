package net.methanium.veiled.game.role.information;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.death.model.DeathSource;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.Team;

class ExecutionInformationTest {
    private static GameSession undertakerSession(String thirdRole) {
        var session = TestSessionFactory.createConfiguredRoles("undertaker", "chef", thirdRole);
        SessionTestAccess.advanceRound(session);
        SessionTestAccess.advanceRound(session);
        return session;
    }

    private static net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution undertakerInformation(
            GameSession session, net.methanium.veiled.game.participant.player.GamePlayer undertaker) {
        var ability = new AbilityInstance(session.content().ability("undertaker_info"));
        PlayerTestAccess.addAbility(undertaker, ability);
        return new AbilityExecutor(session).execute(
            new AbilityIntent(undertaker.id(), ability.instanceId(), new AbilityTarget.NoTarget()), null);
    }

    @Test
    void poisonedAndDudUndertakerPreserveSuccessfulExecutionTrigger() {
        for (boolean poisoned : List.of(false, true)) {
            for (var mode : net.methanium.veiled.game.mechanics.ability.policy.AbilityExecutionMode.values()) {
                for (int history = 0; history < 3; history++) {
                    var session = undertakerSession("imp");
                    var undertaker = session.players().getFirst();
                    var target = session.players().get(1);
                    if (history > 0) session.ledger().execution(ExecutionRecord.successful(
                        session.round(), 100, target.id(), null, 17L, 10L));
                    if (history != 1) session.ledger().execution(ExecutionRecord.prevented(
                        session.round(), 200, session.players().getLast().id(), null, 11L));
                    if (poisoned) TestSessionFactory.applyStatus(session, new net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication(
                        session.players().getLast().id(), undertaker.id(), net.methanium.veiled.game.content.core.CoreStatuses.POISONED, 1));
                    var ability = new AbilityInstance(session.content().ability("undertaker_info"));
                    ability.setExecutionMode(mode);
                    PlayerTestAccess.addAbility(undertaker, ability);
                    var result = new AbilityExecutor(session).execute(
                        new AbilityIntent(undertaker.id(), ability.instanceId(), new AbilityTarget.NoTarget()), null);
                    assertEquals(history == 0 ? 0 : 1, result.effects().observations().size());
                    if (history > 0) {
                        var request = result.effects().observations().getFirst();
                        assertEquals(net.methanium.veiled.game.knowledge.information.value.InformationSubject.player(target.id()), request.subject());
                        assertEquals("chef", request.mechanicalValue().roleId());
                        assertEquals(poisoned || mode == net.methanium.veiled.game.mechanics.ability.policy.AbilityExecutionMode.DUD,
                            result.effects().unreliableInformationForced());
                    }
                }
            }
        }
    }

    @Test
    void undertakerReadsLastDeathRatherThanLaterPreventedAttempt() {
        var session = undertakerSession("empath");
        var undertaker = session.players().stream()
            .filter(player -> player.role().definition().id().equals("undertaker")).findFirst().orElseThrow();
        var alice = session.players().stream()
            .filter(player -> player.role().definition().id().equals("chef")).findFirst().orElseThrow();
        var bob = session.players().stream()
            .filter(player -> player.role().definition().id().equals("empath")).findFirst().orElseThrow();
        session.ledger().execution(ExecutionRecord.successful(session.round(), 100, alice.id(), null, 17L, 10L));
        session.ledger().execution(ExecutionRecord.prevented(session.round(), 200, bob.id(), null, 11L));
        var result = undertakerInformation(session, undertaker);

        assertEquals("chef", result.effects().observations().getFirst().mechanicalValue().roleId());
    }

    @Test
    void undertakerGetsNoInformationFromPreventedAttempt() {
        var session = undertakerSession("imp");
        var undertaker = session.players().stream()
            .filter(player -> player.role().definition().id().equals("undertaker")).findFirst().orElseThrow();
        session.ledger().execution(ExecutionRecord.prevented(session.round(), 100,
            session.players().getLast().id(), null, 5L));
        var result = undertakerInformation(session, undertaker);

        assertTrue(result.effects().observations().isEmpty());
    }

    @Test
    void sageCanNameDeadDecoysInLateGame() {
        var session = TestSessionFactory.createConfiguredRoles("sage", "imp", "monk", "chef");
        var sage = session.players().get(0);
        var instigator = session.players().get(1);
        var alice = session.players().get(2);
        var bob = session.players().get(3);
        alice.markDead();
        bob.markDead();
        sage.markDead();
        var ability = new AbilityInstance(session.content().ability("sage_info"));
        PlayerTestAccess.addAbility(sage, ability);
        var death = new DeathRecord(sage.id(), DeathCause.NIGHT_KILL, session.round(), MatchPhase.NIGHT_RESOLUTION,
            List.of(new DeathSource(instigator.id(), "imp_kill", AttackKind.DEMON_NIGHT_KILL,
                Team.BAD, RoleArchetype.INSTIGATOR)));

        var result = new AbilityExecutor(session).execute(
            new AbilityIntent(sage.id(), ability.instanceId(), new AbilityTarget.NoTarget()), new GameEvent.PlayerDied(death));

        var reading = result.effects().observations().getFirst().mechanicalValue();
        assertEquals(2, Set.copyOf(reading.players()).size());
        assertTrue(reading.players().contains(instigator.id()));
        assertTrue(reading.players().contains(alice.id()) || reading.players().contains(bob.id()));
        assertFalse(reading.players().contains(sage.id()));
    }
}
