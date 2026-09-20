package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.PresetRegistry;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.development.DevelopmentAbilities;
import net.methanium.veiled.game.development.DevelopmentRoles;
import net.methanium.veiled.game.role.RoleRegistry;

class ProductionContentTest {
    @Test
    void plannedContentRegistersAndValidates() {
        AbilityRegistry.initialize();
        DevelopmentAbilities.initialize();
        RoleRegistry.initialize();
        DevelopmentRoles.initialize();
        PresetRegistry.initialize();
        ContentValidator.validate();

        assertNotNull(RoleRegistry.get("ravenkeeper"));
        assertNotNull(RoleRegistry.get("greater_imp"));
        assertTrue(AbilityRegistry.all().stream().anyMatch(value -> value.id().equals("shabaloth_kill")));
    }
}
