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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

import net.methanium.veiled.game.content.ContentCatalog;

/** Estimates role marginals and adjusts weights toward equal inclusion within archetypes. */
public final class RosterWeightCalibrator {
    public record Result(int iterations, boolean converged, double maximumDifference,
            Map<String, Double> probabilities) {
        public Result { probabilities = Map.copyOf(probabilities); }
    }

    private static final int SAMPLES_PER_ITERATION = 192;
    private static final int MAX_ITERATIONS = 8;
    private static final double TOLERANCE = 0.025;
    private static final double LEARNING_RATE = 1.5;
    private static final double MAX_ABS_LOG_WEIGHT = 6.0;
    private final ContentCatalog content;
    private final RosterPlanner planner;

    public RosterWeightCalibrator(ContentCatalog content, RosterPlanner planner) {
        this.content = content;
        this.planner = planner;
    }

    public Result calibrate(RosterSampler sampler, RosterConfiguration configuration, int playerCount,
            List<RoleDefinition> forcedRoles, RosterSamplingRules rules, long calibrationSeed) {
        Map<String, List<String>> groups = comparisonGroups(configuration);
        Map<String, Integer> structural = classify(configuration, playerCount, forcedRoles, groups);
        Map<String, Double> probabilities = Map.of();
        double maximumDifference = Double.POSITIVE_INFINITY;
        int iteration = 0;
        for (; iteration < MAX_ITERATIONS; iteration++) {
            probabilities = estimate(sampler, configuration, playerCount, forcedRoles, rules,
                calibrationSeed + iteration * 0x9E3779B97F4A7C15L, groups);
            probabilities = applyStructuralClassification(probabilities, structural);
            maximumDifference = maximumDifference(probabilities, groups);
            if (maximumDifference <= TOLERANCE) break;
            Map<String, Double> currentProbabilities = probabilities;
            for (List<String> group : groups.values()) {
                List<String> optional = group.stream().filter(id -> {
                    double p = currentProbabilities.getOrDefault(id, 0.0);
                    return p > 0.0 && p < 1.0;
                }).toList();
                if (optional.size() < 2) continue;
                double target = optional.stream().mapToDouble(currentProbabilities::get).average().orElseThrow();
                for (String id : optional) {
                    double updated = sampler.weights().logWeight(id)
                        + LEARNING_RATE * (target - currentProbabilities.get(id));
                    sampler.weights().setLogWeight(id, Math.max(-MAX_ABS_LOG_WEIGHT,
                        Math.min(MAX_ABS_LOG_WEIGHT, updated)));
                }
            }
        }
        probabilities = estimate(sampler, configuration, playerCount, forcedRoles, rules,
            calibrationSeed ^ 0xD1B54A32D192ED03L, groups);
        probabilities = applyStructuralClassification(probabilities, structural);
        maximumDifference = maximumDifference(probabilities, groups);
        return new Result(iteration, maximumDifference <= TOLERANCE, maximumDifference, probabilities);
    }

    private Map<String, Double> estimate(RosterSampler sampler, RosterConfiguration configuration,
            int playerCount, List<RoleDefinition> forcedRoles, RosterSamplingRules rules, long seed,
            Map<String, List<String>> groups) {
        Map<String, Integer> hits = new LinkedHashMap<>();
        groups.values().stream().flatMap(List::stream).distinct().forEach(id -> hits.put(id, 0));
        Random random = new Random(seed);
        for (int i = 0; i < SAMPLES_PER_ITERATION; i++) {
            RosterPlan plan = sampler.sample(configuration, playerCount, forcedRoles, rules, random);
            Set<String> selected = plan.selectedRoles().stream().map(role -> RoleSamplingIdentity.of(role.id()))
                .collect(Collectors.toSet());
            selected.forEach(id -> hits.computeIfPresent(id, (ignored, value) -> value + 1));
        }
        Map<String, Double> probabilities = new LinkedHashMap<>();
        hits.forEach((id, count) -> probabilities.put(id, count / (double) SAMPLES_PER_ITERATION));
        return probabilities;
    }

