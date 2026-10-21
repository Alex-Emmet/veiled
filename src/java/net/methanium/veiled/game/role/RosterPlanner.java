package net.methanium.veiled.game.role;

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

import net.methanium.veiled.game.ContentCatalog;

/** Finds a complete, claim-safe roster before players are assigned roles. */
public final class RosterPlanner {
    private record ScenarioKey(RosterCounts counts, Set<String> modifiers) {}

    private final ContentCatalog content;
    private record QueryKey(Set<String> selectedIds, String required, String excluded, boolean exactModifiers) {
        private QueryKey { selectedIds = Set.copyOf(selectedIds); }
    }
    private RosterConfiguration cachedConfiguration;
    private int cachedPlayerCount;
    private final Map<QueryKey, Optional<RosterPlan>> feasibility = new java.util.HashMap<>();
    private Map<RoleArchetype, List<RoleDefinition>> indexedRoles = Map.of();
    private long queries;
    private long cacheHits;
    private long fillCalls;
    private long searchNodes;
    private long scenarioNanos;

    public record SearchDiagnostics(long queries, long cacheHits, long fillCalls, long searchNodes, long scenarioNanos) {}
    public SearchDiagnostics diagnostics() { return new SearchDiagnostics(queries, cacheHits, fillCalls, searchNodes, scenarioNanos); }

    private void scope(RosterConfiguration configuration, int playerCount) {
        if (configuration.equals(cachedConfiguration) && playerCount == cachedPlayerCount) return;
        cachedConfiguration = configuration;
        cachedPlayerCount = playerCount;
        feasibility.clear();
        queries = cacheHits = fillCalls = searchNodes = scenarioNanos = 0;
        var indexed = new java.util.EnumMap<RoleArchetype, List<RoleDefinition>>(RoleArchetype.class);
        for (var archetype : RoleArchetype.values()) {
            indexed.put(archetype, content.allRoles().stream().filter(role -> role.archetype() == archetype
                && configuration.possibleRoleIds().contains(role.id())).sorted(Comparator.comparing(RoleDefinition::id)).toList());
        }
        indexedRoles = indexed;
    }

    private RosterPlan cached(List<RoleDefinition> selected, String required, String excluded, boolean exact,
            java.util.function.Supplier<RosterPlan> search) {
        queries++;
        var key = new QueryKey(selected.stream().map(RoleDefinition::id).collect(java.util.stream.Collectors.toSet()),
            required, excluded, exact);
        var previous = feasibility.get(key);
        if (previous != null) {
            cacheHits++;
            return previous.orElse(null);
        }
        var result = search.get();
        feasibility.put(key, Optional.ofNullable(result));
        return result;
    }

    public RosterPlanner(ContentCatalog content) {
        this.content = content;
    }

    public RosterPlan plan(RosterConfiguration configuration, int playerCount,
            List<RoleDefinition> forcedRoles, Random random) {
        RosterPlan plan = search(configuration, playerCount, forcedRoles, null, null, random);
        if (plan == null) throw new IllegalStateException("No valid roster can be produced by the selected role pool.");
        return plan;
    }

    public Optional<RosterPlan> findAny(RosterConfiguration configuration, int playerCount) {
        return Optional.ofNullable(search(configuration, playerCount, List.of(), null, null, null));
    }

    public Optional<RosterPlan> findWithForcedRoles(RosterConfiguration configuration, int playerCount,
            List<RoleDefinition> forcedRoles) {
        return Optional.ofNullable(search(configuration, playerCount, forcedRoles, null, null, null));
    }

    public Optional<RosterPlan> findWithForcedRolesExcluding(RosterConfiguration configuration, int playerCount,
            List<RoleDefinition> forcedRoles, String excludedRoleId) {
        return Optional.ofNullable(search(configuration, playerCount, forcedRoles, null, excludedRoleId, null));
    }

    public Optional<RosterPlan> findMatching(RosterConfiguration configuration,
            List<java.util.function.Predicate<RoleDefinition>> playerConstraints) {
        return Optional.ofNullable(search(configuration, playerConstraints.size(), List.of(), null, null, null,
            playerConstraints));
    }

