package net.methanium.veiled.game.content.role.roster.calibration;

import net.methanium.veiled.game.content.*;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.LinkedHashMap;

import net.methanium.veiled.game.content.ContentCatalog;

/** Samples complete rosters independently of the planner's first-witness search. */
public final class RosterSampler {
    private static final int PROPOSAL_BUDGET = 10_000;
    private static final int EXACT_SEARCH_BUDGET = 50_000;
    private final ContentCatalog content;
    private final RosterPlanner planner;
    private final RosterRoleWeights weights = new RosterRoleWeights();
    private final Map<String, List<Scenario>> scenarioCache = new LinkedHashMap<>(16, 0.75f, true);
    private final RosterCalibrationCache calibrationCache;
    private record Scenario(List<RoleDefinition> modifiers, RosterCounts actual, double weight) {}
    private record CanonicalPlan(String key, List<RoleDefinition> roles, RosterCounts counts, double weight) {}
    public record Diagnostics(long proposals, long accepted, long rejected, long exactFallbacks,
            int calibrationIterations, boolean calibrationConverged, double maximumMarginalDifference) {}
    private long proposals;
    private long accepted;
    private long rejected;
    private long exactFallbacks;
    private int calibrationIterations;
    private boolean calibrationConverged;
    private double maximumMarginalDifference = Double.NaN;

    public Diagnostics diagnostics() {
        return new Diagnostics(proposals, accepted, rejected, exactFallbacks,
            calibrationIterations, calibrationConverged, maximumMarginalDifference);
    }
    RosterRoleWeights weights() { return weights; }

    public RosterWeightCalibrator.Result calibrate(RosterConfiguration configuration, int playerCount,
            List<RoleDefinition> forcedRoles, RosterSamplingRules rules) {
        String key = rules.cacheKey().isEmpty() ? null : configuration.publicCounts() + "|" + configuration.possibleRoleIds().stream().sorted().toList()
            + "|" + playerCount + "|" + forcedRoles.stream().map(RoleDefinition::id).sorted().toList()
            + "|" + rules.cacheKey();
        var cached = calibrationCache.getOrCompute(content, key, () -> {
            var workPlanner = new RosterPlanner(content);
            var work = new RosterSampler(content, workPlanner);
            var result = new RosterWeightCalibrator(content, workPlanner)
                .calibrate(work, configuration, playerCount, forcedRoles, rules, 0x6A09E667F3BCC909L);
            proposals += work.proposals; accepted += work.accepted;
            rejected += work.rejected; exactFallbacks += work.exactFallbacks;
            return new RosterCalibrationCache.Calibration(work.weights.snapshot(), result);
        });
        weights.replaceWith(cached.weights());
        calibrationIterations = cached.result().iterations();
        calibrationConverged = cached.result().converged();
        maximumMarginalDifference = cached.result().maximumDifference();
        return cached.result();
    }

    public RosterSampler(ContentCatalog content, RosterPlanner planner) {
        this(content, planner, new RosterCalibrationCache(content, 64));
    }

    public RosterSampler(ContentCatalog content, RosterPlanner planner, RosterCalibrationCache cache) {
        this.content = content;
        this.planner = planner;
        this.calibrationCache = cache;
    }

