package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Set;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.PresetRegistry;

import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.ability.ActionVisibility;
import net.methanium.veiled.game.ability.OwnerLifePolicy;
import net.methanium.veiled.game.ability.ResolutionStep;
import net.methanium.veiled.game.development.DevelopmentAbilities;
import net.methanium.veiled.game.development.DevelopmentRoles;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RosterCounts;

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

    @Test
    void unreliableInformationAbilitiesAreNotFixed() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
        Set<String> expected = Set.of(
            "washerwoman_info", "librarian_info", "investigator_info", "chef_info", "grandmother_setup",
            "clockmaker_info", "empath_info", "undertaker_info", "oracle_info", "town_crier_info",
            "flowergirl_info", "coroner_info", "spy_grimoire", "juggler_result", "juggler_guesses",
            "fortune_teller_info", "dreamer_info", "ravenkeeper_info", "sage_info");
        assertTrue(expected.stream().allMatch(id ->
            AbilityRegistry.get(id).dysfunctionPolicy()
                == net.methanium.veiled.game.ability.DysfunctionPolicy.UNRELIABLE_INFORMATION));
    }

    @Test
    void productionRosterModifiersAreOrderIndependent() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
        var modifiers = RoleRegistry.all().stream().filter(role -> role.rosterModifier().changesRoster()).toList();
        RosterCounts base = new RosterCounts(8, 2, 2, 1);
        for (var first : modifiers) for (var second : modifiers) {
            var firstThenSecond = second.rosterModifier().modify(first.rosterModifier().modify(base));
            var secondThenFirst = first.rosterModifier().modify(second.rosterModifier().modify(base));
            assertEquals(firstThenSecond, secondThenFirst,
                first.id() + " and " + second.id() + " are order-sensitive");
        }
    }
}
