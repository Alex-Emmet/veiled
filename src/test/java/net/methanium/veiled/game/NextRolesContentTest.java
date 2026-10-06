package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.role.RoleRegistry;

/**
 * Pins the Complexity and Stability values documented in NextRoles.md so the
 * AUTO preset role pools stay reproducible.
 */
class NextRolesContentTest {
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

        for (var entry : expected.entrySet()) {
            var role = RoleRegistry.get(entry.getKey());
            var scores = role.scores();
            assertEquals(entry.getValue()[0], scores.complexity(), entry.getKey());
            assertEquals(entry.getValue()[1], scores.stability(), entry.getKey());
            assertEquals(entry.getValue()[2], scores.mimicry(), entry.getKey());
            assertTrue(role.abilityIds().stream().allMatch(id -> AbilityRegistry.all().stream()
                .anyMatch(ability -> ability.id().equals(id))), entry.getKey());
        }
    }
}