    public RosterPlan sample(RosterConfiguration configuration, int playerCount,
            List<RoleDefinition> forcedRoles, RosterSamplingRules rules, Random random) {
        if (rules == null) rules = RosterSamplingRules.unrestricted();
        Set<String> requiredFamilies = forcedRoles.stream().map(RoleDefinition::id)
            .filter(RosterSampler::isFamilyVariant).map(RoleSamplingIdentity::of)
            .collect(java.util.stream.Collectors.toSet());
        if (forcedRoles.stream().map(role -> RoleSamplingIdentity.of(role.id())).distinct().count() != forcedRoles.size())
            throw new IllegalArgumentException("Forced role identities must be unique");
        List<RoleDefinition> exactForced = forcedRoles.stream()
            .filter(role -> !isFamilyVariant(role.id())).toList();
        List<RoleDefinition> roles = configuration.possibleRoleIds().stream().sorted()
            .map(content::role).toList();
        List<RoleDefinition> modifiers = roles.stream().filter(role -> role.rosterModifier().changesRoster())
            .sorted(Comparator.comparing(RoleDefinition::id)).toList();
        for (RoleDefinition forced : forcedRoles) {
            if (!configuration.possibleRoleIds().contains(forced.id()) || !forced.equals(content.roles().get(forced.id())))
                throw new IllegalArgumentException("Invalid forced role " + forced.id());
        }

        String scenarioKey = configuration.publicCounts() + "|" + configuration.possibleRoleIds().stream().sorted().toList()
            + "|" + playerCount + "|" + exactForced.stream().map(RoleDefinition::id).sorted().toList()
            + "|" + requiredFamilies.stream().sorted().toList();
        List<Scenario> scenarios = scenarioCache.computeIfAbsent(scenarioKey, ignored -> {
            List<Scenario> compiled = new ArrayList<>();
            collectScenarios(configuration, playerCount, roles, modifiers, exactForced, 0, new ArrayList<>(), compiled);
            return List.copyOf(compiled);
        });
        while (scenarioCache.size() > 64) scenarioCache.remove(scenarioCache.keySet().iterator().next());
        if (scenarios.isEmpty()) throw new IllegalStateException("No valid roster can be produced by the selected role pool.");
        List<Scenario> weightedScenarios = scenarios.stream().map(candidate -> new Scenario(
            candidate.modifiers(), candidate.actual(), scenarioWeight(candidate, roles, exactForced)))
            .filter(candidate -> candidate.weight() > 0 && Double.isFinite(candidate.weight())).toList();
        if (weightedScenarios.isEmpty()) throw new IllegalStateException("No positive-weight roster scenario exists.");

        for (int attempt = 0; attempt < PROPOSAL_BUDGET; attempt++) {
            proposals++;
            Scenario scenario = chooseScenario(weightedScenarios, random);
            List<RoleDefinition> selectedModifiers = scenario.modifiers();
            RosterCounts actual = scenario.actual();

            List<RoleDefinition> selected = new ArrayList<>(selectedModifiers);
            Set<String> selectedIds = new HashSet<>();
            selected.forEach(role -> selectedIds.add(role.id()));
            for (RoleDefinition role : exactForced) {
                if (!selectedIds.add(role.id())) continue;
                selected.add(role);
            }
            int[] counts = new int[RoleArchetype.values().length];
            selected.forEach(role -> counts[role.rosterArchetype().ordinal()]++);
            boolean impossible = false;
            for (RoleArchetype archetype : RoleArchetype.values()) {
                if (counts[archetype.ordinal()] > actual.get(archetype)) impossible = true;
            }
            if (impossible) continue;

            for (RoleArchetype archetype : RoleArchetype.values()) {
                int slots = actual.get(archetype) - counts[archetype.ordinal()];
                List<RoleDefinition> candidates = roles.stream()
                    .filter(role -> !role.rosterModifier().changesRoster() && role.rosterArchetype() == archetype)
                    .filter(role -> !selectedIds.contains(role.id())).toList();
                if (slots > candidates.size()) { impossible = true; break; }
                selected.addAll(WeightedRoleCombination.sample(candidates, slots, weights::weight, random));
                selectedIds.clear();
                selected.forEach(role -> selectedIds.add(role.id()));
            }
            if (impossible) continue;
            RoleRoster roster = new RoleRoster(java.util.Map.of(), selected, actual);
            if (!hasRequiredFamilies(roster, requiredFamilies)
                    || !RosterPreflight.validate(configuration, roster, content).isEmpty() || !rules.accepts(roster)) {
                rejected++;
                continue;
            }

            int multiplicity = variantMultiplicity(configuration, roster, exactForced, rules);
            if (multiplicity < 1) throw new IllegalStateException("Valid proposal has no legal realization");
            if (random.nextInt(multiplicity) != 0) {
                rejected++;
                continue;
            }
            accepted++;
            return new RosterPlan(selected, actual);
        }
        exactFallbacks++;
        return exactSample(configuration, roles, exactForced, requiredFamilies, rules, scenarios, random);
    }

    private static boolean isFamilyVariant(String roleId) {
        return RoleFamilies.GOON.contains(roleId) || RoleFamilies.POTENTIAL_MAN.contains(roleId);
    }

    private static boolean hasRequiredFamilies(RoleRoster roster, Set<String> requiredFamilies) {
        Set<String> present = roster.selectedRoles().stream().map(role -> RoleSamplingIdentity.of(role.id()))
            .collect(java.util.stream.Collectors.toSet());
        return present.containsAll(requiredFamilies);
    }

