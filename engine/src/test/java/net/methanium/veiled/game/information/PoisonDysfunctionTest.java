package net.methanium.veiled.game.information;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.mechanics.status.StatusLifetime;

class PoisonDysfunctionTest {
    @Test
    void poisonDoesNotSuppressInstigatorKills() {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint");
        SessionTestAccess.advanceRound(session);
        var imp = TestSessionFactory.playerByRole(session, "imp");
        var monk = TestSessionFactory.playerByRole(session, "monk");
        TestSessionFactory.applyStatus(session, new StatusApplication(monk.id(), imp.id(), CoreStatuses.POISONED, 1,
            new StatusLifetime.EndOfDay(1)));
        var ability = install(imp, "imp_kill");

        var resolution = new AbilityExecutor(session).execute(new AbilityIntent(imp.id(), ability.instanceId(),
            new AbilityTarget.PlayerTarget(monk.id())), null);

        assertTrue(resolution.successful());
        assertEquals(1, resolution.effects().lethalAttempts().size());
        assertTrue(monk.alive());
    }

    @Test
    void poisonMakesLookoutInformationUnreliableInsteadOfSuppressingIt() {
        var session = TestSessionFactory.createConfiguredRoles("lookout", "adder", "imp", "saint");
        var lookout = TestSessionFactory.playerByRole(session, "lookout");
        var adder = TestSessionFactory.playerByRole(session, "adder");
        var imp = TestSessionFactory.playerByRole(session, "imp");
        TestSessionFactory.applyStatus(session, new StatusApplication(adder.id(), lookout.id(), CoreStatuses.POISONED,
            1, new StatusLifetime.EndOfDay(1)));
        var ability = install(lookout, "lookout_info");

        var resolution = new AbilityExecutor(session).execute(new AbilityIntent(lookout.id(), ability.instanceId(),
            new AbilityTarget.PlayerTarget(imp.id())), null);

        assertTrue(resolution.effects().unreliableInformationForced());
        assertFalse(resolution.effects().observations().isEmpty());
    }

    @Test
    void poisonedAdderStillCommitsItsDelayedAttack() {
        var session = TestSessionFactory.createConfiguredRoles("adder", "monk", "saint");
        var adder = TestSessionFactory.playerByRole(session, "adder");
        var target = TestSessionFactory.playerByRole(session, "monk");
        TestSessionFactory.applyStatus(session, new StatusApplication(target.id(), adder.id(), CoreStatuses.POISONED,
            1, new StatusLifetime.EndOfDay(1)));
        var ability = install(adder, "adder_poison");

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
        var adder = TestSessionFactory.playerByRole(session, "adder");
        var target = TestSessionFactory.playerByRole(session, "monk");
        var ability = install(adder, "adder_poison");
        var resolution = new AbilityExecutor(session).execute(new AbilityIntent(adder.id(), ability.instanceId(),
            new AbilityTarget.PlayerTarget(target.id())), null);

        session.applyAbilityResolutions(java.util.List.of(resolution));
        session.roles().transform(adder.id(), session.content().role("saint"));

        var strike = session.committedEffects().scheduledLethals().getFirst();
        assertEquals(target.id(), strike.target());
        assertEquals(adder.id(), strike.source().actor());
        assertEquals("adder", strike.source().roleId());
    }
    private static AbilityInstance install(net.methanium.veiled.game.participant.player.GamePlayer player, String abilityId) {
        var ability = new AbilityInstance(AbilityRegistry.get(abilityId));
        PlayerTestAccess.addAbility(player, ability);
        return ability;
    }

}
