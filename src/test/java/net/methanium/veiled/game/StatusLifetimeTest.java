package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.action.StatusApplication;
import net.methanium.veiled.game.ability.ResolutionStep;
import net.methanium.veiled.game.core.CoreStatuses;
import net.methanium.veiled.game.status.StatusLifetime;

class StatusLifetimeTest {
    @Test
    void sourceDeathLifetimeExpiresStatusesOwnedByThatSource() {
        var session = TestSessionFactory.createConfiguredRoles("devourer", "soldier", "monk", "chef", "butler", "imp");
        var source = session.players().getFirst();
        var target = session.players().get(1);
        TestSessionFactory.applyStatus(session, new StatusApplication(source.id(), target.id(), CoreStatuses.DEVOURED,
            0, new StatusLifetime.SourceDeath()));

        session.statuses().expireSourceDeath(source.id());

        assertFalse(session.statuses().find(target, CoreStatuses.DEVOURED, source.id()).isPresent());
    }

    @Test
    void deathServiceExpiresSourceOwnedStatusesDuringFinalization() {
        var session = TestSessionFactory.createConfiguredRoles("devourer", "soldier", "monk", "chef", "butler", "imp");
        var source = session.players().getFirst();
        var target = session.players().get(1);
        TestSessionFactory.applyStatus(session, new StatusApplication(source.id(), target.id(), CoreStatuses.DEVOURED,
            0, new StatusLifetime.SourceDeath()));

        session.deaths().resolve(source.id(), DeathCause.NIGHT_KILL);

        assertFalse(session.statuses().find(target, CoreStatuses.DEVOURED, source.id()).isPresent());
    }

    @Test
    void explicitNightBoundaryExpiresOnlyTheMatchingRoundAndStep() {
        var session = TestSessionFactory.createConfiguredRoles("adder", "monk", "imp");
        var adder = session.players().stream().filter(player -> player.role().definition().id().equals("adder"))
            .findFirst().orElseThrow();
        var target = session.players().stream().filter(player -> player.role().definition().id().equals("monk"))
            .findFirst().orElseThrow();
        TestSessionFactory.applyStatus(session, new StatusApplication(adder.id(), target.id(), CoreStatuses.POISONED,
            1, new StatusLifetime.AfterNightStep(1, ResolutionStep.PROTECTION_AND_LETHAL)));

        session.statuses().expireAfterNightStep(0, ResolutionStep.PROTECTION_AND_LETHAL);
        assertTrue(session.statuses().find(target, CoreStatuses.POISONED, adder.id()).isPresent());
        session.statuses().expireAfterNightStep(1, ResolutionStep.INFORMATION);
        assertTrue(session.statuses().find(target, CoreStatuses.POISONED, adder.id()).isPresent());
        session.statuses().expireAfterNightStep(1, ResolutionStep.PROTECTION_AND_LETHAL);
        assertFalse(session.statuses().find(target, CoreStatuses.POISONED, adder.id()).isPresent());
    }
}
