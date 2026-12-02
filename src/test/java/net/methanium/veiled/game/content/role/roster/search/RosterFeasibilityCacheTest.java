package net.methanium.veiled.game.content.role.roster.search;

import net.methanium.veiled.game.content.*;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import static org.junit.jupiter.api.Assertions.*;
import java.util.Set;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.content.ContentCatalog;

class RosterFeasibilityCacheTest {
    @Test
    void excludedRolesRemainAvailableForDrunkAndInstigatorClaims() {
        net.methanium.veiled.game.content.core.CoreContent.initialize();
        var content = ContentCatalog.fromRegistries();
        var planner = new RosterPlanner(content);
        var required = Set.of("monk", "chef", "drunk", "imp");
        var excluded = Set.of("soldier", "slayer", "steward", "empath", "washerwoman");
        var pool = new java.util.HashSet<>(required);
        pool.addAll(excluded);
        var counts = new RosterCounts(2, 1, 0, 1);
        var configuration = new RosterConfiguration(counts, pool);
        var plan = planner.findConstrained(configuration, 4, required, excluded).orElseThrow();
        assertEquals(required, plan.selectedRoles().stream().map(RoleDefinition::id).collect(java.util.stream.Collectors.toSet()));
        assertTrue(RosterPreflight.validate(configuration, new RoleRoster(java.util.Map.of(), plan.selectedRoles(), plan.actualCounts()), content).isEmpty());
        assertTrue(planner.findConstrained(new RosterConfiguration(counts, required), 4, required, Set.of()).isEmpty());
        assertTrue(planner.findConstrained(configuration, 4, required, Set.of("drunk")).isEmpty());
    }

    @Test
    void repeatValidationAndScenariosReuseSearchAndKeepModifierIdentity() {
        net.methanium.veiled.game.content.core.CoreContent.initialize();
        var content = ContentCatalog.fromRegistries();
        var planner = new RosterPlanner(content);
        var configuration = new RosterConfiguration(new RosterCounts(3, 0, 1, 1),
            Set.of("monk", "chef", "soldier", "slayer", "steward", "empath", "washerwoman", "librarian", "baron", "poisoner", "imp", "saint", "butler"));
        var baseline = new RosterPlanner(content);
        assertTrue(baseline.findAny(configuration, 5).isPresent());
        for (String roleId : configuration.possibleRoleIds().stream().sorted().toList()) {
            if (baseline.findIncluding(configuration, 5, roleId).isPresent()) {
                baseline.findExcluding(configuration, 5, roleId);
            }
        }
        baseline.publicScenarios(configuration, 5);
        var analysis = new RosterAnalysisService(planner);
        var validator = new RosterConfigurationValidator(content, analysis);
        var result = validator.validate(configuration, 5);
        var scenarios = analysis.publicScenarios(configuration, 5);
        var before = planner.diagnostics();
        assertFalse(scenarios.isEmpty());
        assertEquals(result, validator.validate(configuration, 5));
        assertEquals(scenarios, planner.publicScenarios(configuration, 5));
        var book = net.methanium.veiled.network.projection.reference.BookReferenceProjector.project(0, content, configuration,
            java.util.List.of(), java.util.List.of(), analysis);
        assertEquals(result.guaranteedRoles(), Set.copyOf(book.guaranteedRoleIds()));
        assertEquals(before, planner.diagnostics());
        assertTrue(before.queries() < baseline.diagnostics().queries());
        System.out.println("Baseline: " + baseline.diagnostics() + "; cold analysis: " + before
            + "; repeated: " + planner.diagnostics());
        var other = new RosterConfiguration(new RosterCounts(0, 0, 0, 5), Set.of("imp"));
        assertTrue(planner.findAny(other, 5).isEmpty());
        var changedScope = planner.diagnostics();
        assertEquals(result, validator.validate(configuration, 5));
        assertSame(scenarios, analysis.publicScenarios(configuration, 5));
        assertEquals(changedScope, planner.diagnostics());
        assertEquals(scenarios, planner.publicScenarios(configuration, 5));
    }

