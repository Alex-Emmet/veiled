package net.methanium.veiled.game.setup;

import net.methanium.veiled.game.mechanics.death.life.*;

import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;

/**
 * Pins the Complexity and Stability values documented in NextRoles.md so the
 * AUTO preset role pools stay reproducible.
 */
class NextRolesContentTest {
    @Test
    void devourerStatusRequiresTheCapturedLifeAndPendingChoiceCancelsOnDeath() {
        var session = ExpandedRoleTestSupport.session("devourer", "monk", "imp");
        var owner = session.players().getFirst();
        var ability = ExpandedRoleTestSupport.ability(owner, "devourer_devour");
        assertEquals(net.methanium.veiled.game.mechanics.ability.policy.PendingActionDeathPolicy.CANCEL_ON_DEATH,
            ability.definition().pendingDeathPolicy());
        var life = net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(owner);
        var lockedIntent = new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(owner.id(),
            ability.instanceId(), ExpandedRoleTestSupport.target(session, 1));
        var locked = new net.methanium.veiled.game.mechanics.action.intent.LockedNightAction(owner.id(), ability,
            lockedIntent, null, session.round(), session.round(), owner.roleGeneration(), 0, null, null, life);
        assertTrue(session.nightDeferrals().valid(locked));
        owner.markDead();
        owner.revive();
        assertTrue(!session.nightDeferrals().valid(locked));
        var output = new net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator();
        var intent = new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(owner.id(),
            ability.instanceId(), ExpandedRoleTestSupport.target(session, 1));
        assertTrue(ability.definition().effect().resolve(
            new net.methanium.veiled.game.mechanics.action.resolution.ResolutionContext(session, ability, null, life),
            intent, output));
        assertTrue(output.statusApplications().isEmpty());
    }

    @Test
    void registersAllElevenRolesWithTheirDocumentedScores() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();

        Map<String, int[]> expected = Map.ofEntries(
            Map.entry("hitman", new int[] {3, 2, -1}),
            Map.entry("hunter", new int[] {4, 3, -1}),
            Map.entry("devourer", new int[] {2, 1, -1}),
            Map.entry("scythe", new int[] {4, 1, -1}),
            Map.entry("plaguebearer", new int[] {3, 2, -1}),
            Map.entry("martyr", new int[] {2, 4, -1}),
            Map.entry("demagogue", new int[] {2, 4, -1}),
            Map.entry("provocateur", new int[] {3, 3, -1}),
            Map.entry("prosecutor", new int[] {2, 4, -1}),
            Map.entry("turncoat", new int[] {3, 3, -1}),
            Map.entry("heretic", new int[] {3, 3, -1}));

        RoleContentAssertions.scoresAndAbilities(expected);
    }
}
