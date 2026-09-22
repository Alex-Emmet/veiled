package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.PresetRegistry;

import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.ability.ActionVisibility;
import net.methanium.veiled.game.ability.OwnerLifePolicy;
import net.methanium.veiled.game.ability.ResolutionStep;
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

    @Test
    void mayorAndMoonchildUseCorrectResolutionRules() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();

        var mayor = RoleRegistry.get("mayor");
        assertTrue(mayor.winSuppressions().stream()
            .anyMatch(rule -> rule == net.methanium.veiled.game.win.StandardWinRules.MAYOR_FINAL_THREE_HOLD));

        var moonchild = AbilityRegistry.get("moonchild_resolve");
        assertEquals(OwnerLifePolicy.DEAD_ONLY, moonchild.ownerLifePolicy());
        assertEquals(ResolutionStep.PROTECTION_AND_LETHAL, moonchild.resolutionStep());
        assertEquals(ActionVisibility.PUBLIC, AbilityRegistry.get("moonchild_choice").actionVisibility());
        assertEquals(ActionVisibility.PRIVATE, AbilityRegistry.get("ravenkeeper_info").actionVisibility());
    }
}
