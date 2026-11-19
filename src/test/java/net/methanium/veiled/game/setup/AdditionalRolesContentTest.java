package net.methanium.veiled.game.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;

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

        RoleContentAssertions.scoresAndAbilities(expected);
        assertTrue(RoleRegistry.get("general").abilityIds().contains("instigator_safe_claims"));
        assertTrue(RoleRegistry.get("adder").abilityIds().contains("instigator_safe_claims"));
        assertTrue(!RoleRegistry.get("general").scores().stableForAuto());
    }
}
