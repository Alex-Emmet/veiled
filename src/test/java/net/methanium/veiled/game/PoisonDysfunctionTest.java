package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.action.AbilityExecutor;
import net.methanium.veiled.game.action.StatusApplication;
import net.methanium.veiled.game.core.CoreStatuses;
import net.methanium.veiled.game.status.StatusLifetime;

class PoisonDysfunctionTest {
    @Test
    void poisonDoesNotSuppressInstigatorKills() {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint");
        session.advanceRound();
        var imp = session.players().stream().filter(player -> player.role().definition().id().equals("imp"))
            .findFirst().orElseThrow();
        var monk = session.players().stream().filter(player -> player.role().definition().id().equals("monk"))
            .findFirst().orElseThrow();
        TestSessionFactory.applyStatus(session, new StatusApplication(monk.id(), imp.id(), CoreStatuses.POISONED, 1,
            new StatusLifetime.EndOfDay(1)));
        var ability = new AbilityInstance(AbilityRegistry.get("imp_kill"));
        imp.abilities().add(ability);

        var resolution = new AbilityExecutor(session).execute(new AbilityIntent(imp.id(), ability.instanceId(),
            new AbilityTarget.PlayerTarget(monk.id())), null);

        assertTrue(resolution.successful());
        assertEquals(1, resolution.effects().lethalAttempts().size());
        assertTrue(monk.alive());
    }

    @Test
    void poisonMakesLookoutInformationUnreliableInsteadOfSuppressingIt() {
        var session = TestSessionFactory.createConfiguredRoles("lookout", "adder", "imp", "saint");
        var lookout = session.players().stream().filter(player -> player.role().definition().id().equals("lookout"))
            .findFirst().orElseThrow();
        var adder = session.players().stream().filter(player -> player.role().definition().id().equals("adder"))
            .findFirst().orElseThrow();
        var imp = session.players().stream().filter(player -> player.role().definition().id().equals("imp"))
            .findFirst().orElseThrow();
        TestSessionFactory.applyStatus(session, new StatusApplication(adder.id(), lookout.id(), CoreStatuses.POISONED,
            1, new StatusLifetime.EndOfDay(1)));
        var ability = new AbilityInstance(AbilityRegistry.get("lookout_info"));
        lookout.abilities().add(ability);

        var resolution = new AbilityExecutor(session).execute(new AbilityIntent(lookout.id(), ability.instanceId(),
            new AbilityTarget.PlayerTarget(imp.id())), null);

        assertTrue(resolution.effects().unreliableInformationForced());
        assertFalse(resolution.effects().observations().isEmpty());
    }

    @Test
    void poisonedAdderStillCommitsItsDelayedAttack() {
        var session = TestSessionFactory.createConfiguredRoles("adder", "monk", "saint");
        var adder = session.players().stream().filter(player -> player.role().definition().id().equals("adder"))
            .findFirst().orElseThrow();
        var target = session.players().stream().filter(player -> player.role().definition().id().equals("monk"))
            .findFirst().orElseThrow();
        TestSessionFactory.applyStatus(session, new StatusApplication(target.id(), adder.id(), CoreStatuses.POISONED,
            1, new StatusLifetime.EndOfDay(1)));
        var ability = new AbilityInstance(AbilityRegistry.get("adder_poison"));
        adder.abilities().add(ability);

        var resolution = new AbilityExecutor(session).execute(new AbilityIntent(adder.id(), ability.instanceId(),
            new AbilityTarget.PlayerTarget(target.id())), null);

        assertTrue(resolution.successful());
        assertEquals(1, resolution.effects().statusApplications().size());
        assertEquals(1, resolution.effects().scheduledLethals().size());
        session.applyAbilityResolutions(java.util.List.of(resolution));
        assertEquals(1, session.committedEffects().scheduledLethals().size());
    }

    @Test
    void successfulAdderPoisonCommitsAnAttackThatSurvivesTransformation() {
        var session = TestSessionFactory.createConfiguredRoles("adder", "monk", "saint");
        var adder = session.players().stream().filter(player -> player.role().definition().id().equals("adder"))
            .findFirst().orElseThrow();
        var target = session.players().stream().filter(player -> player.role().definition().id().equals("monk"))
            .findFirst().orElseThrow();
        var ability = new AbilityInstance(AbilityRegistry.get("adder_poison"));
        adder.abilities().add(ability);
        var resolution = new AbilityExecutor(session).execute(new AbilityIntent(adder.id(), ability.instanceId(),
            new AbilityTarget.PlayerTarget(target.id())), null);

        session.applyAbilityResolutions(java.util.List.of(resolution));
        session.roles().transform(adder.id(), session.content().role("saint"));

        var strike = session.committedEffects().scheduledLethals().getFirst();
        assertEquals(target.id(), strike.target());
        assertEquals(adder.id(), strike.source().actor());
        assertEquals("adder", strike.source().roleId());
    }
}
