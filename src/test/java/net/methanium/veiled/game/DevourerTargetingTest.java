package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.TargetSpecContext;
import net.methanium.veiled.game.core.CoreStatuses;
import net.methanium.veiled.game.status.StatusLifetime;

class DevourerTargetingTest {
    @Test
    void devourAppliesHiddenStatusInsteadOfKilling() {
        var session = ExpandedRoleTestSupport.session("devourer", "monk", "soldier", "drunk", "spy", "imp");
        session.advanceRound();

        var result = ExpandedRoleTestSupport.resolve(session, 0, "devourer_devour", ExpandedRoleTestSupport.target(session, 1));

        assertTrue(result.successful());
        assertEquals(1, result.effects().statusApplications().size());
        assertEquals(CoreStatuses.DEVOURED, result.effects().statusApplications().getFirst().status());
        assertEquals(session.players().get(1).id(), result.effects().statusApplications().getFirst().target());
        assertTrue(result.effects().lethalAttempts().isEmpty());
    }

    @Test
    void alreadyDevouredTargetIsRejectedServerSide() {
        var session = ExpandedRoleTestSupport.session("devourer", "monk", "soldier", "drunk", "spy", "imp");
        session.advanceRound();
        var devourer = session.players().getFirst();
        var target = session.players().get(1);
        TestSessionFactory.applyStatus(session, new net.methanium.veiled.game.action.StatusApplication(
            devourer.id(), target.id(), CoreStatuses.DEVOURED, 0, new StatusLifetime.SourceDeath()));

        var result = ExpandedRoleTestSupport.resolve(session, 0, "devourer_devour", ExpandedRoleTestSupport.target(session, 1));

        assertFalse(result.successful());
        assertTrue(result.effects().statusApplications().isEmpty());
    }

    @Test
    void targetSpecMarksAlreadyDevouredPlayersUnavailable() {
        var session = ExpandedRoleTestSupport.session("devourer", "monk", "soldier", "drunk", "spy", "imp");
        var devourer = session.players().getFirst();
        var target = session.players().get(1);
        TestSessionFactory.applyStatus(session, new net.methanium.veiled.game.action.StatusApplication(
            devourer.id(), target.id(), CoreStatuses.DEVOURED, 0, new StatusLifetime.SourceDeath()));
        var ability = ExpandedRoleTestSupport.ability(devourer, "devourer_devour");

        var spec = ability.definition().effectiveTargetSpec(new TargetSpecContext(session, devourer, ability));

        assertEquals(List.of("tooltip.veiled.target.already_devoured"), spec.exclusions().stream()
            .filter(exclusion -> exclusion.player().equals(target.id()))
            .map(exclusion -> exclusion.reasonTranslationKey()).toList());
    }

    @Test
    void devourerDeathReleasesDevouredPlayers() {
        var session = ExpandedRoleTestSupport.session("devourer", "monk", "soldier", "drunk", "spy", "imp");
        var devourer = session.players().getFirst();
        var target = session.players().get(1);
        TestSessionFactory.applyStatus(session, new net.methanium.veiled.game.action.StatusApplication(
            devourer.id(), target.id(), CoreStatuses.DEVOURED, 0, new StatusLifetime.SourceDeath()));
        assertTrue(session.statuses().find(target, CoreStatuses.DEVOURED, devourer.id()).isPresent());

        session.statuses().expireSourceDeath(devourer.id());

        assertTrue(session.statuses().find(target, CoreStatuses.DEVOURED, devourer.id()).isEmpty());
    }
}
