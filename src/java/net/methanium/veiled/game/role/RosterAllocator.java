package net.methanium.veiled.game.role;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.game.ContentCatalog;

public final class RosterAllocator {
    private final ContentCatalog content;

    public RosterAllocator() {
        this(ContentCatalog.fromRegistries());
    }

    public RosterAllocator(ContentCatalog content) {
        this.content = content;
    }

    public RoleRoster allocate(List<UUID> playerIds, ArchetypePreset preset,
            List<RoleDefinition> forcedRoles, Random random) {
        return allocate(playerIds, preset, content.possibleRoleIds(preset), forcedRoles, random);
    }

    public RoleRoster allocate(List<UUID> playerIds, ArchetypePreset preset, Set<String> rolePool,
            List<RoleDefinition> forcedRoles, Random random) {
        RosterCounts publicCounts = preset.countsFor(playerIds.size());
        List<RoleDefinition> selected = new ArrayList<>();
        Set<String> selectedIds = new HashSet<>();
        for (RoleDefinition role : forcedRoles) {
            if (!selectedIds.add(role.id())) throw new IllegalStateException("Role selected twice");
            selected.add(role);
        }

        for (RoleArchetype archetype : RoleArchetype.values()) {
            int missing = publicCounts.get(archetype) - (int) selected.stream()
                .filter(role -> role.archetype() == archetype).count();
            if (missing < 0) throw new IllegalStateException("Too many roles for " + archetype);
            addCandidates(selected, selectedIds, rolePool, archetype, missing, random, true);
        }

        RosterCounts actual = publicCounts;
        for (RoleDefinition role : selected) {
            if (role.rosterModifier().changesRoster()) actual = role.rosterModifier().modify(actual);
        }
        if (actual.villagers() < 0 || actual.burdeners() < 0
                || actual.accomplices() < 0 || actual.instigators() < 0) {
            throw new IllegalStateException("Roster modifier produced negative role count");
        }
        if (actual.total() != playerIds.size()) {
            throw new IllegalStateException("Roster modifier changed total player count");
        }

        reconcile(selected, selectedIds, rolePool, actual, random);
        if (selected.size() != playerIds.size()) throw new IllegalStateException("Role count does not match player count");
        Collections.shuffle(selected, random);
        List<UUID> shuffledPlayers = new ArrayList<>(playerIds);
        Collections.shuffle(shuffledPlayers, random);
        Map<UUID, RoleDefinition> assignments = new LinkedHashMap<>();
        for (int i = 0; i < shuffledPlayers.size(); i++) assignments.put(shuffledPlayers.get(i), selected.get(i));
        return new RoleRoster(Map.copyOf(assignments), List.copyOf(selected), actual);
    }

    private void reconcile(List<RoleDefinition> selected, Set<String> selectedIds,
            Set<String> rolePool, RosterCounts target, Random random) {
        for (RoleArchetype archetype : RoleArchetype.values()) {
            List<RoleDefinition> current = selected.stream()
                .filter(role -> role.archetype() == archetype).toList();
            int difference = current.size() - target.get(archetype);
            if (difference > 0) {
                List<RoleDefinition> removable = new ArrayList<>(current.stream()
                    .filter(role -> !role.rosterModifier().changesRoster()).toList());
                Collections.shuffle(removable, random);
                if (removable.size() < difference) throw new IllegalStateException("Cannot reconcile " + archetype);
                for (int i = 0; i < difference; i++) {
                    RoleDefinition role = removable.get(i);
                    selected.remove(role);
                    selectedIds.remove(role.id());
                }
            } else if (difference < 0) {
                addCandidates(selected, selectedIds, rolePool, archetype, -difference, random, false);
            }
        }
    }

    private void addCandidates(List<RoleDefinition> selected, Set<String> selectedIds,
            Set<String> rolePool, RoleArchetype archetype, int amount, Random random,
            boolean allowModifiers) {
        List<RoleDefinition> candidates = content.allRoles().stream()
            .filter(role -> role.archetype() == archetype)
            .filter(role -> rolePool.contains(role.id()))
            .filter(role -> !selectedIds.contains(role.id()))
            .filter(role -> allowModifiers || !role.rosterModifier().changesRoster())
            .collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        Collections.shuffle(candidates, random);
        if (candidates.size() < amount) throw new IllegalStateException("Not enough unique " + archetype + " roles");
        for (int i = 0; i < amount; i++) {
            RoleDefinition role = candidates.get(i);
            selected.add(role);
            selectedIds.add(role.id());
        }
    }

}