    @Test
    void optimizedScenariosAndValidationEqualExhaustiveRosterEnumeration() {
        net.methanium.veiled.game.content.core.CoreContent.initialize();
        var content = ContentCatalog.fromRegistries();
        var pool = Set.of("monk", "chef", "soldier", "slayer", "steward", "empath", "washerwoman", "librarian",
            "baron", "poisoner", "imp", "saint", "butler");
        var candidates = pool.stream().sorted().map(content::role).toList();
        record ScenarioKey(RosterCounts counts, Set<String> modifiers) {}
        for (var counts : java.util.List.of(new RosterCounts(3, 0, 1, 1), new RosterCounts(1, 2, 1, 1), new RosterCounts(0, 0, 4, 1))) {
            var configuration = new RosterConfiguration(counts, pool);
            var scenarios = new java.util.HashMap<ScenarioKey, Set<String>>();
            Set<String> possible = new java.util.HashSet<>();
            Set<String> guaranteed = new java.util.HashSet<>(pool);
            var legalRosters = new java.util.ArrayList<Set<String>>();
            int legal = 0;
            for (int mask = 0; mask < 1 << candidates.size(); mask++) {
                if (Integer.bitCount(mask) != 5) continue;
                var selected = new java.util.ArrayList<RoleDefinition>();
                RosterCounts actual = counts;
                for (int index = 0; index < candidates.size(); index++) {
                    if ((mask & 1 << index) == 0) continue;
                    var role = candidates.get(index);
                    selected.add(role);
                    if (role.rosterModifier().changesRoster()) actual = role.rosterModifier().modify(actual);
                }
                if (!RosterPreflight.validate(configuration, new RoleRoster(java.util.Map.of(), selected, actual), content).isEmpty()) continue;
                legal++;
                var ids = selected.stream().map(RoleDefinition::id).collect(java.util.stream.Collectors.toSet());
                legalRosters.add(ids);
                var modifiers = selected.stream().filter(role -> role.rosterModifier().changesRoster()).map(RoleDefinition::id)
                    .collect(java.util.stream.Collectors.toSet());
                scenarios.computeIfAbsent(new ScenarioKey(actual, modifiers), ignored -> new java.util.HashSet<>()).addAll(ids);
                possible.addAll(ids);
                guaranteed.retainAll(ids);
            }
            var planner = new RosterPlanner(content);
            var expected = scenarios.entrySet().stream().map(entry -> new RosterScenario(entry.getKey().counts(),
                entry.getKey().modifiers(), entry.getValue())).collect(java.util.stream.Collectors.toSet());
            assertEquals(expected, Set.copyOf(planner.publicScenarios(configuration, 5)), counts.toString());
            var random = new java.util.Random(1741);
            for (int query = 0; query < 100; query++) {
                Set<String> required = new java.util.HashSet<>();
                Set<String> excluded = new java.util.HashSet<>();
                for (var role : candidates) {
                    int choice = random.nextInt(6);
                    if (choice == 0) required.add(role.id());
                    if (choice == 1) excluded.add(role.id());
                }
                boolean feasible = legalRosters.stream().anyMatch(ids -> ids.containsAll(required)
                    && java.util.Collections.disjoint(ids, excluded));
                assertEquals(feasible, planner.findConstrained(configuration, 5, required, excluded).isPresent(),
                    counts + " required=" + required + " excluded=" + excluded);
            }
            var result = new RosterConfigurationValidator(content, planner).validate(configuration, 5);
            if (legal == 0) {
                assertTrue(planner.findAny(configuration, 5).isEmpty());
                assertFalse(result.valid());
            } else {
                var impossible = new java.util.HashSet<>(pool);
                impossible.removeAll(possible);
                assertEquals(impossible, result.impossibleRoles());
                assertEquals(guaranteed, result.guaranteedRoles());
                for (int seed = 0; seed < 20; seed++) {
                    var plan = planner.plan(configuration, 5, java.util.List.of(), new java.util.Random(seed));
                    assertTrue(RosterPreflight.validate(configuration, new RoleRoster(java.util.Map.of(), plan.selectedRoles(),
                        plan.actualCounts()), content).isEmpty());
                }
            }
        }
    }
}
