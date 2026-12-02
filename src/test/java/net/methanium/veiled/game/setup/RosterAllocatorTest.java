package net.methanium.veiled.game.setup;

import net.methanium.veiled.game.content.*;

import net.methanium.veiled.game.content.ContentCatalog;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.presets.PresetRegistry;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.development.DevelopmentAbilities;
import net.methanium.veiled.game.development.DevelopmentRoles;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.game.content.role.roster.search.RosterAllocator;
import net.methanium.veiled.game.content.role.roster.search.RosterConfigurationValidator;
import net.methanium.veiled.game.content.role.roster.search.RosterPreflight;
import net.methanium.veiled.game.content.role.roster.search.RosterPlanner;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;

class RosterAllocatorTest {
    @Test void reservationsBindExactOwnersAndEmptyReservationsPreserveSeededAllocation() {
        var configuration = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(new RosterCounts(2, 1, 0, 1),
            Set.of("monk", "soldier", "chef", "empath", "oracle", "saint", "butler", "imp"));
        var ids = players(4);
        var content = ContentCatalog.fromRegistries();
        var rules = net.methanium.veiled.game.content.role.roster.model.RosterSamplingRules.unrestricted();
        for (int seed = 0; seed < 5; seed++) {
            var allocator = new RosterAllocator(content);
            var original = allocator.allocate(ids, configuration, List.of(), rules, new Random(seed));
            assertEquals(original, allocator.allocate(ids, configuration, Map.of(), rules, new Random(seed)));
            var pins = Map.of(ids.getFirst(), "monk");
            var pinned = allocator.allocate(ids, configuration, pins, rules, new Random(seed));
            assertEquals("monk", pinned.assignments().get(ids.getFirst()).id());
            assertTrue(RosterPreflight.validateAssignments(configuration, pinned, content, ids, pins).isEmpty());
        }
    }

    @Test void reservationKeepsExactPotentialManVariantAndRejectsDuplicateFamily() {
        var configuration = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(new RosterCounts(2, 1, 0, 1),
            Set.of("monk", "soldier", "chef", "empath", "oracle", "saint", "butler", "imp",
                "potential_man_villager", "potential_man_burdener", "potential_man_accomplice"));
        var ids = players(4);
        var allocator = new RosterAllocator(ContentCatalog.fromRegistries());
        var rules = net.methanium.veiled.game.content.role.roster.model.RosterSamplingRules.unrestricted();
        var roster = allocator.allocate(ids, configuration, Map.of(ids.getFirst(), "potential_man_burdener"), rules, new Random(7));
        assertEquals("potential_man_burdener", roster.assignments().get(ids.getFirst()).id());
        assertThrows(IllegalArgumentException.class, () -> allocator.allocate(ids, configuration,
            Map.of(ids.getFirst(), "potential_man_burdener", ids.get(1), "potential_man_villager"), rules, new Random(7)));
    }

    @BeforeEach
    void setup() {
        AbilityRegistry.initialize();
        DevelopmentAbilities.initialize();
        RoleRegistry.initialize();
        DevelopmentRoles.initialize();
        PresetRegistry.initialize();
    }

    @Test
    void baronAddsTwoBurdeners() {
        var preset = testConfiguration();
        int count = 8;

        var publicCounts = preset.publicCounts();
        var pool = preset.possibleRoleIds().stream().filter(id -> !id.equals("godfather")
            && !id.equals("test_roster_modifier") && !id.equals("fang_gu") && !id.equals("mummer")).collect(java.util.stream.Collectors.toSet());
        var roster = new RosterAllocator().allocate(
            players(count),
            preset.withPossibleRoleIds(pool),
            List.of(RoleRegistry.get("baron")),
            new Random(3)
        );

        assertEquals(publicCounts.burdeners() + 2, roster.actualCounts().burdeners());
        assertEquals(publicCounts.villagers() - 2, roster.actualCounts().villagers());
    }

