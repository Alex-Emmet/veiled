package net.methanium.veiled.game.knowledge.presentation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.content.core.CoreContent;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.game.mechanics.ability.policy.TriggerInteraction;

final class ActionPresentationRegistryTest {
    @BeforeAll
    static void initialize() {
        CoreContent.initialize();
    }

    @Test
    void coreActionsHaveDataDrivenPresentationAndFallback() {
        assertEquals("kill", ActionPresentationRegistry.presentationIdForAbility("imp_kill"));
        assertEquals("kill", ActionPresentationRegistry.presentationIdForAbility("shabaloth_kill"));
        assertEquals("protect", ActionPresentationRegistry.presentationIdForAbility("monk_protect"));
        assertEquals("poison", ActionPresentationRegistry.presentationIdForAbility("poisoner_poison"));
        assertEquals("generic", ActionPresentationRegistry.presentationIdForAbility("chef_info"));
    }

    @Test
    void interactiveTargetedCoreAbilitiesHavePresentation() {
        var missing = AbilityRegistry.all().stream()
            .filter(definition -> definition.actionWindow() != ActionWindow.NONE
                || definition.triggerInteraction() == TriggerInteraction.PROMPTED)
            .filter(definition -> definition.targetSpec().kind() != TargetInputKind.NONE
                || definition.targetSpecResolver() != null)
            .filter(definition -> ActionPresentationRegistry.presentationIdForAbility(definition.id()).equals(ActionPresentationRegistry.GENERIC))
            .map(definition -> definition.id())
            .toList();
        org.junit.jupiter.api.Assertions.assertTrue(missing.isEmpty(), "Missing action presentations: " + missing);
    }

    @Test
    void specialTargetPresentationsAreStable() {
        assertEquals(ActionPresentationRegistry.NOMINATION_CANDIDATE,
            ActionPresentationRegistry.presentationIdForAbility("advocate_choose"));
        assertEquals(ActionPresentationRegistry.NOMINATION_CANDIDATE,
            ActionPresentationRegistry.presentationIdForAbility("agitator_choose"));
        assertEquals(ActionPresentationRegistry.PICK_MASTER,
            ActionPresentationRegistry.presentationIdForAbility("butler_pick_master"));
        assertEquals(ActionPresentationRegistry.MOONCHILD_CHOICE,
            ActionPresentationRegistry.presentationIdForAbility("moonchild_choice"));
    }
}
