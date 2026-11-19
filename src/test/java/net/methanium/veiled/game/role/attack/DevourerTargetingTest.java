package net.methanium.veiled.game.role.attack;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.mechanics.status.StatusLifetime;

class DevourerTargetingTest {
    @Test
    void devourAppliesHiddenStatusInsteadOfKilling() {
        var session = ExpandedRoleTestSupport.session("devourer", "monk", "soldier", "drunk", "spy", "imp");
        SessionTestAccess.advanceRound(session);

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
        SessionTestAccess.advanceRound(session);
        var devourer = session.players().getFirst();
        var target = session.players().get(1);
        TestSessionFactory.applyStatus(session, new net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication(
            devourer.id(), target.id(), CoreStatuses.DEVOURED, 0, new StatusLifetime.SourceDeath()));

        var result = ExpandedRoleTestSupport.resolve(session, 0, "devourer_devour", ExpandedRoleTestSupport.target(session, 1));

        assertFalse(result.successful());
        assertTrue(result.effects().statusApplications().isEmpty());
    }

    @Test
    void targetSpecMarksAlreadyDevouredPlayersUnavailable() {
        var session = sessionWithDevouredTarget();
        var devourer = session.players().getFirst();
        var target = session.players().get(1);
        var ability = ExpandedRoleTestSupport.ability(devourer, "devourer_devour");

        assertEquals(List.of("tooltip.veiled.target.already_devoured"),
            net.methanium.veiled.game.fixtures.RoleAbilityTestSupport.exclusions(session, devourer, ability, target));
    }

    @Test
    void devourerDeathReleasesDevouredPlayers() {
        var session = sessionWithDevouredTarget();
        var devourer = session.players().getFirst();
        var target = session.players().get(1);
        assertTrue(session.statuses().find(target, CoreStatuses.DEVOURED, devourer.id()).isPresent());

        session.statuses().expireSourceDeath(devourer.id());

        assertTrue(session.statuses().find(target, CoreStatuses.DEVOURED, devourer.id()).isEmpty());
    }
    private static net.methanium.veiled.game.session.state.GameSession sessionWithDevouredTarget() {
        var session = ExpandedRoleTestSupport.session("devourer", "monk", "soldier", "drunk", "spy", "imp");
        var devourer = session.players().getFirst();
        var target = session.players().get(1);
        TestSessionFactory.applyStatus(session, new net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication(
            devourer.id(), target.id(), CoreStatuses.DEVOURED, 0, new StatusLifetime.SourceDeath()));
        return session;
    }
}