    public Optional<RosterPlan> findIncluding(RosterConfiguration configuration, int playerCount, String roleId) {
        Set<String> rolePool = configuration.possibleRoleIds();
        if (!rolePool.contains(roleId) || !content.roles().containsKey(roleId)) return Optional.empty();
        return Optional.ofNullable(search(configuration, playerCount, List.of(), roleId, null, null));
    }

    public Optional<RosterPlan> findIncludingExcluding(RosterConfiguration configuration, int playerCount,
            String requiredRoleId, String excludedRoleId) {
        Set<String> rolePool = configuration.possibleRoleIds();
        if (requiredRoleId.equals(excludedRoleId) || !rolePool.contains(requiredRoleId)
                || !content.roles().containsKey(requiredRoleId)) return Optional.empty();
        return Optional.ofNullable(search(configuration, playerCount, List.of(), requiredRoleId, excludedRoleId, null));
    }

    public Optional<RosterPlan> findExcluding(RosterConfiguration configuration, int playerCount, String roleId) {
        return Optional.ofNullable(search(configuration, playerCount, List.of(), null, roleId, null));
    }

    /** Whether every legal roster contains this role. Returns false if no legal roster exists. */
    public List<RosterScenario> publicScenarios(RosterConfiguration configuration, int playerCount) {
        scope(configuration, playerCount);
        long start = System.nanoTime();
        Set<String> rolePool = configuration.possibleRoleIds();
        if (configuration.publicCounts().total() != playerCount || !content.roles().keySet().containsAll(rolePool)) return List.of();
        RosterCounts base = configuration.publicCounts();
        List<RoleDefinition> modifiers = content.allRoles().stream()
            .filter(role -> rolePool.contains(role.id()) && role.rosterModifier().changesRoster())
            .sorted(Comparator.comparing(RoleDefinition::id)).toList();
        Map<ScenarioKey, RosterScenario> scenarios = new LinkedHashMap<>();
        collectPublicScenarios(configuration, playerCount, rolePool, base, modifiers, 0,
            new ArrayList<>(), scenarios);
        scenarioNanos += System.nanoTime() - start;
        return List.copyOf(scenarios.values());
    }

    private void collectPublicScenarios(RosterConfiguration configuration, int playerCount, Set<String> rolePool,
            RosterCounts base, List<RoleDefinition> modifiers, int index,
            List<RoleDefinition> selected, Map<ScenarioKey, RosterScenario> output) {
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
        RosterPlan witness = fill(configuration, playerCount, rolePool, base, selectedModifiers, null, null, null);
        if (witness == null) return;
        Set<String> canAppear = new LinkedHashSet<>();
        witness.selectedRoles().forEach(role -> canAppear.add(role.id()));
        for (String roleId : rolePool.stream().sorted().toList()) {
            if (canAppear.contains(roleId)) continue;
            RoleDefinition role = content.role(roleId);
            if (role.rosterModifier().changesRoster()) {
                if (selectedModifiers.stream().anyMatch(selected -> selected.id().equals(roleId))) canAppear.add(roleId);
            } else {
                var including = fill(configuration, playerCount, rolePool, base, selectedModifiers, roleId, null, null);
                if (including != null) including.selectedRoles().forEach(candidate -> canAppear.add(candidate.id()));
            }
        }
        Set<String> modifierIds = selectedModifiers.stream().map(RoleDefinition::id)
            .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        ScenarioKey key = new ScenarioKey(witness.actualCounts(), Set.copyOf(modifierIds));
        output.put(key, new RosterScenario(witness.actualCounts(), modifierIds, canAppear));
    }

    private RosterPlan search(RosterConfiguration configuration, int playerCount,
            List<RoleDefinition> forcedRoles, String requiredRoleId, String excludedRoleId, Random random) {
        return search(configuration, playerCount, forcedRoles, requiredRoleId, excludedRoleId, random, List.of());
    }

