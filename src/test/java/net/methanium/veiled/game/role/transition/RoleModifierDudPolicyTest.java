package net.methanium.veiled.game.role.transition;

import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.content.role.definition.RoleModifierBinding;
import net.methanium.veiled.game.mechanics.status.StatusLifetime;

class RoleModifierDudPolicyTest {
    @Test
    void defaultRoleModifierBindingBecomesInactiveWhileOwnerIsDevoured() {
        var session = TestSessionFactory.createConfiguredRoles("devourer", "soldier", "monk", "chef", "butler", "imp");
        var owner = session.players().get(1);
        var source = session.players().getFirst();
        var binding = RoleModifierBinding.aliveOnly("modifier", (Runnable) () -> {});
        assertTrue(binding.active(session, owner));

        TestSessionFactory.applyStatus(session, new StatusApplication(source.id(), owner.id(), CoreStatuses.DEVOURED,
            0, new StatusLifetime.SourceDeath()));

        assertFalse(binding.active(session, owner));
        assertTrue(new RoleModifierBinding<>((Runnable) () -> {},
            net.methanium.veiled.game.content.role.definition.RoleModifierLifePolicy.ALIVE_ONLY,
            net.methanium.veiled.game.content.role.definition.RoleEffectDudPolicy.UNAFFECTED, "modifier_unaffected").active(session, owner));
    }

    @Test
    void specialWinRulesDeclareTheirDevouredBehavior() {
        var expectedUnaffected = java.util.Set.of("martyr", "demagogue", "turncoat");
        var expectedAffected = java.util.Set.of("hitman", "hunter", "devourer", "plaguebearer");
        net.methanium.veiled.game.content.role.definition.RoleRegistry.initialize();
        for (String roleId : java.util.stream.Stream.concat(expectedUnaffected.stream(), expectedAffected.stream()).toList()) {
            var role = net.methanium.veiled.game.content.role.definition.RoleRegistry.get(roleId);
            assertFalse(role.winRules().isEmpty(), roleId);
            var expected = expectedUnaffected.contains(roleId)
                ? net.methanium.veiled.game.content.role.definition.RoleEffectDudPolicy.UNAFFECTED
                : net.methanium.veiled.game.content.role.definition.RoleEffectDudPolicy.AFFECTED_BY_DUD;
            assertTrue(role.winRules().stream().allMatch(rule -> rule.dudPolicy() == expected), roleId);
        }
    }
}