    private RosterPlan exactSample(RosterConfiguration configuration, List<RoleDefinition> roles,
            List<RoleDefinition> forcedRoles, Set<String> requiredFamilies, RosterSamplingRules rules,
            List<Scenario> scenarios, Random random) {
        Map<String, Map<String, CanonicalPlan>> canonical = new LinkedHashMap<>();
        int[] visited = {0};
        for (Scenario scenario : scenarios) {
            List<RoleDefinition> initial = new ArrayList<>(scenario.modifiers());
            Set<String> selectedIds = new HashSet<>();
            initial.forEach(role -> selectedIds.add(role.id()));
            for (RoleDefinition role : forcedRoles) if (selectedIds.add(role.id())) initial.add(role);
            int[] occupied = new int[RoleArchetype.values().length];
            initial.forEach(role -> occupied[role.rosterArchetype().ordinal()]++);
            List<List<RoleDefinition>> pools = new ArrayList<>();
            boolean impossible = false;
            for (RoleArchetype archetype : RoleArchetype.values()) {
                int slots = scenario.actual().get(archetype) - occupied[archetype.ordinal()];
                List<RoleDefinition> pool = roles.stream().filter(role -> !role.rosterModifier().changesRoster()
                        && role.rosterArchetype() == archetype && !selectedIds.contains(role.id())).toList();
                if (slots < 0 || slots > pool.size()) { impossible = true; break; }
                pools.add(pool);
            }
            if (!impossible) enumerateArchetype(configuration, rules, requiredFamilies,
                pools, 0, scenario.actual(), initial, canonical, visited);
        }
        if (canonical.isEmpty()) {
            if (planner.findWithForcedRoles(configuration, configuration.publicCounts().total(), forcedRoles).isEmpty())
                throw new IllegalStateException("No valid roster can be produced by the selected role pool.");
            throw new IllegalStateException("Match constraints reject every legal roster.");
        }
        double total = canonical.values().stream().mapToDouble(realizations -> realizations.values().iterator().next().weight()).sum();
        double choice = random.nextDouble() * total;
        Map<String, CanonicalPlan> selected = canonical.values().iterator().next();
        for (Map<String, CanonicalPlan> realizations : canonical.values()) {
            choice -= realizations.values().iterator().next().weight();
            if (choice < 0) { selected = realizations; break; }
        }
        List<CanonicalPlan> variants = List.copyOf(selected.values());
        CanonicalPlan result = variants.get(random.nextInt(variants.size()));
        return new RosterPlan(result.roles(), result.counts());
    }

    private void enumerateArchetype(RosterConfiguration configuration, RosterSamplingRules rules,
            Set<String> requiredFamilies,
            List<List<RoleDefinition>> pools, int archetypeIndex, RosterCounts actual,
            List<RoleDefinition> selected, Map<String, Map<String, CanonicalPlan>> output, int[] visited) {
        if (++visited[0] > EXACT_SEARCH_BUDGET)
            throw new RosterSearchBudgetExceededException();
        if (!canStillMeetRequiredFamilies(requiredFamilies, pools, archetypeIndex, 0, selected)) return;
        if (archetypeIndex == pools.size()) {
            RoleRoster roster = new RoleRoster(java.util.Map.of(), selected, actual);
            if (!hasRequiredFamilies(roster, requiredFamilies)
                    || !RosterPreflight.validate(configuration, roster, content).isEmpty() || !rules.accepts(roster)) return;
            String key = selected.stream().map(role -> RoleSamplingIdentity.of(role.id())).sorted()
                .collect(java.util.stream.Collectors.joining("\u0000"));
            String variantKey = selected.stream().map(RoleDefinition::id).sorted()
                .collect(java.util.stream.Collectors.joining("\u0000"));
            double weight = selected.stream().mapToDouble(weights::weight).reduce(1.0, (left, right) -> left * right);
            output.computeIfAbsent(key, ignored -> new LinkedHashMap<>()).putIfAbsent(variantKey,
                new CanonicalPlan(key, List.copyOf(selected), actual, weight));
            return;
        }
        RoleArchetype archetype = RoleArchetype.values()[archetypeIndex];
        int occupied = (int) selected.stream().filter(role -> role.rosterArchetype() == archetype).count();
        int slots = actual.get(archetype) - occupied;
        enumerateCombination(configuration, rules, requiredFamilies, pools, archetypeIndex,
            actual, selected, 0, slots, output, visited);
    }

