package net.methanium.veiled.game.content.role.roster.search;

import net.methanium.veiled.game.content.*;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;

import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceGauge;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;

/** Finds a complete, claim-safe roster before players are assigned roles. */
public final class RosterPlanner {
    private record ScenarioKey(RosterCounts counts, Set<String> modifiers) {}

    private final ContentCatalog content;
    private record QueryKey(Set<String> selectedIds, String required, Set<String> excluded, boolean exactModifiers) {
        private QueryKey {
            selectedIds = Set.copyOf(selectedIds);
            excluded = Set.copyOf(excluded);
        }
    }
    private RosterConfiguration cachedConfiguration;
    private int cachedPlayerCount;
    private final Map<QueryKey, Optional<RosterPlan>> feasibility = new java.util.HashMap<>();
    private static final RoleArchetype[] ARCHETYPES = RoleArchetype.values();
    private record CompiledRosterProblem(List<RoleDefinition> roles, Map<String, Integer> indexes,
            List<int[]> rolesByArchetype, List<RoleDefinition> modifiers, int goodVillagers) {}
    private CompiledRosterProblem problem;
    private List<RosterScenario> cachedScenarios;
    private long queries;
    private long cacheHits;
    private long fillCalls;
    private long searchNodes;
    private long scenarioNanos;

    public record SearchDiagnostics(long queries, long cacheHits, long fillCalls, long searchNodes, long scenarioNanos) {}
    public SearchDiagnostics diagnostics() { return new SearchDiagnostics(queries, cacheHits, fillCalls, searchNodes, scenarioNanos); }

    private void scope(RosterConfiguration configuration, int playerCount) {
        if (configuration.equals(cachedConfiguration) && playerCount == cachedPlayerCount) return;
        try (var ignored = PerformanceTimer.start(PerformanceStage.ROSTER_COMPILE)) {
            cachedConfiguration = configuration;
            cachedPlayerCount = playerCount;
            feasibility.clear();
            PerformanceRegistry.shared.gauge(PerformanceGauge.ROSTER_FEASIBILITY_CACHE_ENTRIES, 0);
            cachedScenarios = null;
            queries = cacheHits = fillCalls = searchNodes = scenarioNanos = 0;
            var roles = content.allRoles().stream().filter(role -> configuration.possibleRoleIds().contains(role.id()))
                .sorted(Comparator.comparing(RoleDefinition::id)).toList();
            var indexes = new java.util.HashMap<String, Integer>();
            for (int index = 0; index < roles.size(); index++) indexes.put(roles.get(index).id(), index);
            var indexed = new ArrayList<int[]>();
            for (var archetype : ARCHETYPES) {
                indexed.add(java.util.stream.IntStream.range(0, roles.size())
                    .filter(index -> roles.get(index).rosterArchetype() == archetype && !roles.get(index).rosterModifier().changesRoster())
                    .toArray());
            }
            problem = new CompiledRosterProblem(roles, Map.copyOf(indexes), List.copyOf(indexed),
                roles.stream().filter(role -> role.rosterModifier().changesRoster()).toList(),
                (int) roles.stream().filter(role -> role.archetype() == RoleArchetype.VILLAGER && role.team() == Team.GOOD).count());
        }
    }

    private RosterPlan cached(List<RoleDefinition> selected, String required, Set<String> excluded, boolean exact,
            java.util.function.Supplier<RosterPlan> search) {
        queries++;
        PerformanceRegistry.shared.add(PerformanceCounter.ROSTER_QUERIES, 1);
        var key = new QueryKey(selected.stream().map(RoleDefinition::id).collect(java.util.stream.Collectors.toSet()),
            required, excluded, exact);
        var previous = feasibility.get(key);
        if (previous != null) {
            cacheHits++;
            PerformanceRegistry.shared.add(PerformanceCounter.ROSTER_CACHE_HITS, 1);
            return previous.orElse(null);
        }
        var result = search.get();
        feasibility.put(key, Optional.ofNullable(result));
        PerformanceRegistry.shared.gauge(PerformanceGauge.ROSTER_FEASIBILITY_CACHE_ENTRIES, feasibility.size());
        return result;
    }

