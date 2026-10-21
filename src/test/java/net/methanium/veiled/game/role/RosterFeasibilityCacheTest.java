package net.methanium.veiled.game.role;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Set;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.ContentCatalog;

class RosterFeasibilityCacheTest {
    @Test
    void repeatValidationAndScenariosReuseSearchAndKeepModifierIdentity() {
        net.methanium.veiled.game.core.CoreContent.initialize();
        var content = ContentCatalog.fromRegistries();
        var planner = new RosterPlanner(content);
        var configuration = new RosterConfiguration(new RosterCounts(3, 0, 1, 1),
            Set.of("monk", "chef", "soldier", "slayer", "steward", "empath", "washerwoman", "librarian", "baron", "poisoner", "imp", "saint", "butler"));
        var validator = new RosterConfigurationValidator(content, planner);
        var result = validator.validate(configuration, 5);
        var scenarios = planner.publicScenarios(configuration, 5);
        var before = planner.diagnostics();
        assertFalse(scenarios.isEmpty());
        assertEquals(result, validator.validate(configuration, 5));
        assertEquals(scenarios, planner.publicScenarios(configuration, 5));
        assertEquals(before.fillCalls(), planner.diagnostics().fillCalls());
        assertEquals(before.searchNodes(), planner.diagnostics().searchNodes());
        assertTrue(planner.diagnostics().cacheHits() > before.cacheHits());
        System.out.println("Cold feasibility: " + before + "; repeated: " + planner.diagnostics());
        var other = new RosterConfiguration(new RosterCounts(0, 0, 0, 5), Set.of("imp"));
        assertTrue(planner.findAny(other, 5).isEmpty());
        assertEquals(scenarios, planner.publicScenarios(configuration, 5));
    }

    @Test
    void optimizedScenariosAndValidationEqualExhaustiveRosterEnumeration() {
        net.methanium.veiled.game.core.CoreContent.initialize();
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
