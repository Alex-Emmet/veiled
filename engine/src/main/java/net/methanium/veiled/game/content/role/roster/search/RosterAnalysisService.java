package net.methanium.veiled.game.content.role.roster.search;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceGauge;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;

/** Deterministic analysis scoped to the planner's immutable content catalog. */
public final class RosterAnalysisService {
    public record Analysis(boolean feasible, Set<String> realizableRoles,
            Set<String> impossibleRoles, Set<String> guaranteedRoles) {
        public Analysis {
            realizableRoles = Set.copyOf(realizableRoles);
            impossibleRoles = Set.copyOf(impossibleRoles);
            guaranteedRoles = Set.copyOf(guaranteedRoles);
        }
    }

    private record Key(RosterConfiguration configuration, int playerCount) {}
    private static final class CachedAnalysis {
        private Analysis roles;
        private List<RosterScenario> scenarios;
    }

    private final RosterPlanner planner;
    private final Map<Key, CachedAnalysis> analyses = new LinkedHashMap<>(16, .75f, true);
    private Key previousKey;

    public RosterAnalysisService(RosterPlanner planner) {
        this.planner = planner;
    }

    public Analysis analyze(RosterConfiguration configuration, int playerCount) {
        var entry = entry(configuration, playerCount);
        if (entry.roles == null) entry.roles = compute(configuration, playerCount);
        return entry.roles;
    }

    public List<RosterScenario> publicScenarios(RosterConfiguration configuration, int playerCount) {
        var entry = entry(configuration, playerCount);
        if (entry.scenarios == null) entry.scenarios = planner.publicScenarios(configuration, playerCount);
        return entry.scenarios;
    }

    private CachedAnalysis entry(RosterConfiguration configuration, int playerCount) {
        var key = new Key(configuration, playerCount);
        if (previousKey != null && !previousKey.equals(key))
            PerformanceRegistry.shared.add(PerformanceCounter.ROSTER_ANALYSIS_INVALIDATIONS, 1);
        previousKey = key;
        var entry = analyses.get(key);
        if (entry != null) {
            PerformanceRegistry.shared.add(PerformanceCounter.ROSTER_ANALYSIS_HITS, 1);
            return entry;
        }
        PerformanceRegistry.shared.add(PerformanceCounter.ROSTER_ANALYSIS_MISSES, 1);
        if (analyses.size() == 32) {
            analyses.remove(analyses.keySet().iterator().next());
            PerformanceRegistry.shared.add(PerformanceCounter.ROSTER_ANALYSIS_EVICTIONS, 1);
        }
        entry = new CachedAnalysis();
        analyses.put(key, entry);
        PerformanceRegistry.shared.gauge(PerformanceGauge.ROSTER_ANALYSIS_CACHE_ENTRIES, analyses.size());
        return entry;
    }

    private Analysis compute(RosterConfiguration configuration, int playerCount) {
        try (var ignored = PerformanceTimer.start(PerformanceStage.ROSTER_PUBLIC_ANALYSIS)) {
            var witness = planner.findAny(configuration, playerCount);
            if (witness.isEmpty()) return new Analysis(false, Set.of(), Set.of(), Set.of());

            Set<String> present = new HashSet<>();
            Set<String> absent = new HashSet<>();
            observe(witness.get(), configuration, present, absent);
            for (String roleId : configuration.possibleRoleIds().stream().sorted().toList()) {
                if (!present.contains(roleId)) {
                    planner.findIncluding(configuration, playerCount, roleId)
                        .ifPresent(plan -> observe(plan, configuration, present, absent));
                }
                if (present.contains(roleId) && !absent.contains(roleId)) {
                    planner.findExcluding(configuration, playerCount, roleId)
                        .ifPresent(plan -> observe(plan, configuration, present, absent));
                }
            }
            Set<String> impossible = new HashSet<>(configuration.possibleRoleIds());
            impossible.removeAll(present);
            Set<String> guaranteed = new HashSet<>(present);
            guaranteed.removeAll(absent);
            return new Analysis(true, present, impossible, guaranteed);
        }
    }

    private static void observe(RosterPlan plan, RosterConfiguration configuration,
            Set<String> present, Set<String> absent) {
        Set<String> selected = new HashSet<>();
        plan.selectedRoles().forEach(role -> selected.add(role.id()));
        present.addAll(selected);
        for (String roleId : configuration.possibleRoleIds()) {
            if (!selected.contains(roleId)) absent.add(roleId);
        }
    }
}
