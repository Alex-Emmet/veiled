package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertFalse;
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
    void poisonSuppressesMechanicalAbilities() {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint");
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

        assertTrue(resolution.effects().lethalAttempts().isEmpty());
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
}