    public RosterPlanner(ContentCatalog content) {
        this.content = content;
    }

    public RosterPlan plan(RosterConfiguration configuration, int playerCount,
            List<RoleDefinition> forcedRoles, Random random) {
        RosterPlan plan = search(configuration, playerCount, forcedRoles, null, Set.of(), null);
        if (plan == null) throw new IllegalStateException("No valid roster can be produced by the selected role pool.");
        return plan;
    }

    public Optional<RosterPlan> findAny(RosterConfiguration configuration, int playerCount) {
        return Optional.ofNullable(search(configuration, playerCount, List.of(), null, Set.of(), null));
    }

    public Optional<RosterPlan> findWithForcedRoles(RosterConfiguration configuration, int playerCount,
            List<RoleDefinition> forcedRoles) {
        return Optional.ofNullable(search(configuration, playerCount, forcedRoles, null, Set.of(), null));
    }

    public Optional<RosterPlan> findWithForcedRolesExcluding(RosterConfiguration configuration, int playerCount,
            List<RoleDefinition> forcedRoles, String excludedRoleId) {
        return Optional.ofNullable(search(configuration, playerCount, forcedRoles, null, Set.of(excludedRoleId), null));
    }

    public Optional<RosterPlan> findMatching(RosterConfiguration configuration,
            List<java.util.function.Predicate<RoleDefinition>> playerConstraints) {
        return Optional.ofNullable(search(configuration, playerConstraints.size(), List.of(), null, Set.of(), null,
            playerConstraints));
    }

    public MatchingCursor beginMatching(RosterConfiguration configuration,
            List<java.util.function.Predicate<RoleDefinition>> constraints) {
        return new MatchingCursor(configuration, List.copyOf(constraints));
    }

    public final class MatchingCursor {
        private final RosterConfiguration configuration;
        private final int playerCount;
        private final java.util.Deque<java.util.function.Supplier<RosterPlan>> work = new java.util.ArrayDeque<>();
        private RosterPlan match;

        private MatchingCursor(RosterConfiguration configuration, List<java.util.function.Predicate<RoleDefinition>> constraints) {
            this.configuration = configuration;
            this.playerCount = constraints.size();
            var counts = configuration.publicCounts();
            if (counts.total() != playerCount || !content.roles().keySet().containsAll(configuration.possibleRoleIds())) return;
            scope(configuration, playerCount);
            var modifiers = problem.modifiers();
            work.add(() -> chooseModifiers(configuration, playerCount, counts, modifiers, 0, List.of(),
                null, Set.of(), null, constraints, work));
        }

        public boolean step() {
            if (work.isEmpty()) return true;
            scope(configuration, playerCount);
            match = work.removeFirst().get();
            if (match != null) work.clear();
            return work.isEmpty();
        }

        public boolean possible() {
            if (!work.isEmpty()) throw new IllegalStateException("Roster search has work remaining");
            return match != null;
        }
    }

    public Optional<RosterPlan> findIncluding(RosterConfiguration configuration, int playerCount, String roleId) {
        Set<String> rolePool = configuration.possibleRoleIds();
        if (!rolePool.contains(roleId) || !content.roles().containsKey(roleId)) return Optional.empty();
        return Optional.ofNullable(search(configuration, playerCount, List.of(), roleId, Set.of(), null));
    }

    public Optional<RosterPlan> findIncludingExcluding(RosterConfiguration configuration, int playerCount,
            String requiredRoleId, String excludedRoleId) {
        Set<String> rolePool = configuration.possibleRoleIds();
        if (requiredRoleId.equals(excludedRoleId) || !rolePool.contains(requiredRoleId)
                || !content.roles().containsKey(requiredRoleId)) return Optional.empty();
        return Optional.ofNullable(search(configuration, playerCount, List.of(), requiredRoleId, Set.of(excludedRoleId), null));
    }