    private RosterPlan search(RosterConfiguration configuration, int playerCount,
            List<RoleDefinition> forcedRoles, String requiredRoleId, String excludedRoleId, Random random,
            List<java.util.function.Predicate<RoleDefinition>> playerConstraints) {
        scope(configuration, playerCount);
        if (forcedRoles.stream().anyMatch(role -> !role.equals(content.roles().get(role.id()))
                || !configuration.possibleRoleIds().contains(role.id()))
                || forcedRoles.stream().map(RoleDefinition::id).distinct().count() != forcedRoles.size()) {
            throw new IllegalArgumentException("Invalid forced roles");
        }
        if (random == null && playerConstraints.isEmpty()) {
            return cached(forcedRoles, requiredRoleId, excludedRoleId, false, () -> searchUncached(configuration,
                playerCount, forcedRoles, requiredRoleId, excludedRoleId, null, playerConstraints));
        }
        return searchUncached(configuration, playerCount, forcedRoles, requiredRoleId, excludedRoleId, random, playerConstraints);
    }

    private RosterPlan searchUncached(RosterConfiguration configuration, int playerCount,
            List<RoleDefinition> forcedRoles, String requiredRoleId, String excludedRoleId, Random random,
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
        List<RoleDefinition> modifiers = new ArrayList<>(content.allRoles().stream()
            .filter(role -> rolePool.contains(role.id()) && role.rosterModifier().changesRoster())
            .filter(role -> !forcedIds.contains(role.id()) && !role.id().equals(excludedRoleId))
            .sorted(Comparator.comparing(RoleDefinition::id)).toList());
        if (random != null) Collections.shuffle(modifiers, random);
        return chooseModifiers(configuration, playerCount, rolePool, base,
            modifiers, 0, new ArrayList<>(forcedRoles), requiredRoleId, excludedRoleId, random, playerConstraints);
    }

    private RosterPlan chooseModifiers(RosterConfiguration configuration, int playerCount, Set<String> rolePool,
            RosterCounts base, List<RoleDefinition> modifiers, int index,
            List<RoleDefinition> selected, String requiredRoleId, String excludedRoleId, Random random,
            List<java.util.function.Predicate<RoleDefinition>> playerConstraints) {
        if (index == modifiers.size()) return fill(configuration, playerCount, rolePool, base, selected,
            requiredRoleId, excludedRoleId, random, playerConstraints);
        RoleDefinition role = modifiers.get(index);
        boolean includeFirst = random == null || random.nextBoolean();
        for (int attempt = 0; attempt < 2; attempt++) {
            boolean include = attempt == 0 ? includeFirst : !includeFirst;
            if (include) {
                selected.add(role);
                RosterPlan plan = chooseModifiers(configuration, playerCount, rolePool, base,
                    modifiers, index + 1, selected, requiredRoleId, excludedRoleId, random, playerConstraints);
                selected.removeLast();
                if (plan != null) return plan;
            } else {
                RosterPlan plan = chooseModifiers(configuration, playerCount, rolePool, base,
                    modifiers, index + 1, selected, requiredRoleId, excludedRoleId, random, playerConstraints);
                if (plan != null) return plan;
            }
        }
        return null;
    }

    private RosterPlan fill(RosterConfiguration configuration, int playerCount, Set<String> rolePool,
            RosterCounts base, List<RoleDefinition> modifiersSelected,
            String requiredRoleId, String excludedRoleId, Random random) {
        return fill(configuration, playerCount, rolePool, base, modifiersSelected, requiredRoleId, excludedRoleId,
            random, List.of());
    }

    private RosterPlan fill(RosterConfiguration configuration, int playerCount, Set<String> rolePool,
            RosterCounts base, List<RoleDefinition> modifiersSelected,
            String requiredRoleId, String excludedRoleId, Random random,
            List<java.util.function.Predicate<RoleDefinition>> playerConstraints) {
        scope(configuration, playerCount);
        if (random == null && playerConstraints.isEmpty()) {
            return cached(modifiersSelected, requiredRoleId, excludedRoleId, true, () -> fillUncached(configuration,
                playerCount, rolePool, base, modifiersSelected, requiredRoleId, excludedRoleId, null, playerConstraints));
        }
        return fillUncached(configuration, playerCount, rolePool, base, modifiersSelected, requiredRoleId, excludedRoleId,
            random, playerConstraints);
    }

