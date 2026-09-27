package net.methanium.veiled.game;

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
import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.config.PresetRegistry;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.development.DevelopmentAbilities;
import net.methanium.veiled.game.development.DevelopmentRoles;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.game.role.RosterAllocator;
import net.methanium.veiled.game.role.RosterConfigurationValidator;
import net.methanium.veiled.game.role.RosterPreflight;
import net.methanium.veiled.game.role.RosterPlanner;
import net.methanium.veiled.game.role.RoleRoster;

class RosterAllocatorTest {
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
        ArchetypePreset preset = testPreset();
        int count = 8;

        var publicCounts = preset.countsFor(count);
        var pool = preset.explicitRoleIds().stream().filter(id -> !id.equals("godfather")
            && !id.equals("test_roster_modifier")).collect(java.util.stream.Collectors.toSet());
        var roster = new RosterAllocator().allocate(
            players(count),
            preset,
            pool,
            List.of(RoleRegistry.get("baron")),
            new Random(3)
        );

        assertEquals(publicCounts.burdeners() + 2, roster.actualCounts().burdeners());
        assertEquals(publicCounts.villagers() - 2, roster.actualCounts().villagers());
    }

    @Test
    void godfatherAddsOneBurdener() {
        ArchetypePreset preset = new ArchetypePreset("test", Map.of(
            8, new RosterCounts(3, 2, 2, 1),
            9, new RosterCounts(4, 2, 2, 1)
        ), RoleRegistry.all().stream().filter(role -> !role.id().equals("baron"))
            .map(role -> role.id()).collect(java.util.stream.Collectors.toSet()));
        int count = 8;

        var publicCounts = preset.countsFor(count);
        var roster = new RosterAllocator().allocate(
            players(count),
            preset,
            preset.explicitRoleIds().stream().filter(id -> !id.equals("test_roster_modifier"))
                .collect(java.util.stream.Collectors.toSet()),
            List.of(RoleRegistry.get("godfather")),
            new Random(2)
        );

        assertEquals(publicCounts.burdeners() + 1, roster.actualCounts().burdeners());
        assertEquals(publicCounts.villagers() - 1, roster.actualCounts().villagers());
    }

    @Test
    void baronAndGodfatherReconcileTogether() {
        ArchetypePreset preset = testPreset();
        int count = 8;

        var publicCounts = preset.countsFor(count);
        var roster = new RosterAllocator().allocate(
            players(count),
            preset,
            preset.explicitRoleIds().stream().filter(id -> !id.equals("test_roster_modifier"))
                .collect(java.util.stream.Collectors.toSet()),
            List.of(RoleRegistry.get("baron"), RoleRegistry.get("godfather")),
            new Random(3)
        );

        assertEquals(count, roster.assignments().size());
        assertEquals(publicCounts.burdeners() + 3, roster.actualCounts().burdeners());
        assertEquals(publicCounts.villagers() - 3, roster.actualCounts().villagers());
        assertEquals(
            roster.selectedRoles().size(),
            roster.selectedRoles().stream().map(value -> value.id()).distinct().count()
        );
    }

    @Test
    void everyPresetSizeAllocatesAcrossSeeds() {
        var content = ContentCatalog.fromRegistries();
        for (var preset : PresetRegistry.all()) {
            for (int count : preset.countsByPlayerCount().keySet()) {
                for (int seed = 0; seed < 100; seed++) {
                    int currentSeed = seed;
                    assertDoesNotThrow(
                        () -> new RosterAllocator().allocate(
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
        ArchetypePreset preset = testPreset();
        var pool = RoleRegistry.all().stream().map(role -> role.id())
            .filter(id -> !id.equals("monk"))
            .collect(java.util.stream.Collectors.toSet());

        var roster = new RosterAllocator().allocate(players(8), preset, pool, List.of(), new Random(1));

        assertFalse(roster.selectedRoles().stream().anyMatch(role -> role.id().equals("monk")));
    }

    @Test
    void preflightChecksSelectedRolesBeforeAssignment() {
        var roster = new net.methanium.veiled.game.role.RoleRoster(Map.of(),
            List.of(RoleRegistry.get("imp"), RoleRegistry.get("drunk")), new RosterCounts(0, 1, 0, 1));
        var pool = Set.of("imp", "drunk", "washerwoman", "butler");

        assertFalse(RosterPreflight.validate(new net.methanium.veiled.game.role.RosterConfiguration(
            new RosterCounts(2, 1, 0, 1), pool), roster, ContentCatalog.fromRegistries()).isEmpty());
    }

    @Test
    void validatorFindsFeasibleClaimSafeSelectionAcrossSeeds() {
        var preset = new ArchetypePreset("claims", Map.of(4, new RosterCounts(2, 1, 0, 1)),
            Set.of("washerwoman", "chef", "butler", "saint", "recluse", "drunk", "imp"));
        var pool = preset.explicitRoleIds();
        var content = ContentCatalog.fromRegistries();

        assertTrue(new RosterPlanner(content).findAny(preset, 4, pool).isPresent());
        assertFalse(validate(content, preset, 4, pool).valid());
        for (int seed = 0; seed < 50; seed++) {
            var roster = new RosterAllocator(content).allocate(players(4), preset, pool, List.of(), new Random(seed));
            assertTrue(RosterPreflight.validate(preset, roster, pool, content).isEmpty());
        }
    }

    @Test
    void validatorRejectsImpossibleClaimsRegardlessOfRoleCounts() {
        var preset = new ArchetypePreset("claims", Map.of(4, new RosterCounts(2, 1, 0, 1)),
            Set.of("washerwoman", "chef", "drunk", "imp"));

        var result = validate(ContentCatalog.fromRegistries(), preset, 4, preset.explicitRoleIds());
        assertFalse(result.valid());
        assertEquals("roster.no_valid_roster", result.issues().getFirst().code());
        assertTrue(result.impossibleRoles().isEmpty());
        assertTrue(result.guaranteedRoles().isEmpty());
    }

    @Test
    void drunkApparentRoleMayOverlapInstigatorClaim() {
        var preset = new ArchetypePreset("claim-overlap", Map.of(4, new RosterCounts(2, 1, 0, 1)),
            Set.of("washerwoman", "chef", "monk", "drunk", "butler", "imp"));
        var roster = new RoleRoster(Map.of(), List.of(
            RoleRegistry.get("washerwoman"), RoleRegistry.get("chef"),
            RoleRegistry.get("drunk"), RoleRegistry.get("imp")
        ), new RosterCounts(2, 1, 0, 1));

        assertTrue(RosterPreflight.validate(preset, roster, preset.explicitRoleIds(),
            ContentCatalog.fromRegistries()).isEmpty());
    }

    @Test
    void validatorAndAllocatorRejectImpossibleModifierPool() {
        var preset = new ArchetypePreset("modifier", Map.of(4, new RosterCounts(1, 1, 1, 1)),
            Set.of("chef", "butler", "baron", "imp"));
        var content = ContentCatalog.fromRegistries();

        assertFalse(validate(content, preset, 4, preset.explicitRoleIds()).valid());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
            () -> new RosterAllocator(content).allocate(players(4), preset, preset.explicitRoleIds(),
                List.of(), new Random(0)));
    }

    @Test
    void forcedModifierCannotBeSilentlyDiscarded() {
        var preset = new ArchetypePreset("modifier", Map.of(4, new RosterCounts(1, 1, 1, 1)),
            Set.of("chef", "butler", "saint", "baron", "imp"));

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
            () -> new RosterAllocator().allocate(players(4), preset, preset.explicitRoleIds(),
                List.of(RoleRegistry.get("baron")), new Random(0)));
    }

    @Test
    void forcedOrdinaryRoleStillAllowsNecessaryModifier() {
        var preset = new ArchetypePreset("forced", Map.of(5, new RosterCounts(3, 0, 1, 1)),
            Set.of("washerwoman", "chef", "monk", "butler", "saint", "recluse", "baron", "imp"));
        var content = ContentCatalog.fromRegistries();
        var roster = new RosterAllocator(content).allocate(players(5), preset, preset.explicitRoleIds(),
            List.of(RoleRegistry.get("chef")), new Random(7));

        assertTrue(roster.containsRole("chef"));
        assertTrue(roster.containsRole("baron"));
        assertEquals(new RosterCounts(1, 2, 1, 1), roster.actualCounts());
        assertTrue(RosterPreflight.validate(preset, roster, preset.explicitRoleIds(), content).isEmpty());
    }

    @Test
    void forcedOrdinaryRoleCountsTowardInitialSlots() {
        var preset = new ArchetypePreset("forced", Map.of(3, new RosterCounts(2, 0, 0, 1)),
            Set.of("chef", "washerwoman", "imp", "butler", "saint"));
        var roster = new RosterAllocator().allocate(players(3), preset, preset.explicitRoleIds(),
            List.of(RoleRegistry.get("chef")), new Random(4));

        assertTrue(roster.containsRole("chef"));
        assertEquals(3, roster.assignments().size());
    }

    @Test
    void rolePossibilityUsesCompleteLegalRosters() {
        var preset = new ArchetypePreset("claims", Map.of(4, new RosterCounts(2, 1, 0, 1)),
            Set.of("washerwoman", "chef", "butler", "saint", "recluse", "drunk", "baron", "imp"));
        var pool = preset.explicitRoleIds();
        var planner = new RosterPlanner(ContentCatalog.fromRegistries());

        assertTrue(planner.roleCanBePresent(preset, 4, pool, "butler"));
        assertFalse(planner.roleCanBePresent(preset, 4, pool, "baron"));
        assertFalse(planner.roleIsGuaranteed(preset, 4, pool, "butler"));
        assertTrue(planner.roleIsGuaranteed(preset, 4, pool, "imp"));
        assertFalse(planner.roleCanBePresent(preset, 4, pool, "monk"));
    }

    @Test
    void deterministicSearchAndValidatorDistinguishImpossibleGuaranteedAndOptionalRoles() {
        var preset = new ArchetypePreset("claims", Map.of(4, new RosterCounts(2, 1, 0, 1)),
            Set.of("washerwoman", "chef", "butler", "saint", "recluse", "drunk", "baron", "imp"));
        var pool = preset.explicitRoleIds();
        var planner = new RosterPlanner(ContentCatalog.fromRegistries());
        var validator = new RosterConfigurationValidator(ContentCatalog.fromRegistries(), planner);

        var any = planner.findAny(preset, 4, pool).orElseThrow();
        assertEquals(any, planner.findAny(preset, 4, Set.copyOf(pool)).orElseThrow());
        assertTrue(planner.findIncluding(preset, 4, pool, "baron").isEmpty());
        assertTrue(planner.findExcluding(preset, 4, pool, "imp").isEmpty());
        assertTrue(planner.findIncluding(preset, 4, pool, "butler").orElseThrow().selectedRoles().stream()
            .anyMatch(role -> role.id().equals("butler")));
        assertFalse(planner.findExcluding(preset, 4, pool, "butler").orElseThrow().selectedRoles().stream()
            .anyMatch(role -> role.id().equals("butler")));

        var result = validator.validate(new net.methanium.veiled.game.role.RosterConfiguration(
            preset.countsFor(4), pool), 4);
        assertFalse(result.valid());
        assertEquals(Set.of("baron", "drunk"), result.impossibleRoles());
        assertEquals(Set.of("chef", "imp", "washerwoman"), result.guaranteedRoles());
        assertEquals(result, validator.validate(new net.methanium.veiled.game.role.RosterConfiguration(
            preset.countsFor(4), pool), 4));
    }

    @Test
    void modifierCanCreateSlotsBeyondPublicCounts() {
        var preset = new ArchetypePreset("modifiers", Map.of(5, new RosterCounts(3, 0, 1, 1)),
            Set.of("chef", "washerwoman", "monk", "butler", "saint", "recluse",
                "baron", "godfather", "imp", "po"));
        var pool = preset.explicitRoleIds();
        var content = ContentCatalog.fromRegistries();

        var validation = validate(content, preset, 5, pool);
        assertTrue(validation.valid(), validation.issues().toString());
        var plan = new RosterPlanner(content).findAny(preset, 5, pool).orElseThrow();
        assertEquals(new RosterCounts(1, 2, 1, 1), plan.actualCounts());
        assertTrue(plan.selectedRoles().stream().anyMatch(role -> role.id().equals("baron")));
        assertEquals(5, plan.selectedRoles().size());
    }

    @Test
    void modifierIsLegalWithNoPublicSlotInItsOwnArchetype() {
        var preset = new ArchetypePreset("modifier", Map.of(1, new RosterCounts(0, 1, 0, 0)),
            Set.of("test_roster_modifier", "butler"));
        var content = ContentCatalog.fromRegistries();
        var planner = new RosterPlanner(content);

        var plan = planner.findAny(preset, 1, preset.explicitRoleIds()).orElseThrow();
        assertEquals(new RosterCounts(1, 0, 0, 0), plan.actualCounts());
        assertEquals(List.of(RoleRegistry.get("test_roster_modifier")), plan.selectedRoles());
        assertFalse(validate(content, preset, 1, preset.explicitRoleIds()).valid());
        var scenarios = planner.publicScenarios(preset, 1, preset.explicitRoleIds());
        assertTrue(scenarios.stream().anyMatch(scenario ->
            scenario.selectedModifierRoleIds().contains("test_roster_modifier")));
    }

    @Test
    void plannerIsIndependentOfCatalogAndPoolOrderForSameSeed() {
        var content = ContentCatalog.fromRegistries();
        var roles = new java.util.LinkedHashMap<String, net.methanium.veiled.game.role.RoleDefinition>();
        content.allRoles().stream().sorted(java.util.Comparator.comparing(
            net.methanium.veiled.game.role.RoleDefinition::id).reversed())
            .forEach(role -> roles.put(role.id(), role));
        var reversed = new ContentCatalog(roles, content.abilities(), content.presets());
        var preset = testPreset();
        var pool = preset.explicitRoleIds();

        var first = new RosterPlanner(content).plan(preset, 8, pool, List.of(), new Random(19));
        var second = new RosterPlanner(reversed).plan(preset, 8, pool, List.of(), new Random(19));
        assertEquals(first, second);
    }

    @Test
    void preflightRejectsInconsistentRosterAndUnknownPoolRole() {
        var preset = new ArchetypePreset("counts", Map.of(2, new RosterCounts(1, 0, 0, 1)),
            Set.of("chef", "imp"));
        var content = ContentCatalog.fromRegistries();
        var invalid = new RoleRoster(Map.of(), List.of(RoleRegistry.get("chef"), RoleRegistry.get("chef")),
            new RosterCounts(1, 0, 0, 1));

        assertFalse(RosterPreflight.validate(preset, invalid, preset.explicitRoleIds(), content).isEmpty());
        assertEquals("roster.unknown_role", validate(content, preset, 2,
            Set.of("chef", "imp", "missing")).issues().getFirst().code());
        assertThrows(IllegalArgumentException.class, () -> new RosterPlanner(content).plan(preset, 2,
            preset.explicitRoleIds(), List.of(RoleRegistry.get("baron")), new Random(0)));
    }

    @Test
    void allocatorRejectsDuplicatePlayersBeforeAssignment() {
        var player = UUID.randomUUID();
        var preset = new ArchetypePreset("players", Map.of(2, new RosterCounts(1, 0, 0, 1)),
            Set.of("chef", "imp"));

        assertThrows(IllegalArgumentException.class, () -> new RosterAllocator().allocate(
            List.of(player, player), preset, List.of(), new Random(0)));
    }

    private static List<UUID> players(int count) {
        return IntStream.range(0, count)
            .mapToObj(ignored -> UUID.randomUUID())
            .toList();
    }

    private static ArchetypePreset testPreset() {
        return new ArchetypePreset("test", Map.of(
            8, new RosterCounts(3, 2, 2, 1),
            9, new RosterCounts(4, 2, 2, 1)
        ), RoleRegistry.all().stream().map(role -> role.id()).collect(java.util.stream.Collectors.toSet()));
    }

    private static RosterConfigurationValidator.Result validate(ContentCatalog content, ArchetypePreset preset,
            int count, Set<String> roleIds) {
        return new RosterConfigurationValidator(content, new RosterPlanner(content)).validate(
            new net.methanium.veiled.game.role.RosterConfiguration(preset.countsFor(count), roleIds), count);
    }
}