    public Optional<RosterPlan> findExcluding(RosterConfiguration configuration, int playerCount, String roleId) {
        return Optional.ofNullable(search(configuration, playerCount, List.of(), null, Set.of(roleId), null));
    }

    /** Exclusions affect selection only, never the public pool used for absent claims. */
    public Optional<RosterPlan> findConstrained(RosterConfiguration configuration, int playerCount,
            Set<String> required, Set<String> excluded) {
        if (!configuration.possibleRoleIds().containsAll(required) || !content.roles().keySet().containsAll(required)
                || !Collections.disjoint(required, excluded) || required.size() > playerCount) return Optional.empty();
        return Optional.ofNullable(search(configuration, playerCount,
            required.stream().sorted().map(content::role).toList(), null, Set.copyOf(excluded), null));
    }

    /** Legal public scenarios retain the identities of their selected modifiers. */
    public List<RosterScenario> publicScenarios(RosterConfiguration configuration, int playerCount) {
        scope(configuration, playerCount);
        if (cachedScenarios != null) return cachedScenarios;
        long beforeNodes = searchNodes;
        try (var ignored = PerformanceTimer.start(PerformanceStage.ROSTER_PUBLIC_ANALYSIS)) {
            long start = System.nanoTime();
            Set<String> rolePool = configuration.possibleRoleIds();
            if (configuration.publicCounts().total() != playerCount || !content.roles().keySet().containsAll(rolePool)) {
                cachedScenarios = List.of();
                return cachedScenarios;
            }
            RosterCounts base = configuration.publicCounts();
            List<RoleDefinition> modifiers = problem.modifiers();
            Map<ScenarioKey, RosterScenario> scenarios = new LinkedHashMap<>();
            collectPublicScenarios(configuration, playerCount, rolePool, base, modifiers, 0,
                new ArrayList<>(), scenarios);
            long elapsed = System.nanoTime() - start;
            scenarioNanos += elapsed;
            PerformanceRegistry.shared.recordWall(PerformanceStage.ROSTER_PUBLIC_ANALYSIS, elapsed);
            cachedScenarios = List.copyOf(scenarios.values());
            return cachedScenarios;
        } finally {
            PerformanceRegistry.shared.add(PerformanceCounter.ROSTER_SEARCH_NODES, searchNodes - beforeNodes);
        }
    }

    private void collectPublicScenarios(RosterConfiguration configuration, int playerCount, Set<String> rolePool,
            RosterCounts base, List<RoleDefinition> modifiers, int index,
            List<RoleDefinition> selected, Map<ScenarioKey, RosterScenario> output) {
        if (!canReachCounts(base, modifiers, index, selected)) return;
        if (index == modifiers.size()) {
            addPublicScenarioIfLegal(configuration, playerCount, rolePool, base, selected, output);
            return;
        }
        collectPublicScenarios(configuration, playerCount, rolePool, base, modifiers, index + 1, selected, output);
        selected.add(modifiers.get(index));
        collectPublicScenarios(configuration, playerCount, rolePool, base, modifiers, index + 1, selected, output);
        selected.removeLast();
    }

    private void addPublicScenarioIfLegal(RosterConfiguration configuration, int playerCount, Set<String> rolePool,
            RosterCounts base, List<RoleDefinition> selectedModifiers,
            Map<ScenarioKey, RosterScenario> output) {
        RosterPlan witness = fill(configuration, playerCount, base, selectedModifiers, null, Set.of(), null);
        if (witness == null) return;
        Set<String> canAppear = new LinkedHashSet<>();
        witness.selectedRoles().forEach(role -> canAppear.add(role.id()));
        for (String roleId : rolePool.stream().sorted().toList()) {
            if (canAppear.contains(roleId)) continue;
            RoleDefinition role = content.role(roleId);
            if (role.rosterModifier().changesRoster()) {
                if (selectedModifiers.stream().anyMatch(selected -> selected.id().equals(roleId))) canAppear.add(roleId);
            } else {
                var including = fill(configuration, playerCount, base, selectedModifiers, roleId, Set.of(), null);
                if (including != null) including.selectedRoles().forEach(candidate -> canAppear.add(candidate.id()));
            }
        }
        Set<String> modifierIds = selectedModifiers.stream().map(RoleDefinition::id)
            .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        ScenarioKey key = new ScenarioKey(witness.actualCounts(), Set.copyOf(modifierIds));
        output.put(key, new RosterScenario(witness.actualCounts(), modifierIds, canAppear));
    }