    private RosterPlan fillUncached(RosterConfiguration configuration, int playerCount, Set<String> rolePool,
            RosterCounts base, List<RoleDefinition> modifiersSelected,
            String requiredRoleId, String excludedRoleId, Random random,
            List<java.util.function.Predicate<RoleDefinition>> playerConstraints) {
        fillCalls++;
        RosterCounts actual = base;
        for (RoleDefinition role : modifiersSelected.stream().sorted(Comparator.comparing(RoleDefinition::id)).toList()) {
            if (role.rosterModifier().changesRoster()) actual = role.rosterModifier().modify(actual);
        }
        if (actual.villagers() < 0 || actual.burdeners() < 0 || actual.accomplices() < 0
                || actual.instigators() < 0 || actual.total() != playerCount || modifiersSelected.stream()
                .anyMatch(role -> role.id().equals(excludedRoleId))) return null;
        if (requiredRoleId != null && content.role(requiredRoleId).rosterModifier().changesRoster()
                && modifiersSelected.stream().noneMatch(role -> role.id().equals(requiredRoleId))) return null;
        List<RoleDefinition> selected = new ArrayList<>(modifiersSelected);
        List<List<RoleDefinition>> candidatesByArchetype = new ArrayList<>();
        for (RoleArchetype archetype : RoleArchetype.values()) {
            int missing = actual.get(archetype) - (int) selected.stream()
                .filter(role -> role.archetype() == archetype).count();
            if (missing < 0) return null;
            List<RoleDefinition> candidates = new ArrayList<>(indexedRoles.get(archetype).stream()
                .filter(role -> !role.rosterModifier().changesRoster() && !selected.contains(role)
                    && !role.id().equals(excludedRoleId))
                .sorted(Comparator.comparing(RoleDefinition::id))
                .toList());
            if (random != null) Collections.shuffle(candidates, random);
            if (candidates.size() < missing) return null;
            candidatesByArchetype.add(candidates);
        }
        if (requiredRoleId != null && selected.stream().noneMatch(role -> role.id().equals(requiredRoleId))) {
            RoleDefinition required = content.roles().get(requiredRoleId);
            if (required == null || actual.get(required.archetype()) == selected.stream()
                    .filter(role -> role.archetype() == required.archetype()).count()
                    || candidatesByArchetype.get(required.archetype().ordinal()).stream()
                        .noneMatch(role -> role.id().equals(requiredRoleId))) return null;
            selected.add(required);
            candidatesByArchetype.get(required.archetype().ordinal()).remove(required);
        }
        long goodVillagers = rolePool.stream().map(content::role)
            .filter(role -> role.archetype() == RoleArchetype.VILLAGER && role.team() == Team.GOOD).count();
        long selectedVillagers = selected.stream().filter(role -> role.archetype() == RoleArchetype.VILLAGER).count();
        long selectedGoodVillagers = selected.stream()
            .filter(role -> role.archetype() == RoleArchetype.VILLAGER && role.team() == Team.GOOD).count();
        long otherVillagers = candidatesByArchetype.get(RoleArchetype.VILLAGER.ordinal()).stream()
            .filter(role -> role.team() != Team.GOOD).count();
        long minimumGoodVillagers = selectedGoodVillagers
            + Math.max(0, actual.villagers() - selectedVillagers - otherVillagers);
        long instigatorRequirement = actual.instigators() > 0
            ? net.methanium.veiled.game.core.CoreRoleParameters.INSTIGATOR_SAFE_CLAIM_COUNT : 0;
        long drunkRequirement = selected.stream().anyMatch(role -> role.id().equals("drunk")) ? 1L : 0L;
        long requiredAbsentVillagers = drunkRequirement + instigatorRequirement;
        if (goodVillagers - minimumGoodVillagers < requiredAbsentVillagers) return null;
        var possibleRoles = new ArrayList<>(selected);
        for (RoleArchetype archetype : RoleArchetype.values()) {
            if (actual.get(archetype) > selected.stream().filter(role -> role.archetype() == archetype).count()) {
                possibleRoles.addAll(candidatesByArchetype.get(archetype.ordinal()));
            }
        }
        var possibleRoster = new RoleRoster(Map.of(), possibleRoles, actual);
        for (RoleDefinition role : selected) {
            var context = new RoleSetupConstraintContext(role, configuration, possibleRoster, content);
            if (role.setupConstraints().stream().anyMatch(constraint -> !constraint.canComplete(context))) return null;
        }
        return chooseRoles(configuration, rolePool, actual, selected, candidatesByArchetype,
            requiredRoleId, 0, 0, playerConstraints);
    }

