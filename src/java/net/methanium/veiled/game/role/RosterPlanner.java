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

import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.game.ContentCatalog;

/** Finds a complete, claim-safe roster before players are assigned roles. */
public final class RosterPlanner {
    private record ScenarioKey(RosterCounts counts, Set<String> modifiers) {}

    private final ContentCatalog content;

    public RosterPlanner(ContentCatalog content) {
        this.content = content;
    }

    public RosterPlan plan(ArchetypePreset preset, int playerCount, Set<String> rolePool,
            List<RoleDefinition> forcedRoles, Random random) {
        RosterPlan plan = search(preset, playerCount, rolePool, forcedRoles, null, null, random);
        if (plan == null) throw new IllegalStateException("No valid roster can be produced by the selected role pool.");
        return plan;
    }

    public Optional<RosterPlan> findAny(ArchetypePreset preset, int playerCount, Set<String> rolePool) {
        return Optional.ofNullable(search(preset, playerCount, rolePool, List.of(), null, null, null));
    }

    public Optional<RosterPlan> findIncluding(ArchetypePreset preset, int playerCount,
            Set<String> rolePool, String roleId) {
        if (!rolePool.contains(roleId) || !content.roles().containsKey(roleId)) return Optional.empty();
        return Optional.ofNullable(search(preset, playerCount, rolePool, List.of(), roleId, null, null));
    }

    public Optional<RosterPlan> findExcluding(ArchetypePreset preset, int playerCount,
            Set<String> rolePool, String roleId) {
        return Optional.ofNullable(search(preset, playerCount, rolePool, List.of(), null, roleId, null));
    }

    public boolean roleCanBePresent(ArchetypePreset preset, int playerCount, Set<String> rolePool, String roleId) {
        return findIncluding(preset, playerCount, rolePool, roleId).isPresent();
    }

    /** Whether every legal roster contains this role. Returns false if no legal roster exists. */
    public boolean roleIsGuaranteed(ArchetypePreset preset, int playerCount, Set<String> rolePool, String roleId) {
        return roleCanBePresent(preset, playerCount, rolePool, roleId)
            && findExcluding(preset, playerCount, rolePool, roleId).isEmpty();
    }

    public List<RosterScenario> publicScenarios(ArchetypePreset preset, int playerCount, Set<String> rolePool) {
        if (!preset.supports(playerCount) || !content.roles().keySet().containsAll(rolePool)) return List.of();
        RosterCounts base = preset.countsFor(playerCount);
        List<RoleDefinition> modifiers = content.allRoles().stream()
            .filter(role -> rolePool.contains(role.id()) && role.rosterModifier().changesRoster())
            .sorted(Comparator.comparing(RoleDefinition::id)).toList();
        Map<ScenarioKey, RosterScenario> scenarios = new LinkedHashMap<>();
        collectPublicScenarios(preset, playerCount, rolePool, base, modifiers, 0,
            new ArrayList<>(), scenarios);
        return List.copyOf(scenarios.values());
    }

    private void collectPublicScenarios(ArchetypePreset preset, int playerCount, Set<String> rolePool,
            RosterCounts base, List<RoleDefinition> modifiers, int index,
            List<RoleDefinition> selected, Map<ScenarioKey, RosterScenario> output) {
        if (index == modifiers.size()) {
            addPublicScenarioIfLegal(preset, playerCount, rolePool, base, selected, output);
            return;
        }
        collectPublicScenarios(preset, playerCount, rolePool, base, modifiers, index + 1, selected, output);
        selected.add(modifiers.get(index));
        collectPublicScenarios(preset, playerCount, rolePool, base, modifiers, index + 1, selected, output);
        selected.removeLast();
    }

    private void addPublicScenarioIfLegal(ArchetypePreset preset, int playerCount, Set<String> rolePool,
            RosterCounts base, List<RoleDefinition> selectedModifiers,
            Map<ScenarioKey, RosterScenario> output) {
        RosterPlan witness = fill(preset, playerCount, rolePool, base, selectedModifiers, null, null, null);
        if (witness == null) return;
        Set<String> canAppear = new LinkedHashSet<>();
        for (String roleId : rolePool.stream().sorted().toList()) {
            RoleDefinition role = content.role(roleId);
            if (role.rosterModifier().changesRoster()) {
                if (selectedModifiers.stream().anyMatch(selected -> selected.id().equals(roleId))) canAppear.add(roleId);
            } else if (fill(preset, playerCount, rolePool, base, selectedModifiers, roleId, null, null) != null) {
                canAppear.add(roleId);
            }
        }
        Set<String> modifierIds = selectedModifiers.stream().map(RoleDefinition::id)
            .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        ScenarioKey key = new ScenarioKey(witness.actualCounts(), Set.copyOf(modifierIds));
        output.put(key, new RosterScenario(witness.actualCounts(), modifierIds, canAppear));
    }