    private void enumerateCombination(RosterConfiguration configuration, RosterSamplingRules rules,
            Set<String> requiredFamilies, List<List<RoleDefinition>> pools, int archetypeIndex, RosterCounts actual,
            List<RoleDefinition> selected, int index, int remaining,
            Map<String, Map<String, CanonicalPlan>> output, int[] visited) {
        if (++visited[0] > EXACT_SEARCH_BUDGET)
            throw new RosterSearchBudgetExceededException();
        if (!canStillMeetRequiredFamilies(requiredFamilies, pools, archetypeIndex, index, selected)) return;
        List<RoleDefinition> pool = pools.get(archetypeIndex);
        if (remaining == 0) {
            enumerateArchetype(configuration, rules, requiredFamilies, pools, archetypeIndex + 1,
                actual, selected, output, visited);
            return;
        }
        for (int i = index; i <= pool.size() - remaining; i++) {
            RoleDefinition role = pool.get(i);
            selected.add(role);
            enumerateCombination(configuration, rules, requiredFamilies, pools, archetypeIndex, actual,
                selected, i + 1, remaining - 1, output, visited);
            selected.removeLast();
        }
    }

    private static boolean canStillMeetRequiredFamilies(Set<String> requiredFamilies,
            List<List<RoleDefinition>> pools, int archetypeIndex, int candidateIndex, List<RoleDefinition> selected) {
        Set<String> present = selected.stream().map(role -> RoleSamplingIdentity.of(role.id()))
            .collect(java.util.stream.Collectors.toSet());
        for (String family : requiredFamilies) {
            if (present.contains(family)) continue;
            boolean available = false;
            for (int poolIndex = archetypeIndex; poolIndex < pools.size() && !available; poolIndex++) {
                int start = poolIndex == archetypeIndex ? candidateIndex : 0;
                available = pools.get(poolIndex).subList(start, pools.get(poolIndex).size()).stream()
                    .anyMatch(role -> RoleSamplingIdentity.of(role.id()).equals(family));
            }
            if (!available) return false;
        }
        return true;
    }

    private void collectScenarios(RosterConfiguration configuration, int playerCount, List<RoleDefinition> roles,
            List<RoleDefinition> modifiers, List<RoleDefinition> forcedRoles, int index,
            List<RoleDefinition> selected, List<Scenario> output) {
        if (index < modifiers.size()) {
            RoleDefinition modifier = modifiers.get(index);
            boolean required = forcedRoles.stream().anyMatch(role -> role.id().equals(modifier.id()));
            if (!required) collectScenarios(configuration, playerCount, roles, modifiers, forcedRoles,
                index + 1, selected, output);
            selected.add(modifier);
            collectScenarios(configuration, playerCount, roles, modifiers, forcedRoles,
                index + 1, selected, output);
            selected.removeLast();
            return;
        }
        RosterCounts actual = configuration.publicCounts();
        try {
            for (RoleDefinition modifier : selected) actual = modifier.rosterModifier().modify(actual);
        } catch (RuntimeException invalid) { return; }
        if (actual.total() != playerCount || actual.villagers() < 0 || actual.burdeners() < 0
                || actual.accomplices() < 0 || actual.instigators() < 0 || actual.neutrals() < 0) return;
        Set<String> chosenIds = selected.stream().map(RoleDefinition::id).collect(java.util.stream.Collectors.toSet());
        if (forcedRoles.stream().filter(role -> role.rosterModifier().changesRoster())
                .anyMatch(role -> !chosenIds.contains(role.id()))) return;
        int[] occupied = new int[RoleArchetype.values().length];
        selected.forEach(role -> occupied[role.rosterArchetype().ordinal()]++);
        for (RoleDefinition role : forcedRoles) if (!chosenIds.contains(role.id())) occupied[role.rosterArchetype().ordinal()]++;
        double weight = 1.0;
        for (RoleDefinition modifier : selected) weight *= weights.weight(modifier);
        Set<String> unavailable = new HashSet<>(chosenIds);
        forcedRoles.forEach(role -> unavailable.add(role.id()));
        for (RoleArchetype archetype : RoleArchetype.values()) {
            int slots = actual.get(archetype) - occupied[archetype.ordinal()];
            if (slots < 0) return;
            List<RoleDefinition> candidates = roles.stream().filter(role -> !role.rosterModifier().changesRoster()
                    && role.rosterArchetype() == archetype && !unavailable.contains(role.id())).toList();
            if (slots > candidates.size()) return;
            double combinations = WeightedRoleCombination.suffixWeights(candidates, slots, weights::weight)[0][slots];
            weight *= combinations;
            if (!(weight > 0.0) || !Double.isFinite(weight)) return;
        }
        output.add(new Scenario(List.copyOf(selected), actual, weight));
    }