    private RosterPlan chooseRoles(RosterConfiguration configuration, Set<String> rolePool, RosterCounts actual,
            List<RoleDefinition> selected, List<List<RoleDefinition>> candidatesByArchetype,
            String requiredRoleId, int archetypeIndex, int candidateIndex,
            List<java.util.function.Predicate<RoleDefinition>> playerConstraints) {
        searchNodes++;
        var possible = new ArrayList<>(selected);
        for (int index = archetypeIndex; index < candidatesByArchetype.size(); index++) {
            var archetype = RoleArchetype.values()[index];
            int missing = actual.get(archetype) - (int) selected.stream().filter(role -> role.archetype() == archetype).count();
            var remaining = candidatesByArchetype.get(index).subList(index == archetypeIndex ? candidateIndex : 0,
                candidatesByArchetype.get(index).size());
            if (missing < 0 || remaining.size() < missing) return null;
            if (missing > 0) possible.addAll(remaining);
        }
        var possibleRoster = new RoleRoster(Map.of(), possible, actual);
        for (var role : selected) {
            var context = new RoleSetupConstraintContext(role, configuration, possibleRoster, content);
            if (role.setupConstraints().stream().anyMatch(constraint -> !constraint.canComplete(context))) return null;
        }
        if (!playerConstraints.isEmpty()) {
            var available = new ArrayList<List<RoleDefinition>>();
            selected.forEach(role -> available.add(List.of(role)));
            for (int index = archetypeIndex; index < candidatesByArchetype.size(); index++) {
                RoleArchetype archetype = RoleArchetype.values()[index];
                int missing = actual.get(archetype) - (int) selected.stream().filter(role -> role.archetype() == archetype).count();
                var candidates = candidatesByArchetype.get(index).subList(index == archetypeIndex ? candidateIndex : 0,
                    candidatesByArchetype.get(index).size());
                if (candidates.size() < missing) return null;
                for (int slot = 0; slot < missing; slot++) available.add(candidates);
            }
            if (!canAssign(available, playerConstraints)) return null;
        }
        if (archetypeIndex == RoleArchetype.values().length) {
            if ((requiredRoleId == null || selected.stream().anyMatch(role -> role.id().equals(requiredRoleId)))
                    && RosterPreflight.validate(configuration, new RoleRoster(java.util.Map.of(), selected, actual),
                    content).isEmpty()) return new RosterPlan(selected, actual);
            return null;
        }
        RoleArchetype archetype = RoleArchetype.values()[archetypeIndex];
        int missing = actual.get(archetype) - (int) selected.stream()
            .filter(role -> role.archetype() == archetype).count();
        if (missing == 0) return chooseRoles(configuration, rolePool, actual, selected,
            candidatesByArchetype, requiredRoleId, archetypeIndex + 1, 0, playerConstraints);
        List<RoleDefinition> candidates = candidatesByArchetype.get(archetypeIndex);
        for (int index = candidateIndex; index <= candidates.size() - missing; index++) {
            selected.add(candidates.get(index));
            RosterPlan plan = chooseRoles(configuration, rolePool, actual, selected,
                candidatesByArchetype, requiredRoleId, archetypeIndex, index + 1, playerConstraints);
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