    private RosterPlan search(RosterConfiguration configuration, int playerCount,
            List<RoleDefinition> forcedRoles, String requiredRoleId, Set<String> excludedRoleIds, Random random) {
        return search(configuration, playerCount, forcedRoles, requiredRoleId, excludedRoleIds, random, List.of());
    }

    private RosterPlan search(RosterConfiguration configuration, int playerCount,
            List<RoleDefinition> forcedRoles, String requiredRoleId, Set<String> excludedRoleIds, Random random,
            List<java.util.function.Predicate<RoleDefinition>> playerConstraints) {
        scope(configuration, playerCount);
        long beforeNodes = searchNodes;
        try (var ignored = PerformanceTimer.start(PerformanceStage.ROSTER_FEASIBILITY)) {
            if (forcedRoles.stream().anyMatch(role -> !role.equals(content.roles().get(role.id()))
                    || !configuration.possibleRoleIds().contains(role.id()))
                    || forcedRoles.stream().map(RoleDefinition::id).distinct().count() != forcedRoles.size()) {
                throw new IllegalArgumentException("Invalid forced roles");
            }
            if (random == null && playerConstraints.isEmpty()) {
                return cached(forcedRoles, requiredRoleId, excludedRoleIds, false, () -> searchUncached(configuration,
                    playerCount, forcedRoles, requiredRoleId, excludedRoleIds, null, playerConstraints));
            }
            return searchUncached(configuration, playerCount, forcedRoles, requiredRoleId, excludedRoleIds, random, playerConstraints);
        } finally {
            PerformanceRegistry.shared.add(PerformanceCounter.ROSTER_SEARCH_NODES, searchNodes - beforeNodes);
        }
    }

    private RosterPlan searchUncached(RosterConfiguration configuration, int playerCount,
            List<RoleDefinition> forcedRoles, String requiredRoleId, Set<String> excludedRoleIds, Random random,
            List<java.util.function.Predicate<RoleDefinition>> playerConstraints) {
        Set<String> rolePool = configuration.possibleRoleIds();
        RosterCounts base = configuration.publicCounts();
        if (base.total() != playerCount || !content.roles().keySet().containsAll(rolePool)) return null;
        Set<String> forcedIds = new HashSet<>();
        for (RoleDefinition role : forcedRoles) {
            if (!rolePool.contains(role.id()) || !content.role(role.id()).equals(role)
                    || !forcedIds.add(role.id())) {
                throw new IllegalArgumentException("Invalid forced role " + role.id());
            }
        }
        List<RoleDefinition> modifiers = new ArrayList<>(problem.modifiers().stream()
            .filter(role -> !forcedIds.contains(role.id()) && !excludedRoleIds.contains(role.id()))
            .sorted(Comparator.comparing(RoleDefinition::id)).toList());
        return chooseModifiers(configuration, playerCount, base,
            modifiers, 0, new ArrayList<>(forcedRoles), requiredRoleId, excludedRoleIds, random, playerConstraints);
    }

    private RosterPlan chooseModifiers(RosterConfiguration configuration, int playerCount,
            RosterCounts base, List<RoleDefinition> modifiers, int index,
            List<RoleDefinition> selected, String requiredRoleId, Set<String> excludedRoleIds, Random random,
            List<java.util.function.Predicate<RoleDefinition>> playerConstraints) {
        return chooseModifiers(configuration, playerCount, base, modifiers, index, selected, requiredRoleId,
            excludedRoleIds, random, playerConstraints, null);
    }

