package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.Set;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.PresetRegistry;

import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.ability.ActionVisibility;
import net.methanium.veiled.game.ability.OwnerLifePolicy;
import net.methanium.veiled.game.ability.ChoiceRequirement;
import net.methanium.veiled.game.ability.DeliveryTiming;
import net.methanium.veiled.game.ability.TriggerInteraction;
import net.methanium.veiled.game.ability.PromptVisibility;
import net.methanium.veiled.game.ability.ResolutionStep;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RosterCounts;

class CoreContentTest {
    @Test
    void plannedContentRegistersAndValidates() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
        PresetRegistry.initialize();
        ContentValidator.validate();

        assertNotNull(RoleRegistry.get("ravenkeeper"));
        assertNotNull(RoleRegistry.get("greater_imp"));
        assertTrue(AbilityRegistry.all().stream().anyMatch(value -> value.id().equals("shabaloth_kill")));
    }

    @Test
    void everyCoreRoleHasStructuredTextKeys() {
        RoleRegistry.initialize();
        for (var role : RoleRegistry.all()) {
            assertTrue(!role.nameTranslationKey().isBlank());
            assertTrue(!role.timingTranslationKey().isBlank());
            assertTrue(!role.abilityTranslationKey().isBlank());
            assertTrue(!role.afterDeathTranslationKey().isBlank());
        }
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
    void shabalothRevivalIsPostLethalMechanicalEffect() {
        AbilityRegistry.initialize();
        var revival = AbilityRegistry.get("shabaloth_revival");
        assertEquals(ResolutionStep.POST_LETHAL, revival.resolutionStep());
        assertEquals(DeliveryTiming.IMMEDIATE, revival.deliveryTiming());
        assertEquals(net.methanium.veiled.game.ability.TargetValidationPolicy.SELECTION_ONLY,
            AbilityRegistry.get("dreamer_info").targetValidationPolicy());
    }

    @Test
    void moonchildChoiceIsRequiredAndPublic() {
        AbilityRegistry.initialize();
        var choice = AbilityRegistry.get("moonchild_choice");
        assertEquals(ChoiceRequirement.REQUIRED, choice.choiceRequirement());
        assertEquals(TriggerInteraction.PROMPTED, choice.triggerInteraction());
        assertEquals(PromptVisibility.PUBLIC, choice.promptVisibility());
        assertSame(net.methanium.veiled.game.prompt.PromptTimeoutPolicies.WAIT_CONNECTED_RANDOM_DISCONNECTED_OR_SKIP_IF_NONE, choice.promptTimeoutPolicy());
        assertSame(net.methanium.veiled.game.prompt.PromptTimeoutPolicies.WAIT_CONNECTED_RANDOM_DISCONNECTED_OR_SKIP_IF_NONE,
            AbilityRegistry.get("ravenkeeper_info").promptTimeoutPolicy());
        assertEquals(net.methanium.veiled.game.ability.TargetValidationPolicy.SELECTION_ONLY,
            choice.targetValidationPolicy());
        assertEquals(net.methanium.veiled.game.ability.TargetValidationPolicy.SELECTION_ONLY,
            AbilityRegistry.get("ravenkeeper_info").targetValidationPolicy());
        assertEquals(ActionVisibility.PUBLIC, choice.actionVisibility());
    }

    @Test
    void runtimeAbilityIdsDifferBetweenMatches() {
        AbilityRegistry.initialize();
        UUID playerId = UUID.fromString("00000000-0000-0000-0000-000000000010");
        var preset = new net.methanium.veiled.config.ArchetypePreset("test",
            Map.of(1, new net.methanium.veiled.game.role.RosterCounts(1, 0, 0, 0)), Set.of());
        var config = new net.methanium.veiled.config.GameConfig(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            1.0, 1, 1, 1, 1, 1, 1, 1, 1);
        var map = new net.methanium.veiled.map.MapDefinition(1, "test", "test", "minecraft:overworld",
            null, null, List.of(), List.of(new net.methanium.veiled.map.PositionRegion(0, 0, 0, 0, 0, 1)),
            net.methanium.veiled.config.GameConfigs.standard(), 0);
        var roster = new net.methanium.veiled.game.role.RoleRoster(Map.of(), List.of(),
            new net.methanium.veiled.game.role.RosterCounts(1, 0, 0, 0));
        var first = TestSessionFactory.create(MatchId.of(UUID.fromString("00000000-0000-0000-0000-000000000001")),
            config, preset, List.of(playerId), map, roster);
        var second = TestSessionFactory.create(MatchId.of(UUID.fromString("00000000-0000-0000-0000-000000000002")),
            config, preset, List.of(playerId), map, roster);

        assertNotEquals(first.newAbilityInstance(first.players().getFirst(), AbilityRegistry.get("chef_info")).instanceId(),
            second.newAbilityInstance(second.players().getFirst(), AbilityRegistry.get("chef_info")).instanceId());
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
    void coreRosterModifiersAreOrderIndependent() {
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
