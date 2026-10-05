package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.action.StatusApplication;
import net.methanium.veiled.game.core.CoreStatuses;
import net.methanium.veiled.game.role.RoleModifierBinding;
import net.methanium.veiled.game.status.StatusLifetime;

class RoleModifierDudPolicyTest {
    @Test
    void defaultRoleModifierBindingBecomesInactiveWhileOwnerIsDevoured() {
        var session = TestSessionFactory.createConfiguredRoles("devourer", "soldier", "monk", "chef", "butler", "imp");
        var owner = session.players().get(1);
        var source = session.players().getFirst();
        var binding = RoleModifierBinding.aliveOnly("modifier");
        assertTrue(binding.active(session, owner));

        TestSessionFactory.applyStatus(session, new StatusApplication(source.id(), owner.id(), CoreStatuses.DEVOURED,
            0, new StatusLifetime.SourceDeath()));

        assertFalse(binding.active(session, owner));
        assertTrue(RoleModifierBinding.aliveOnlyUnaffected("modifier").active(session, owner));
    }
}
