package net.methanium.veiled.game.setup;

import java.util.Map;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class RoleContentAssertions {
    private RoleContentAssertions() {}

    static void scoresAndAbilities(Map<String, int[]> expected) {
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