    private Map<String, List<String>> comparisonGroups(RosterConfiguration configuration) {
        Map<String, RoleArchetype> archetypes = new LinkedHashMap<>();
        for (String roleId : configuration.possibleRoleIds().stream().sorted().toList()) {
            RoleDefinition role = content.role(roleId);
            String identity = RoleSamplingIdentity.of(roleId);
            RoleArchetype archetype = RoleFamilies.GOON.contains(roleId)
                    || RoleFamilies.POTENTIAL_MAN.contains(roleId)
                ? RoleArchetype.VILLAGER : role.rosterArchetype();
            archetypes.putIfAbsent(identity, archetype);
        }
        Map<String, List<String>> groups = archetypes.entrySet().stream().collect(Collectors.groupingBy(
            entry -> entry.getValue().name(), LinkedHashMap::new,
            Collectors.mapping(Map.Entry::getKey, Collectors.toCollection(ArrayList::new))));
        for (List<String> identities : groups.values()) identities.sort(Comparator.naturalOrder());
        return groups;
    }

    private Map<String, Integer> classify(RosterConfiguration configuration, int playerCount,
            List<RoleDefinition> forcedRoles, Map<String, List<String>> groups) {
        Set<String> forcedIds = forcedRoles.stream().filter(role -> !isFamily(role.id()))
            .map(RoleDefinition::id).collect(Collectors.toSet());
        Set<String> forcedFamilies = forcedRoles.stream().filter(role -> isFamily(role.id()))
            .map(role -> RoleSamplingIdentity.of(role.id())).collect(Collectors.toSet());
        Map<String, Integer> result = new LinkedHashMap<>();
        for (String identity : groups.values().stream().flatMap(List::stream).distinct().toList()) {
            List<String> variants = configuration.possibleRoleIds().stream()
                .filter(roleId -> RoleSamplingIdentity.of(roleId).equals(identity)).sorted().toList();
            if (forcedFamilies.contains(identity) || variants.stream().anyMatch(forcedIds::contains)) {
                result.put(identity, 1);
                continue;
            }
            boolean possible = variants.stream().anyMatch(variant -> {
                Set<String> required = new java.util.HashSet<>(forcedIds);
                required.add(variant);
                return planner.findConstrained(configuration, playerCount, required, Set.of()).isPresent();
            });
            if (!possible) {
                result.put(identity, -1);
                continue;
            }
            Set<String> excluded = new java.util.HashSet<>(variants);
            result.put(identity, planner.findConstrained(configuration, playerCount, forcedIds, excluded).isEmpty()
                ? 1 : 0);
        }
        return result;
    }

    private static Map<String, Double> applyStructuralClassification(Map<String, Double> probabilities,
            Map<String, Integer> structural) {
        Map<String, Double> result = new LinkedHashMap<>(probabilities);
        structural.forEach((identity, status) -> {
            if (status < 0) result.put(identity, 0.0);
            else if (status > 0) result.put(identity, 1.0);
        });
        return result;
    }

    private static boolean isFamily(String roleId) {
        return RoleFamilies.GOON.contains(roleId) || RoleFamilies.POTENTIAL_MAN.contains(roleId);
    }

    private double maximumDifference(Map<String, Double> probabilities, Map<String, List<String>> groups) {
        double maximum = 0.0;
        for (List<String> group : groups.values()) {
            List<Double> optional = group.stream().map(probabilities::get).filter(p -> p != null && p > 0 && p < 1).toList();
            if (optional.size() < 2) continue;
            double target = optional.stream().mapToDouble(Double::doubleValue).average().orElseThrow();
            maximum = Math.max(maximum, optional.stream().mapToDouble(p -> Math.abs(p - target)).max().orElse(0));
        }
        return maximum;
    }
}