    @Test
    void godfatherAddsOneBurdener() {
        var preset = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(new RosterCounts(3, 2, 2, 1),
            RoleRegistry.all().stream().filter(role -> !role.id().equals("baron") && !role.id().equals("fang_gu") && !role.id().equals("mummer"))
                .map(role -> role.id()).collect(java.util.stream.Collectors.toSet()));
        int count = 8;

        var publicCounts = preset.publicCounts();
        var roster = allocateWithoutTestModifiers(preset, count, List.of(RoleRegistry.get("godfather")), 2);

        assertEquals(publicCounts.burdeners() + 1, roster.actualCounts().burdeners());
        assertEquals(publicCounts.villagers() - 1, roster.actualCounts().villagers());
    }

    @Test
    void baronAndGodfatherReconcileTogether() {
        var preset = testConfiguration();
        int count = 8;

        var publicCounts = preset.publicCounts();
        var roster = allocateWithoutTestModifiers(preset, count, List.of(RoleRegistry.get("baron"), RoleRegistry.get("godfather")), 3);

        assertEquals(count, roster.assignments().size());
        assertEquals(publicCounts.burdeners() + 3, roster.actualCounts().burdeners());
        assertEquals(publicCounts.villagers() - 3, roster.actualCounts().villagers());
        assertEquals(
            roster.selectedRoles().size(),
            roster.selectedRoles().stream().map(value -> value.id()).distinct().count()
        );
    }

    @Tag("exhaustive")
    @Test
    void everyPresetSizeAllocatesAcrossSeeds() {
        var content = ContentCatalog.fromRegistries();
        var allocator = new RosterAllocator(content);
        for (var preset : PresetRegistry.all()) {
            for (int count : preset.countsByPlayerCount().keySet()) {
                for (int seed = 0; seed < 100; seed++) {
                    int currentSeed = seed;
                    assertDoesNotThrow(
                        () -> allocator.allocate(
                            players(count), content.resolvePreset(preset, count), List.of(), new Random(currentSeed)
                        ),
                        preset.id() + " " + count + " players seed " + seed
                    );
                }
            }
        }
    }

    @Test
    void allocatorNeverUsesRoleOutsideEffectivePool() {
        var preset = testConfiguration();
        var pool = RoleRegistry.all().stream().map(role -> role.id())
            .filter(id -> !id.equals("monk"))
            .collect(java.util.stream.Collectors.toSet());

        var roster = new RosterAllocator().allocate(players(8), preset.withPossibleRoleIds(pool), List.of(), new Random(1));

        assertFalse(roster.selectedRoles().stream().anyMatch(role -> role.id().equals("monk")));
    }

    @Test
    void preflightChecksSelectedRolesBeforeAssignment() {
        var roster = new net.methanium.veiled.game.content.role.roster.model.RoleRoster(Map.of(),
            List.of(RoleRegistry.get("imp"), RoleRegistry.get("drunk")), new RosterCounts(0, 1, 0, 1));
        var pool = Set.of("imp", "drunk", "washerwoman", "butler");

        assertFalse(RosterPreflight.validate(new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(
            new RosterCounts(2, 1, 0, 1), pool), roster, ContentCatalog.fromRegistries()).isEmpty());
    }

    @Test
    void validatorFindsFeasibleClaimSafeSelectionAcrossSeeds() {
        var preset = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(new RosterCounts(2, 1, 0, 1),
            Set.of("washerwoman", "chef", "monk", "empath", "fortune_teller", "butler", "saint", "recluse", "drunk", "imp"));
        var pool = preset.possibleRoleIds();
        var content = ContentCatalog.fromRegistries();

        assertTrue(new RosterPlanner(content).findAny(preset, 4).isPresent());
        assertTrue(validate(content, preset, 4).valid());
        for (int seed = 0; seed < 50; seed++) {
            var roster = new RosterAllocator(content).allocate(players(4), preset, List.of(), new Random(seed));
            assertTrue(RosterPreflight.validate(preset, roster, content).isEmpty());
        }
    }