    private RosterPlan chooseModifiers(RosterConfiguration configuration, int playerCount,
            RosterCounts base, List<RoleDefinition> modifiers, int index, List<RoleDefinition> selected,
            String requiredRoleId, Set<String> excludedRoleIds, Random random,
            List<java.util.function.Predicate<RoleDefinition>> playerConstraints,
            java.util.Deque<java.util.function.Supplier<RosterPlan>> work) {
        if (!canReachCounts(base, modifiers, index, selected)) return null;
        if (index == modifiers.size()) {
            return work == null
                ? fill(configuration, playerCount, base, selected, requiredRoleId, excludedRoleIds, random, playerConstraints)
                : fillUncached(configuration, playerCount, base, selected, requiredRoleId, excludedRoleIds, random, playerConstraints, work);
        }
        if (work != null) {
            work.addFirst(() -> chooseModifiers(configuration, playerCount, base, modifiers, index + 1,
                selected, requiredRoleId, excludedRoleIds, random, playerConstraints, work));
            var including = new ArrayList<>(selected);
            including.add(modifiers.get(index));
            work.addFirst(() -> chooseModifiers(configuration, playerCount, base, modifiers, index + 1,
                including, requiredRoleId, excludedRoleIds, random, playerConstraints, work));
            return null;
        }
        RoleDefinition role = modifiers.get(index);
        for (int attempt = 0; attempt < 2; attempt++) {
            boolean include = attempt == 0;
            if (include) {
                selected.add(role);
                RosterPlan plan = chooseModifiers(configuration, playerCount, base,
                    modifiers, index + 1, selected, requiredRoleId, excludedRoleIds, random, playerConstraints);
                selected.removeLast();
                if (plan != null) return plan;
            } else {
                RosterPlan plan = chooseModifiers(configuration, playerCount, base,
                    modifiers, index + 1, selected, requiredRoleId, excludedRoleIds, random, playerConstraints);
                if (plan != null) return plan;
            }
        }
        return null;
    }

    private boolean canReachCounts(RosterCounts base, List<RoleDefinition> modifiers, int next,
            List<RoleDefinition> selected) {
        long[] minimum = new long[ARCHETYPES.length];
        long[] maximum = new long[ARCHETYPES.length];
        int[] selectedCounts = new int[ARCHETYPES.length];
        for (var archetype : ARCHETYPES) minimum[archetype.ordinal()] = maximum[archetype.ordinal()] = base.get(archetype);
        for (var role : selected) {
            selectedCounts[role.rosterArchetype().ordinal()]++;
            if (!role.rosterModifier().changesRoster()) continue;
            var delta = role.rosterModifier().countDelta();
            if (delta.isEmpty()) return true;
            for (var archetype : ARCHETYPES) {
                minimum[archetype.ordinal()] += delta.get().get(archetype);
                maximum[archetype.ordinal()] += delta.get().get(archetype);
            }
        }
        for (int index = next; index < modifiers.size(); index++) {
            var delta = modifiers.get(index).rosterModifier().countDelta();
            if (delta.isEmpty()) return true;
            for (var archetype : ARCHETYPES) {
                minimum[archetype.ordinal()] += Math.min(0, delta.get().get(archetype));
                maximum[archetype.ordinal()] += Math.max(0, delta.get().get(archetype));
            }
        }
        for (var archetype : ARCHETYPES) {
            int index = archetype.ordinal();
            // An overflowing custom transformation cannot use arithmetic interval bounds.
            if (minimum[index] < Integer.MIN_VALUE || maximum[index] > Integer.MAX_VALUE) return true;
        }
        for (var archetype : ARCHETYPES) {
            int index = archetype.ordinal();
            int capacity = problem.rolesByArchetype().get(index).length;
            for (var modifier : problem.modifiers()) if (modifier.rosterArchetype() == archetype) capacity++;
            if (maximum[index] < selectedCounts[index] || minimum[index] > capacity) return false;
        }
        return true;
    }

    private RosterPlan fill(RosterConfiguration configuration, int playerCount,
            RosterCounts base, List<RoleDefinition> modifiersSelected,
            String requiredRoleId, Set<String> excludedRoleIds, Random random) {
        return fill(configuration, playerCount, base, modifiersSelected, requiredRoleId, excludedRoleIds,
            random, List.of());
    }

