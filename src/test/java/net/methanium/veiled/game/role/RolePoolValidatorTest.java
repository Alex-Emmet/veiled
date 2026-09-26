package net.methanium.veiled.game.role;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.game.ContentCatalog;

class RolePoolValidatorTest {
    private ContentCatalog content;
    private RolePoolValidator validator;

    @BeforeEach
    void setup() {
        net.methanium.veiled.game.ability.AbilityRegistry.initialize();
        net.methanium.veiled.game.core.CoreAbilities.initialize();
        net.methanium.veiled.game.role.RoleRegistry.initialize();
        net.methanium.veiled.game.core.CoreRoles.initialize();
        content = ContentCatalog.fromRegistries();
        validator = new RolePoolValidator(content);
    }

    @Test
    void validPoolWithAlternativesPasses() {
        ArchetypePreset preset = preset(Map.of(5, new RosterCounts(3, 1, 0, 1)));
        Set<String> pool = Set.of("washerwoman", "chef", "monk", "empath",
            "recluse", "butler", "saint", "imp", "po");

        var result = validator.validate(preset, 5, pool);

        assertTrue(result.valid(), result.issues().toString());
        assertTrue(result.impossibleRoles().isEmpty());
        assertTrue(result.guaranteedRoles().isEmpty());
    }

    @Test
    void drunkClaimRequiresAnAbsentGoodRole() {
        ArchetypePreset preset = preset(Map.of(5, new RosterCounts(3, 1, 0, 1)));
        Set<String> pool = Set.of("washerwoman", "chef", "monk", "drunk", "imp");

        var result = validator.validate(preset, 5, pool);

        assertFalse(result.valid());
        assertEquals("role_pool.no_valid_roster", result.issues().getFirst().code());
    }

    @Test
    void singlePossibleInstigatorIsRejectedAsGuaranteed() {
        ArchetypePreset preset = preset(Map.of(4, new RosterCounts(2, 1, 0, 1)));
        Set<String> pool = Set.of("washerwoman", "chef", "monk", "empath",
            "butler", "saint", "recluse", "imp");

        var result = validator.validate(preset, 4, pool);

        assertFalse(result.valid());
        assertTrue(result.guaranteedRoles().contains("imp"));
        assertEquals(Set.of("imp"), result.guaranteedRoles());
    }

    @Test
    void secondInstigatorClearsGuarantee() {
        ArchetypePreset preset = preset(Map.of(4, new RosterCounts(2, 1, 0, 1)));
        Set<String> pool = Set.of("washerwoman", "chef", "monk", "empath",
            "butler", "saint", "recluse", "imp", "po");

        var result = validator.validate(preset, 4, pool);

        assertTrue(result.valid(), result.issues().toString());
        assertTrue(result.guaranteedRoles().isEmpty());
    }

    private static ArchetypePreset preset(Map<Integer, RosterCounts> counts) {
        return new ArchetypePreset("validator-test", counts, Set.of());
    }
}