    @Test
    void validatorRejectsImpossibleClaimsRegardlessOfRoleCounts() {
        var preset = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(new RosterCounts(2, 1, 0, 1),
            Set.of("washerwoman", "chef", "drunk", "imp"));

        var result = validate(ContentCatalog.fromRegistries(), preset, 4);
        assertFalse(result.valid());
        assertEquals("roster.no_valid_roster", result.issues().getFirst().code());
        assertTrue(result.impossibleRoles().isEmpty());
        assertTrue(result.guaranteedRoles().isEmpty());
    }

    @Test
    void preflightAndPlannerReserveDrunkApparentRoleBeforeInstigatorClaims() {
        var preset = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(new RosterCounts(2, 1, 0, 1),
            Set.of("washerwoman", "chef", "monk", "empath", "drunk", "butler", "imp"));
        var roster = new RoleRoster(Map.of(), List.of(
            RoleRegistry.get("washerwoman"), RoleRegistry.get("chef"),
            RoleRegistry.get("drunk"), RoleRegistry.get("imp")
        ), new RosterCounts(2, 1, 0, 1));

        var content = ContentCatalog.fromRegistries();
        assertFalse(RosterPreflight.validate(preset, roster, content).isEmpty());
        var tooSmall = preset;
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () ->
            new net.methanium.veiled.game.content.role.roster.search.RosterPlanner(content)
                .plan(tooSmall, 4, roster.selectedRoles(), new java.util.Random(0)));
        var enough = new java.util.HashSet<>(preset.possibleRoleIds());
        enough.add("soldier");
        preset = preset.withPossibleRoleIds(enough);
        assertTrue(RosterPreflight.validate(preset, roster, content).isEmpty());
        var plan = new net.methanium.veiled.game.content.role.roster.search.RosterPlanner(content)
            .plan(preset, 4, roster.selectedRoles(), new java.util.Random(0));
        assertEquals(Set.copyOf(roster.selectedRoles()), Set.copyOf(plan.selectedRoles()));
    }

    @Test
    void validatorAndAllocatorRejectImpossibleModifierPool() {
        var preset = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(new RosterCounts(1, 1, 1, 1),
            Set.of("chef", "butler", "baron", "imp"));
        var content = ContentCatalog.fromRegistries();

        assertFalse(validate(content, preset, 4).valid());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
            () -> new RosterAllocator(content).allocate(players(4), preset,
                List.of(), new Random(0)));
    }

    @Test
    void forcedModifierCannotBeSilentlyDiscarded() {
        var preset = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(new RosterCounts(1, 1, 1, 1),
            Set.of("chef", "butler", "saint", "baron", "imp"));

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
            () -> new RosterAllocator().allocate(players(4), preset,
                List.of(RoleRegistry.get("baron")), new Random(0)));
    }

    @Test
    void forcedOrdinaryRoleStillAllowsNecessaryModifier() {
        var preset = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(new RosterCounts(3, 0, 1, 1),
            Set.of("washerwoman", "chef", "monk", "butler", "saint", "recluse", "baron", "imp"));
        var content = ContentCatalog.fromRegistries();
        var roster = new RosterAllocator(content).allocate(players(5), preset,
            List.of(RoleRegistry.get("chef")), new Random(7));

        assertTrue(roster.containsRole("chef"));
        assertTrue(roster.containsRole("baron"));
        assertEquals(new RosterCounts(1, 2, 1, 1), roster.actualCounts());
        assertTrue(RosterPreflight.validate(preset, roster, content).isEmpty());
    }

    @Test
    void forcedOrdinaryRoleCountsTowardInitialSlots() {
        var preset = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(new RosterCounts(2, 0, 0, 1),
            Set.of("chef", "washerwoman", "monk", "empath", "fortune_teller", "imp", "butler", "saint"));
        var roster = new RosterAllocator().allocate(players(3), preset,
            List.of(RoleRegistry.get("chef")), new Random(4));

        assertTrue(roster.containsRole("chef"));
        assertEquals(3, roster.assignments().size());
    }

    @Test
    void rolePossibilityUsesCompleteLegalRosters() {
        var preset = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(new RosterCounts(2, 1, 0, 1),
            Set.of("washerwoman", "chef", "empath", "fortune_teller", "butler", "saint", "recluse", "drunk", "baron", "imp"));
        var pool = preset.possibleRoleIds();
        var planner = new RosterPlanner(ContentCatalog.fromRegistries());

        assertTrue(planner.findIncluding(preset, 4, "butler").isPresent());
        assertFalse(planner.findIncluding(preset, 4, "baron").isPresent());
        assertFalse(planner.findExcluding(preset, 4, "butler").isEmpty());
        assertTrue(planner.findExcluding(preset, 4, "imp").isEmpty());
        assertFalse(planner.findIncluding(preset, 4, "monk").isPresent());
    }

    @Test
    void deterministicSearchAndValidatorDistinguishImpossibleGuaranteedAndOptionalRoles() {
        var preset = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(new RosterCounts(2, 1, 0, 1),
            Set.of("washerwoman", "chef", "empath", "fortune_teller", "butler", "saint", "recluse", "drunk", "baron", "imp"));
        var pool = preset.possibleRoleIds();
        var planner = new RosterPlanner(ContentCatalog.fromRegistries());
        var validator = new RosterConfigurationValidator(ContentCatalog.fromRegistries(), planner);

        var any = planner.findAny(preset, 4).orElseThrow();
        assertEquals(any, planner.findAny(preset, 4).orElseThrow());
        assertFalse(planner.findIncluding(preset, 4, "baron").isPresent());
        assertTrue(planner.findExcluding(preset, 4, "imp").isEmpty());
        assertTrue(planner.findIncluding(preset, 4, "butler").orElseThrow().selectedRoles().stream()
            .anyMatch(role -> role.id().equals("butler")));
        assertFalse(planner.findExcluding(preset, 4, "butler").orElseThrow().selectedRoles().stream()
            .anyMatch(role -> role.id().equals("butler")));

        var result = validator.validate(new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(
            preset.publicCounts(), pool), 4);
        assertFalse(result.valid());
        assertFalse(result.impossibleRoles().isEmpty());
        assertTrue(result.guaranteedRoles().contains("imp"));
        assertEquals(result, validator.validate(new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(
            preset.publicCounts(), pool), 4));
    }

    @Test
    void modifierCanCreateSlotsBeyondPublicCounts() {
        var preset = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(new RosterCounts(3, 0, 1, 1),
            Set.of("chef", "washerwoman", "monk", "butler", "saint", "recluse",
                "baron", "godfather", "imp", "po"));
        var pool = preset.possibleRoleIds();
        var content = ContentCatalog.fromRegistries();

        var validation = validate(content, preset, 5);
        assertFalse(validation.valid());
        var plan = new RosterPlanner(content).findAny(preset, 5).orElseThrow();
        assertEquals(new RosterCounts(1, 2, 1, 1), plan.actualCounts());
        assertTrue(plan.selectedRoles().stream().anyMatch(role -> role.id().equals("baron")));
        assertEquals(5, plan.selectedRoles().size());
    }

    @Test
    void modifierIsLegalWithNoPublicSlotInItsOwnArchetype() {
        var preset = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(new RosterCounts(0, 1, 0, 0),
            Set.of("test_roster_modifier", "butler"));
        var content = ContentCatalog.fromRegistries();
        var planner = new RosterPlanner(content);

        var plan = planner.findAny(preset, 1).orElseThrow();
        assertEquals(new RosterCounts(1, 0, 0, 0), plan.actualCounts());
        assertEquals(List.of(RoleRegistry.get("test_roster_modifier")), plan.selectedRoles());
        assertFalse(validate(content, preset, 1).valid());
        var scenarios = planner.publicScenarios(preset, 1);
        assertTrue(scenarios.stream().anyMatch(scenario ->
            scenario.selectedModifierRoleIds().contains("test_roster_modifier")));
    }

    @Test
    void plannerIsIndependentOfCatalogAndPoolOrderForSameSeed() {
        var content = ContentCatalog.fromRegistries();
        var roles = new java.util.LinkedHashMap<String, net.methanium.veiled.game.content.role.definition.RoleDefinition>();
        content.allRoles().stream().sorted(java.util.Comparator.comparing(
            net.methanium.veiled.game.content.role.definition.RoleDefinition::id).reversed())
            .forEach(role -> roles.put(role.id(), role));
        var reversed = new ContentCatalog(roles, content.abilities(), content.presets());
        var preset = testConfiguration();
        var pool = preset.possibleRoleIds();

        var first = new RosterPlanner(content).plan(preset, 8, List.of(), new Random(19));
        var second = new RosterPlanner(reversed).plan(preset, 8, List.of(), new Random(19));
        assertEquals(first, second);
    }

    @Test
    void preflightRejectsInconsistentRosterAndUnknownPoolRole() {
        var preset = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(new RosterCounts(1, 0, 0, 1),
            Set.of("chef", "imp"));
        var content = ContentCatalog.fromRegistries();
        var invalid = new RoleRoster(Map.of(), List.of(RoleRegistry.get("chef"), RoleRegistry.get("chef")),
            new RosterCounts(1, 0, 0, 1));

        assertFalse(RosterPreflight.validate(preset, invalid, content).isEmpty());
        assertEquals("roster.unknown_role", new RosterConfigurationValidator(content, new RosterPlanner(content))
            .validate(new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(preset.publicCounts(),
                Set.of("chef", "imp", "missing")), 2).issues().getFirst().code());
        assertThrows(IllegalArgumentException.class, () -> new RosterPlanner(content).plan(preset, 2,
            List.of(RoleRegistry.get("baron")), new Random(0)));
    }

    @Test
    void allocatorRejectsDuplicatePlayersBeforeAssignment() {
        var player = UUID.randomUUID();
        var preset = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(new RosterCounts(1, 0, 0, 1),
            Set.of("chef", "imp"));

        assertThrows(IllegalArgumentException.class, () -> new RosterAllocator().allocate(
            List.of(player, player), preset, List.of(), new Random(0)));
    }

    private static RoleRoster allocateWithoutTestModifiers(net.methanium.veiled.game.content.role.roster.model.RosterConfiguration preset,
            int count, List<net.methanium.veiled.game.content.role.definition.RoleDefinition> forced, int seed) {
        return new RosterAllocator().allocate(players(count),
            preset.withPossibleRoleIds(preset.possibleRoleIds().stream().filter(id -> !id.equals("test_roster_modifier") && !id.equals("mummer"))
                .collect(java.util.stream.Collectors.toSet())), forced, new Random(seed));
    }

    private static List<UUID> players(int count) {
        return IntStream.range(0, count)
            .mapToObj(ignored -> UUID.randomUUID())
            .toList();
    }

    private static net.methanium.veiled.game.content.role.roster.model.RosterConfiguration testConfiguration() {
        return new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(new RosterCounts(3, 2, 2, 1),
            RoleRegistry.all().stream().map(role -> role.id()).collect(java.util.stream.Collectors.toSet()));
    }

    private static RosterConfigurationValidator.Result validate(ContentCatalog content,
            net.methanium.veiled.game.content.role.roster.model.RosterConfiguration preset, int count) {
        return new RosterConfigurationValidator(content, new RosterPlanner(content)).validate(
            preset, count);
    }
}