    private RosterPlan fill(RosterConfiguration configuration, int playerCount,
            RosterCounts base, List<RoleDefinition> modifiersSelected,
            String requiredRoleId, Set<String> excludedRoleIds, Random random,
            List<java.util.function.Predicate<RoleDefinition>> playerConstraints) {
        scope(configuration, playerCount);
        if (random == null && playerConstraints.isEmpty()) {
            return cached(modifiersSelected, requiredRoleId, excludedRoleIds, true, () -> fillUncached(configuration,
                playerCount, base, modifiersSelected, requiredRoleId, excludedRoleIds, null, playerConstraints));
        }
        return fillUncached(configuration, playerCount, base, modifiersSelected, requiredRoleId, excludedRoleIds,
            random, playerConstraints);
    }

    private RosterPlan fillUncached(RosterConfiguration configuration, int playerCount,
            RosterCounts base, List<RoleDefinition> modifiersSelected,
            String requiredRoleId, Set<String> excludedRoleIds, Random random,
            List<java.util.function.Predicate<RoleDefinition>> playerConstraints) {
        return fillUncached(configuration, playerCount, base, modifiersSelected, requiredRoleId, excludedRoleIds,
            random, playerConstraints, null);
    }

    private RosterPlan fillUncached(RosterConfiguration configuration, int playerCount,
            RosterCounts base, List<RoleDefinition> modifiersSelected,
            String requiredRoleId, Set<String> excludedRoleIds, Random random,
            List<java.util.function.Predicate<RoleDefinition>> playerConstraints,
            java.util.Deque<java.util.function.Supplier<RosterPlan>> work) {
        fillCalls++;
        PerformanceRegistry.shared.add(PerformanceCounter.ROSTER_FILL_CALLS, 1);
        RosterCounts actual = base;
        for (RoleDefinition role : modifiersSelected.stream().sorted(Comparator.comparing(RoleDefinition::id)).toList()) {
            if (role.rosterModifier().changesRoster()) actual = role.rosterModifier().modify(actual);
        }
        if (actual.villagers() < 0 || actual.burdeners() < 0 || actual.accomplices() < 0
                || actual.instigators() < 0 || actual.neutrals() < 0 || actual.total() != playerCount || modifiersSelected.stream()
                .anyMatch(role -> excludedRoleIds.contains(role.id()))) return null;
        if (requiredRoleId != null && content.role(requiredRoleId).rosterModifier().changesRoster()
                && modifiersSelected.stream().noneMatch(role -> role.id().equals(requiredRoleId))) return null;
        List<RoleDefinition> selected = new ArrayList<>(modifiersSelected);
        boolean[] selectedIndexes = new boolean[problem.roles().size()];
        int[] selectedCounts = new int[ARCHETYPES.length];
        for (var role : selected) {
            selectedIndexes[problem.indexes().get(role.id())] = true;
            selectedCounts[role.rosterArchetype().ordinal()]++;
        }
        if (requiredRoleId != null && !selectedIndexes[problem.indexes().get(requiredRoleId)]) {
            if (excludedRoleIds.contains(requiredRoleId)) return null;
            var required = content.role(requiredRoleId);
            selected.add(required);
            selectedIndexes[problem.indexes().get(requiredRoleId)] = true;
            selectedCounts[required.rosterArchetype().ordinal()]++;
        }
        int[][] candidatesByArchetype = new int[ARCHETYPES.length][];
        for (RoleArchetype archetype : ARCHETYPES) {
            int missing = actual.get(archetype) - selectedCounts[archetype.ordinal()];
            if (missing < 0) return null;
            int[] available = problem.rolesByArchetype().get(archetype.ordinal());
            int[] candidates = new int[available.length];
            int size = 0;
            for (int index : available) {
                if (!selectedIndexes[index] && !excludedRoleIds.contains(problem.roles().get(index).id())) candidates[size++] = index;
            }
            if (size < missing) return null;
            candidates = java.util.Arrays.copyOf(candidates, size);
            candidatesByArchetype[archetype.ordinal()] = candidates;
        }
        int selectedGoodVillagers = (int) selected.stream()
            .filter(role -> role.archetype() == RoleArchetype.VILLAGER && role.team() == Team.GOOD).count();
        boolean drunkSelected = selected.stream().anyMatch(role -> role.id().equals("drunk"));
        return chooseRoles(configuration, actual, selected, selectedCounts, selectedGoodVillagers, drunkSelected,
            candidatesByArchetype, 0, 0, playerConstraints, work);
    }

