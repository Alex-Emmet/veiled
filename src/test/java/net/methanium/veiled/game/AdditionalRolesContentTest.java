package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.role.RoleRegistry;

class AdditionalRolesContentTest {
    @Test
    void registersAllTwelveRolesWithTheirSpecifiedScores() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();

        Map<String, int[]> expected = Map.ofEntries(
            Map.entry("hostess", new int[] {1, 3, 4}),
            Map.entry("taster", new int[] {2, 3, 3}),
            Map.entry("innkeeper", new int[] {2, 3, 4}),
            Map.entry("mourner", new int[] {1, 3, 4}),
            Map.entry("beloved", new int[] {1, 3, 4}),
            Map.entry("pardoner", new int[] {2, 3, -1}),
            Map.entry("fearmonger", new int[] {3, 3, -1}),
            Map.entry("goblin", new int[] {2, 3, -1}),
            Map.entry("adder", new int[] {3, 3, -1}),
            Map.entry("general", new int[] {4, 1, -1}),
            Map.entry("lookout", new int[] {2, 3, 3}),
            Map.entry("bodyguard", new int[] {2, 3, 4}));

        for (var entry : expected.entrySet()) {
            var role = RoleRegistry.get(entry.getKey());
            var scores = role.scores();
            assertEquals(entry.getValue()[0], scores.complexity(), entry.getKey());
            assertEquals(entry.getValue()[1], scores.stability(), entry.getKey());
            assertEquals(entry.getValue()[2], scores.mimicry(), entry.getKey());
            assertTrue(role.abilityIds().stream().allMatch(id -> AbilityRegistry.all().stream()
                .anyMatch(ability -> ability.id().equals(id))), entry.getKey());
        }
        assertTrue(RoleRegistry.get("general").abilityIds().contains("instigator_safe_claims"));
        assertTrue(RoleRegistry.get("adder").abilityIds().contains("instigator_safe_claims"));
        assertTrue(!RoleRegistry.get("general").scores().stableForAuto());
    }
}
