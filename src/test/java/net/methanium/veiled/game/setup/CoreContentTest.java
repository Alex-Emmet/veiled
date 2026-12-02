package net.methanium.veiled.game.setup;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.win.rules.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.ContentValidator;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.Set;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.presets.PresetRegistry;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming;
import net.methanium.veiled.game.mechanics.ability.policy.TriggerInteraction;
import net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;

class CoreContentTest {
    private static final Map<String, net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode>
        UNRELIABLE_INFORMATION_SAFETY = Map.ofEntries(
            Map.entry("registrar_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("tracker_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("groundskeeper_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("washerwoman_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.STATIC_CONFIGURATION),
            Map.entry("librarian_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.STATIC_CONFIGURATION),
            Map.entry("investigator_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.STATIC_CONFIGURATION),
            Map.entry("chef_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.STATIC_CONFIGURATION),
            Map.entry("grandmother_setup", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.STATIC_CONFIGURATION),
            Map.entry("clockmaker_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.STATIC_CONFIGURATION),
            Map.entry("undertaker_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.STATIC_CONFIGURATION),
            Map.entry("dreamer_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.STATIC_CONFIGURATION),
            Map.entry("ravenkeeper_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.STATIC_CONFIGURATION),
            Map.entry("empath_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("oracle_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("spy_grimoire", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("sage_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("town_crier_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("flowergirl_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("coroner_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("juggler_result", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("juggler_guesses", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("steward_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.STATIC_CONFIGURATION),
            Map.entry("knight_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.STATIC_CONFIGURATION),
            Map.entry("noble_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.STATIC_CONFIGURATION),
            Map.entry("shugenja_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("seamstress_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("chambermaid_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("nightwatchman_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("fortune_teller_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("lookout_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.STATIC_CONFIGURATION),
            Map.entry("provocateur_registration_report", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.STATIC_CONFIGURATION),
            Map.entry("provocateur_copy_report", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("auditor_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("apothecary_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("infiltrator_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("sentinel_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("cartographer_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("potential_man_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY),
            Map.entry("bellkeeper_info", net.methanium.veiled.game.knowledge.information.delivery.InformationSafetyMode.DYNAMIC_AMBIGUITY));
    @Test
    void slayerUsesOpenDayWhileJugglerRemainsFreeDay() {
        AbilityRegistry.initialize();

        assertEquals(ActionWindow.OPEN_DAY, AbilityRegistry.get("slayer_shot").actionWindow());
        assertEquals(ActionWindow.FREE_DAY, AbilityRegistry.get("juggler_guesses").actionWindow());
    }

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
    void everyBuiltinPresetPassesRosterInformationSafetyValidation() {
        ContentCatalog content = net.methanium.veiled.game.fixtures.TestSessionFactory.catalogWithPresets();
        var planner = new net.methanium.veiled.game.content.role.roster.search.RosterPlanner(content);
        var validator = new net.methanium.veiled.game.content.role.roster.search.RosterConfigurationValidator(content, planner);

        for (var preset : content.presets().values()) {
            for (int players : preset.countsByPlayerCount().keySet()) {
                var configuration = content.resolvePreset(preset, players);
                var result = validator.validate(configuration, players);
                assertTrue(result.valid(), preset.id() + " / " + players + ": " + result.issues());
            }
        }
    }

    @Test
    void everyCoreRoleHasStructuredTextKeys() {
        RoleRegistry.initialize();
        for (var role : RoleRegistry.all().stream().filter(role -> !role.id().startsWith("test_")).toList()) {
            assertFalse(role.nameTranslationKey().isBlank(), role.id() + " name");
            assertFalse(role.timingTranslationKey().isBlank(), role.id() + " timing");
            assertFalse(role.abilityTranslationKey().isBlank(), role.id() + " ability");
            assertFalse(role.afterDeathTranslationKey().isBlank(), role.id() + " after death");
        }
    }

    @Test
    void mayorAndMoonchildUseCorrectResolutionRules() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();

        var mayor = RoleRegistry.get("mayor");
        var hold = mayor.winSuppressions().stream()
            .filter(rule -> rule.id().equals("mayor_final_three_hold")).findFirst().orElseThrow();
        assertTrue(hold.suppressedRuleIds().contains(
            net.methanium.veiled.game.mechanics.win.rules.StandardWinRules.BAD_FINAL_THREE_ID));
        assertTrue(hold.suppressedRuleIds().contains("general_deadline"));

        var moonchild = AbilityRegistry.get("moonchild_choice");
        assertEquals(OwnerLifePolicy.ON_DEATH_ONLY, moonchild.ownerLifePolicy());
        assertEquals(ResolutionStep.DEATH_EFFECTS, moonchild.resolutionStep());
        assertEquals(ActionVisibility.PUBLIC, AbilityRegistry.get("moonchild_choice").actionVisibility());
        assertEquals(ActionVisibility.PRIVATE, AbilityRegistry.get("ravenkeeper_info").actionVisibility());
    }

    @Test
    void onlyNormalInstigatorsProvideStandardFinalThreeVictory() {
        RoleRegistry.initialize();

        for (var role : RoleRegistry.all().stream()
                .filter(role -> role.archetype() == net.methanium.veiled.game.content.role.definition.RoleArchetype.INSTIGATOR)
                .filter(role -> !role.id().startsWith("test_")).toList()) {
            assertEquals(!Set.of("general", "hitman").contains(role.id()), role.winRules().stream().anyMatch(rule ->
                rule.id().equals(net.methanium.veiled.game.mechanics.win.rules.StandardWinRules.BAD_FINAL_THREE_ID)), role.id());
        }
        assertEquals(List.of("general_deadline"), RoleRegistry.get("general").winRules().stream()
            .map(net.methanium.veiled.game.mechanics.win.rules.RoleWinRule::id).toList());
    }

    @Test
    void shabalothRevivalIsPostLethalMechanicalEffect() {
        AbilityRegistry.initialize();
        var revival = AbilityRegistry.get("shabaloth_revival");
        assertEquals(ResolutionStep.POST_LETHAL, revival.resolutionStep());
        assertEquals(DeliveryTiming.IMMEDIATE, revival.deliveryTiming());
        assertEquals(net.methanium.veiled.game.mechanics.ability.policy.TargetValidationPolicy.SELECTION_ONLY,
            AbilityRegistry.get("dreamer_info").targetValidationPolicy());
    }

    @Test
    void moonchildChoiceIsDeferredWithPrivatePendingInput() {
        AbilityRegistry.initialize();
        var choice = AbilityRegistry.get("moonchild_choice");
        assertEquals(ChoiceRequirement.REQUIRED, choice.choiceRequirement());
        assertEquals(TriggerInteraction.DEFERRED, choice.triggerInteraction());
        assertEquals(PromptVisibility.PRIVATE, choice.promptVisibility());
        assertSame(net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicies.RANDOM_VALID_PLAYER_OR_SKIP, choice.promptTimeoutPolicy());
        assertSame(net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicies.WAIT_CONNECTED_RANDOM_DISCONNECTED_OR_SKIP_IF_NONE,
            AbilityRegistry.get("ravenkeeper_info").promptTimeoutPolicy());
        assertEquals(net.methanium.veiled.game.mechanics.ability.policy.TargetValidationPolicy.SELECTION_ONLY,
            choice.targetValidationPolicy());
        assertEquals(net.methanium.veiled.game.mechanics.ability.policy.TargetValidationPolicy.SELECTION_ONLY,
            AbilityRegistry.get("ravenkeeper_info").targetValidationPolicy());
        assertEquals(ActionVisibility.PUBLIC, choice.actionVisibility());
    }

    @Test
    void runtimeAbilityIdsDifferBetweenMatches() {
        AbilityRegistry.initialize();
        UUID playerId = UUID.fromString("00000000-0000-0000-0000-000000000010");
        RoleRegistry.initialize();
        var configuration = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(
            new net.methanium.veiled.game.content.role.roster.model.RosterCounts(1, 0, 0, 0), TestSessionFactory.allRoleIds());
        var config = TestSessionFactory.fastConfig().build();
        var map = new net.methanium.veiled.map.model.MapDefinition(1, "test", "test", "minecraft:overworld",
            null, null, List.of(), List.of(new net.methanium.veiled.map.model.position.PositionRegion(0, 0, 0, 0, 0, 1)),
            net.methanium.veiled.config.model.GameConfigs.standard(), 0);
        var roster = new net.methanium.veiled.game.content.role.roster.model.RoleRoster(Map.of(), List.of(),
            new net.methanium.veiled.game.content.role.roster.model.RosterCounts(1, 0, 0, 0));
        var first = TestSessionFactory.create(MatchId.of(UUID.fromString("00000000-0000-0000-0000-000000000001")),
            config, configuration, List.of(playerId), map.matchMap(), roster);
        var second = TestSessionFactory.create(MatchId.of(UUID.fromString("00000000-0000-0000-0000-000000000002")),
            config, configuration, List.of(playerId), map.matchMap(), roster);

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
                == net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy.UNRELIABLE_INFORMATION));
    }

    @Test
    void everyUnreliableInformationAbilityHasSafetyClassification() {
        AbilityRegistry.initialize();
        Set<String> unreliable = AbilityRegistry.all().stream()
            .filter(ability -> ability.dysfunctionPolicy()
                == net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy.UNRELIABLE_INFORMATION)
            .map(net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition::id)
            .collect(java.util.stream.Collectors.toSet());
        assertEquals(unreliable, UNRELIABLE_INFORMATION_SAFETY.keySet());
    }

    @Test
    void jugglerGuessActionRejectsAnEmptyGuessList() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
        GameSession session = TestSessionFactory.create(5);
        var actor = session.players().getFirst();
        PlayerTestAccess.setRole(actor, new net.methanium.veiled.game.content.role.definition.RoleInstance(RoleRegistry.get("juggler")));
        var ability = new net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance(AbilityRegistry.get("juggler_guesses"));
        PlayerTestAccess.addAbility(actor, ability);
        var spec = ability.definition().effectiveTargetSpec(
            new net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext(session, actor, ability));

        assertFalse(net.methanium.veiled.game.mechanics.ability.target.AbilityTargetValidator.valid(session, actor, ability, spec,
            new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.GuessListTarget(List.of())));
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
