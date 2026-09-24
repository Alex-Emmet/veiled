package net.methanium.veiled.game.presentation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.ability.ActionWindow;
import net.methanium.veiled.game.core.CoreContent;
import net.methanium.veiled.game.ability.TargetInputKind;
import net.methanium.veiled.game.ability.TriggerInteraction;

final class ActionPresentationRegistryTest {
    @BeforeAll
    static void initialize() {
        CoreContent.initialize();
    }

    @Test
    void coreActionsHaveDataDrivenPresentationAndFallback() {
        assertEquals("kill", ActionPresentationRegistry.forAbility("imp_kill"));
        assertEquals("kill", ActionPresentationRegistry.forAbility("shabaloth_kill"));
        assertEquals("protect", ActionPresentationRegistry.forAbility("monk_protect"));
        assertEquals("poison", ActionPresentationRegistry.forAbility("poisoner_poison"));
        assertEquals("generic", ActionPresentationRegistry.forAbility("chef_info"));
    }

    @Test
    void interactiveTargetedCoreAbilitiesHavePresentation() {
        var missing = AbilityRegistry.all().stream()
            .filter(definition -> definition.actionWindow() != ActionWindow.NONE
                || definition.triggerInteraction() == TriggerInteraction.PROMPTED)
            .filter(definition -> definition.targetSpec().kind() != TargetInputKind.NONE
                || definition.targetSpecResolver() != null)
            .filter(definition -> ActionPresentationRegistry.forAbility(definition.id()).equals(ActionPresentationRegistry.GENERIC))
            .map(definition -> definition.id())
            .toList();
        org.junit.jupiter.api.Assertions.assertTrue(missing.isEmpty(), "Missing action presentations: " + missing);
    }
}
