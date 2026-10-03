package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.action.AbilityExecutor;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.death.DeathRecord;
import net.methanium.veiled.game.death.DeathSource;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.history.ExecutionRecord;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.Team;

class ExecutionInformationTest {
    @Test
    void poisonedAndDudUndertakerPreserveSuccessfulExecutionTrigger() {
        for (boolean poisoned : List.of(false, true)) {
            for (var mode : net.methanium.veiled.game.ability.AbilityExecutionMode.values()) {
                for (int history = 0; history < 3; history++) {
                    var session = TestSessionFactory.createConfiguredRoles("undertaker", "chef", "imp");
                    session.advanceRound();
                    session.advanceRound();
                    var undertaker = session.players().getFirst();
                    var target = session.players().get(1);
                    if (history > 0) session.ledger().execution(ExecutionRecord.successful(
                        session.round(), 100, target.id(), null, 17L, 10L));
                    if (history != 1) session.ledger().execution(ExecutionRecord.prevented(
                        session.round(), 200, session.players().getLast().id(), null, 11L));
                    if (poisoned) TestSessionFactory.applyStatus(session, new net.methanium.veiled.game.action.StatusApplication(
                        session.players().getLast().id(), undertaker.id(), net.methanium.veiled.game.core.CoreStatuses.POISONED, 1));
                    var ability = new AbilityInstance(session.content().ability("undertaker_info"));
                    ability.setExecutionMode(mode);
                    undertaker.abilities().add(ability);
                    var result = new AbilityExecutor(session).execute(
                        new AbilityIntent(undertaker.id(), ability.instanceId(), new AbilityTarget.NoTarget()), null);
                    assertEquals(history == 0 ? 0 : 1, result.effects().observations().size());
                    if (history > 0) {
                        var request = result.effects().observations().getFirst();
                        assertEquals(net.methanium.veiled.game.information.InformationSubject.player(target.id()), request.subject());
                        assertEquals("chef", request.mechanicalValue().roleId());
                        assertEquals(poisoned || mode == net.methanium.veiled.game.ability.AbilityExecutionMode.DUD,
                            result.effects().unreliableInformationForced());
                    }
                }
            }
        }
    }

    @Test
    void undertakerReadsLastDeathRatherThanLaterPreventedAttempt() {
        var session = TestSessionFactory.createConfiguredRoles("undertaker", "chef", "empath");
        session.advanceRound();
        session.advanceRound();
        var undertaker = session.players().stream()
            .filter(player -> player.role().definition().id().equals("undertaker")).findFirst().orElseThrow();
        var alice = session.players().stream()
            .filter(player -> player.role().definition().id().equals("chef")).findFirst().orElseThrow();
        var bob = session.players().stream()
            .filter(player -> player.role().definition().id().equals("empath")).findFirst().orElseThrow();
        session.ledger().execution(ExecutionRecord.successful(session.round(), 100, alice.id(), null, 17L, 10L));
        session.ledger().execution(ExecutionRecord.prevented(session.round(), 200, bob.id(), null, 11L));
        var ability = new AbilityInstance(session.content().ability("undertaker_info"));
        undertaker.abilities().add(ability);

        var result = new AbilityExecutor(session).execute(
            new AbilityIntent(undertaker.id(), ability.instanceId(), new AbilityTarget.NoTarget()), null);

        assertEquals("chef", result.effects().observations().getFirst().mechanicalValue().roleId());
    }

    @Test
    void undertakerGetsNoInformationFromPreventedAttempt() {
        var session = TestSessionFactory.createConfiguredRoles("undertaker", "chef", "imp");
        session.advanceRound();
        session.advanceRound();
        var undertaker = session.players().stream()
            .filter(player -> player.role().definition().id().equals("undertaker")).findFirst().orElseThrow();
        session.ledger().execution(ExecutionRecord.prevented(session.round(), 100,
            session.players().getLast().id(), null, 5L));
        var ability = new AbilityInstance(session.content().ability("undertaker_info"));
        undertaker.abilities().add(ability);

        var result = new AbilityExecutor(session).execute(
            new AbilityIntent(undertaker.id(), ability.instanceId(), new AbilityTarget.NoTarget()), null);

        assertTrue(result.effects().observations().isEmpty());
    }

    @Test
    void sageCanNameDeadDecoysInLateGame() {
        var session = TestSessionFactory.create(4);
        var sage = session.players().get(0);
        var instigator = session.players().get(1);
        var alice = session.players().get(2);
        var bob = session.players().get(3);
        sage.setRole(new RoleInstance(session.content().role("sage")));
        instigator.setRole(new RoleInstance(session.content().role("imp")));
        alice.markDead();
        bob.markDead();
        sage.markDead();
        var ability = new AbilityInstance(session.content().ability("sage_info"));
        sage.abilities().add(ability);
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
