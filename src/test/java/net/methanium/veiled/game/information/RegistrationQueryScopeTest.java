package net.methanium.veiled.game.information;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.knowledge.information.registration.RegistrationIdentity;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationModifier;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.RoleModifierBinding;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.definition.RoleScores;
import net.methanium.veiled.game.content.role.setup.RoleSetupHooks;
import net.methanium.veiled.game.content.role.roster.model.RosterModifiers;
import net.methanium.veiled.game.content.role.definition.Team;

class RegistrationQueryScopeTest {
    @Test
    void randomRecluseIdentityStaysAtomicWithinTheScope() {
        var session = ExpandedRoleTestSupport.session("hunter", "recluse", "monk", "spy", "imp");
        var subject = session.players().get(1);
        var scope = session.registration().beginQuery(session.players().getFirst().id());
        var possibilities = scope.possibilities(subject.id());
        var identity = scope.resolve(subject.id());
        assertTrue(possibilities.contains(identity));
        assertEquals(List.of(identity), scope.possibilities(subject.id()));
        assertEquals(identity, scope.resolve(subject.id()));
        var role = session.content().role(identity.roleId());
        assertEquals(role.team(), identity.team());
        assertEquals(role.archetype(), identity.archetype());
        assertEquals(1, scope.trace().size());
        assertEquals(identity, scope.trace().getFirst().registeredIdentity());
    }

    @Test
    void recordsTheChosenResolutionAndReusesItWithinTheQuery() {
        RoleRegistry.initialize();
        GameSession session = TestSessionFactory.create(5);
        var observer = session.players().getFirst();
        var subject = session.players().get(1);
        PlayerTestAccess.setRole(subject, new RoleInstance(roleRegisteredAsScarletWoman()));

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