    private RosterPlan chooseRoles(RosterConfiguration configuration, RosterCounts actual,
            List<RoleDefinition> selected, int[] selectedCounts, int selectedGoodVillagers, boolean drunkSelected,
            int[][] candidatesByArchetype, int archetypeIndex, int candidateIndex,
            List<java.util.function.Predicate<RoleDefinition>> playerConstraints,
            java.util.Deque<java.util.function.Supplier<RosterPlan>> work) {
        searchNodes++;
        if (!RoleFamilies.partialValid(selected)) return null;
        for (String required : RoleFamilies.requiredCompanions(selected)) {
            Integer requiredIndex = problem.indexes().get(required);
            if (requiredIndex == null) return null;
            int group = problem.roles().get(requiredIndex).rosterArchetype().ordinal();
            if (group < archetypeIndex || actual.get(ARCHETYPES[group]) <= selectedCounts[group]) return null;
            int start = group == archetypeIndex ? candidateIndex : 0;
            boolean available = false;
            for (int next = start; next < candidatesByArchetype[group].length; next++)
                available |= candidatesByArchetype[group][next] == requiredIndex;
            if (!available) return null;
        }
        for (int index = archetypeIndex; index < ARCHETYPES.length; index++) {
            int missing = actual.get(ARCHETYPES[index]) - selectedCounts[index];
            int remaining = candidatesByArchetype[index].length - (index == archetypeIndex ? candidateIndex : 0);
            if (missing < 0 || remaining < missing) return null;
        }
        int villagerIndex = RoleArchetype.VILLAGER.ordinal();
        int otherVillagers = 0;
        if (archetypeIndex <= villagerIndex) {
            int[] villagers = candidatesByArchetype[villagerIndex];
            for (int index = archetypeIndex == villagerIndex ? candidateIndex : 0; index < villagers.length; index++) {
                if (problem.roles().get(villagers[index]).team() != Team.GOOD) otherVillagers++;
            }
        }
        int minimumGoodVillagers = selectedGoodVillagers
            + Math.max(0, actual.villagers() - selectedCounts[villagerIndex] - otherVillagers);
        int requiredAbsent = (drunkSelected ? 1 : 0) + (selected.stream().anyMatch(role -> role.id().equals("mummer")) ? 1 : 0) + (actual.instigators() > 0
            ? net.methanium.veiled.game.content.core.roles.policies.CoreRoleParameters.INSTIGATOR_SAFE_CLAIM_COUNT : 0);
        if (problem.goodVillagers() - minimumGoodVillagers < requiredAbsent) return null;

        if (selected.stream().anyMatch(role -> !role.setupConstraints().isEmpty())) {
            var possible = new ArrayList<>(selected);
            for (int index = archetypeIndex; index < ARCHETYPES.length; index++) {
                if (actual.get(ARCHETYPES[index]) <= selectedCounts[index]) continue;
                int[] remaining = candidatesByArchetype[index];
                for (int next = index == archetypeIndex ? candidateIndex : 0; next < remaining.length; next++) {
                    possible.add(problem.roles().get(remaining[next]));
                }
            }
            var possibleRoster = new RoleRoster(Map.of(), possible, actual);
            for (var role : selected) {
                if (role.setupConstraints().isEmpty()) continue;
                var context = new RoleSetupConstraintContext(role, configuration, possibleRoster, content);
                for (var constraint : role.setupConstraints()) if (!constraint.canComplete(context)) return null;
            }
        }
        if (!playerConstraints.isEmpty()) {
            var available = new ArrayList<List<RoleDefinition>>();
            selected.forEach(role -> available.add(List.of(role)));
            for (int index = archetypeIndex; index < ARCHETYPES.length; index++) {
                int missing = actual.get(ARCHETYPES[index]) - selectedCounts[index];
                var candidates = new ArrayList<RoleDefinition>();
                int[] remaining = candidatesByArchetype[index];
                for (int next = index == archetypeIndex ? candidateIndex : 0; next < remaining.length; next++) {
                    candidates.add(problem.roles().get(remaining[next]));
                }
                for (int slot = 0; slot < missing; slot++) available.add(candidates);
            }
            if (!canAssign(available, playerConstraints)) return null;
        }
        if (archetypeIndex == ARCHETYPES.length) {
            if (RosterPreflight.validate(configuration, new RoleRoster(java.util.Map.of(), selected, actual),
                    content).isEmpty()) return new RosterPlan(selected, actual);
            return null;
        }
        RoleArchetype archetype = ARCHETYPES[archetypeIndex];
        int missing = actual.get(archetype) - selectedCounts[archetypeIndex];
        if (missing == 0) {
            if (work == null) return chooseRoles(configuration, actual, selected, selectedCounts, selectedGoodVillagers,
                drunkSelected, candidatesByArchetype, archetypeIndex + 1, 0, playerConstraints, null);
            work.addFirst(() -> chooseRoles(configuration, actual, selected, selectedCounts, selectedGoodVillagers,
                drunkSelected, candidatesByArchetype, archetypeIndex + 1, 0, playerConstraints, work));
            return null;
        }
        int[] candidates = candidatesByArchetype[archetypeIndex];
        if (work != null) {
            for (int index = candidates.length - missing; index >= candidateIndex; index--) {
                var role = problem.roles().get(candidates[index]);
                var nextRoles = new ArrayList<>(selected);
                nextRoles.add(role);
                var nextCounts = selectedCounts.clone();
                nextCounts[archetypeIndex]++;
                int nextIndex = index + 1;
                work.addFirst(() -> chooseRoles(configuration, actual, nextRoles, nextCounts,
                    selectedGoodVillagers + (archetype == RoleArchetype.VILLAGER && role.team() == Team.GOOD ? 1 : 0),
                    drunkSelected || role.id().equals("drunk"), candidatesByArchetype, archetypeIndex, nextIndex, playerConstraints, work));
            }
            return null;
        }
        for (int index = candidateIndex; index <= candidates.length - missing; index++) {
            var role = problem.roles().get(candidates[index]);
            selected.add(role);
            selectedCounts[archetypeIndex]++;
            RosterPlan plan = chooseRoles(configuration, actual, selected, selectedCounts,
                selectedGoodVillagers + (archetype == RoleArchetype.VILLAGER && role.team() == Team.GOOD ? 1 : 0),
                drunkSelected || role.id().equals("drunk"), candidatesByArchetype, archetypeIndex, index + 1, playerConstraints, null);
            selectedCounts[archetypeIndex]--;
            selected.removeLast();
            if (plan != null) return plan;
        }
        return null;
    }

    private static boolean canAssign(List<List<RoleDefinition>> roles,
            List<java.util.function.Predicate<RoleDefinition>> constraints) {
        int[] owners = new int[roles.size()];
        java.util.Arrays.fill(owners, -1);
        for (int player = 0; player < constraints.size(); player++) {
            if (!assign(player, roles, constraints, owners, new boolean[roles.size()])) return false;
        }
        return true;
    }

    private static boolean assign(int player, List<List<RoleDefinition>> roles,
            List<java.util.function.Predicate<RoleDefinition>> constraints, int[] owners, boolean[] visited) {
        for (int role = 0; role < roles.size(); role++) {
            if (visited[role] || roles.get(role).stream().noneMatch(constraints.get(player))) continue;
            visited[role] = true;
            if (owners[role] < 0 || assign(owners[role], roles, constraints, owners, visited)) {
                owners[role] = player;
                return true;
            }
        }
        return false;
    }
}
