package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.information.registration.RegistrationIdentity;
import net.methanium.veiled.game.information.registration.RegistrationModifier;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleModifierBinding;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RoleScores;
import net.methanium.veiled.game.role.RoleSetupHooks;
import net.methanium.veiled.game.role.RosterModifiers;
import net.methanium.veiled.game.role.Team;

class RegistrationQueryScopeTest {
    @Test
    void recordsTheChosenResolutionAndReusesItWithinTheQuery() {
        RoleRegistry.initialize();
        GameSession session = TestSessionFactory.create(5);
        var observer = session.players().getFirst();
        var subject = session.players().get(1);
        subject.setRole(new RoleInstance(roleRegisteredAsScarletWoman()));

        var scope = session.registration().beginQuery(observer.id());
        var first = scope.resolve(subject.id());
        var second = scope.resolve(subject.id());

        assertEquals(first, second);
        assertEquals(1, scope.trace().size());
        var recorded = scope.trace().getFirst();
        assertEquals("registered_as_scarlet_woman", recorded.actualIdentity().roleId());
        assertEquals("scarlet_woman", recorded.registeredIdentity().roleId());
        assertTrue(recorded.changed());
    }

    private static RoleDefinition roleRegisteredAsScarletWoman() {
        RegistrationModifier modifier = (context, current) -> List.of(
            new RegistrationIdentity("scarlet_woman", Team.BAD, RoleArchetype.ACCOMPLICE));
        return new RoleDefinition("registered_as_scarlet_woman", "", "", Team.GOOD, RoleArchetype.BURDENER,
            List.of(), RosterModifiers.NONE, List.of(), List.of(), List.of(),
            List.of(RoleModifierBinding.aliveOnly("registered_as_scarlet_woman_registration", modifier)), List.of(), RoleScores.UNSCORED,
            RoleSetupHooks.NONE, List.of(), List.of());
    }
}