    private static Scenario chooseScenario(List<Scenario> scenarios, Random random) {
        double total = scenarios.stream().mapToDouble(Scenario::weight).sum();
        double choice = random.nextDouble() * total;
        for (Scenario scenario : scenarios) {
            choice -= scenario.weight();
            if (choice < 0.0) return scenario;
        }
        return scenarios.getLast();
    }

    private double scenarioWeight(Scenario scenario, List<RoleDefinition> roles, List<RoleDefinition> forcedRoles) {
        Set<String> selectedIds = scenario.modifiers().stream().map(RoleDefinition::id)
            .collect(java.util.stream.Collectors.toSet());
        int[] occupied = new int[RoleArchetype.values().length];
        scenario.modifiers().forEach(role -> occupied[role.rosterArchetype().ordinal()]++);
        for (RoleDefinition role : forcedRoles) if (selectedIds.add(role.id())) occupied[role.rosterArchetype().ordinal()]++;
        Set<String> unavailable = new HashSet<>(selectedIds);
        double total = scenario.modifiers().stream().mapToDouble(weights::weight).reduce(1.0, (a, b) -> a * b);
        for (RoleArchetype archetype : RoleArchetype.values()) {
            int slots = scenario.actual().get(archetype) - occupied[archetype.ordinal()];
            if (slots < 0) return 0.0;
            List<RoleDefinition> candidates = roles.stream().filter(role -> !role.rosterModifier().changesRoster()
                && role.rosterArchetype() == archetype && !unavailable.contains(role.id())).toList();
            if (slots > candidates.size()) return 0.0;
            total *= WeightedRoleCombination.suffixWeights(candidates, slots, weights::weight)[0][slots];
            if (!(total > 0) || !Double.isFinite(total)) return 0.0;
        }
        return total;
    }

    private int variantMultiplicity(RosterConfiguration configuration, RoleRoster roster,
            List<RoleDefinition> forcedRoles, RosterSamplingRules rules) {
        return countVariantRealizations(configuration, roster.selectedRoles(), forcedRoles, rules, 0);
    }

    private int countVariantRealizations(RosterConfiguration configuration, List<RoleDefinition> roles,
            List<RoleDefinition> forcedRoles, RosterSamplingRules rules, int familyIndex) {
        List<Set<String>> families = List.of(RoleFamilies.GOON, RoleFamilies.POTENTIAL_MAN);
        if (familyIndex == families.size()) {
            RosterCounts counts = configuration.publicCounts();
            try {
                for (RoleDefinition modifier : roles.stream().filter(role -> role.rosterModifier().changesRoster())
                        .sorted(Comparator.comparing(RoleDefinition::id)).toList())
                    counts = modifier.rosterModifier().modify(counts);
            } catch (RuntimeException invalid) { return 0; }
            RoleRoster candidate = new RoleRoster(java.util.Map.of(), roles, counts);
            return RosterPreflight.validate(configuration, candidate, content).isEmpty() && rules.accepts(candidate) ? 1 : 0;
        }
        Set<String> family = families.get(familyIndex);
        RoleDefinition existing = roles.stream().filter(role -> family.contains(role.id())).findFirst().orElse(null);
        if (existing == null || forcedRoles.stream().anyMatch(role -> family.contains(role.id())))
            return countVariantRealizations(configuration, roles, forcedRoles, rules, familyIndex + 1);
        int total = 0;
        for (String variantId : family.stream().filter(configuration.possibleRoleIds()::contains).sorted().toList()) {
            List<RoleDefinition> variantRoles = new ArrayList<>(roles);
            variantRoles.remove(existing);
            variantRoles.add(content.role(variantId));
            total += countVariantRealizations(configuration, variantRoles, forcedRoles, rules, familyIndex + 1);
        }
        return total;
    }
}