    private RosterPlan search(ArchetypePreset preset, int playerCount, Set<String> rolePool,
            List<RoleDefinition> forcedRoles, String requiredRoleId, String excludedRoleId, Random random) {
        if (!preset.supports(playerCount) || !content.roles().keySet().containsAll(rolePool)) return null;
        RosterCounts base = preset.countsFor(playerCount);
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
        return chooseModifiers(preset, playerCount, rolePool, base,
            modifiers, 0, new ArrayList<>(forcedRoles), requiredRoleId, excludedRoleId, random);
    }

    private RosterPlan chooseModifiers(ArchetypePreset preset, int playerCount, Set<String> rolePool,
            RosterCounts base, List<RoleDefinition> modifiers, int index,
            List<RoleDefinition> selected, String requiredRoleId, String excludedRoleId, Random random) {
        if (index == modifiers.size()) return fill(preset, playerCount, rolePool, base, selected,
            requiredRoleId, excludedRoleId, random);
        RoleDefinition role = modifiers.get(index);
        boolean includeFirst = random == null || random.nextBoolean();
        for (int attempt = 0; attempt < 2; attempt++) {
            boolean include = attempt == 0 ? includeFirst : !includeFirst;
            if (include) {
                selected.add(role);
                RosterPlan plan = chooseModifiers(preset, playerCount, rolePool, base,
                    modifiers, index + 1, selected, requiredRoleId, excludedRoleId, random);
                selected.removeLast();
                if (plan != null) return plan;
            } else {
                RosterPlan plan = chooseModifiers(preset, playerCount, rolePool, base,
                    modifiers, index + 1, selected, requiredRoleId, excludedRoleId, random);
                if (plan != null) return plan;
            }
        }
        return null;
    }

    private RosterPlan fill(ArchetypePreset preset, int playerCount, Set<String> rolePool,
            RosterCounts base, List<RoleDefinition> modifiersSelected,
            String requiredRoleId, String excludedRoleId, Random random) {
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
            List<RoleDefinition> candidates = new ArrayList<>(content.allRoles().stream()
                .filter(role -> rolePool.contains(role.id()) && role.archetype() == archetype)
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
        }
        return chooseRoles(preset, rolePool, actual, selected, candidatesByArchetype,
            requiredRoleId, 0, 0);
    }

    private RosterPlan chooseRoles(ArchetypePreset preset, Set<String> rolePool, RosterCounts actual,
            List<RoleDefinition> selected, List<List<RoleDefinition>> candidatesByArchetype,
            String requiredRoleId, int archetypeIndex, int candidateIndex) {
        if (archetypeIndex == RoleArchetype.values().length) {
            if ((requiredRoleId == null || selected.stream().anyMatch(role -> role.id().equals(requiredRoleId)))
                    && RosterPreflight.validate(preset, new RoleRoster(java.util.Map.of(), selected, actual),
                    rolePool, content).isEmpty()) return new RosterPlan(selected, actual);
            return null;
        }
        RoleArchetype archetype = RoleArchetype.values()[archetypeIndex];
        int missing = actual.get(archetype) - (int) selected.stream()
            .filter(role -> role.archetype() == archetype).count();
        if (missing == 0) return chooseRoles(preset, rolePool, actual, selected,
            candidatesByArchetype, requiredRoleId, archetypeIndex + 1, 0);
        List<RoleDefinition> candidates = candidatesByArchetype.get(archetypeIndex);
        for (int index = candidateIndex; index <= candidates.size() - missing; index++) {
            selected.add(candidates.get(index));
            RosterPlan plan = chooseRoles(preset, rolePool, actual, selected,
                candidatesByArchetype, requiredRoleId, archetypeIndex, index + 1);
            selected.removeLast();
            if (plan != null) return plan;
        }
        return null;
    }
}
