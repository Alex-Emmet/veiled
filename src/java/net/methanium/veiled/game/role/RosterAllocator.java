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

public final class RosterAllocator {
    public RoleRoster allocate(List<UUID> playerIds, ArchetypePreset preset,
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
            addCandidates(selected, selectedIds, preset, archetype, missing, random, true);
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

        reconcile(selected, selectedIds, preset, actual, random);
        if (selected.size() != playerIds.size()) throw new IllegalStateException("Role count does not match player count");
        Collections.shuffle(selected, random);
        List<UUID> shuffledPlayers = new ArrayList<>(playerIds);
        Collections.shuffle(shuffledPlayers, random);
        Map<UUID, RoleDefinition> assignments = new LinkedHashMap<>();
        for (int i = 0; i < shuffledPlayers.size(); i++) assignments.put(shuffledPlayers.get(i), selected.get(i));
        return new RoleRoster(Map.copyOf(assignments), List.copyOf(selected), actual);
    }

    private void reconcile(List<RoleDefinition> selected, Set<String> selectedIds,
            ArchetypePreset preset, RosterCounts target, Random random) {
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
                addCandidates(selected, selectedIds, preset, archetype, -difference, random, false);
            }
        }
    }

    private void addCandidates(List<RoleDefinition> selected, Set<String> selectedIds,
            ArchetypePreset preset, RoleArchetype archetype, int amount, Random random,
            boolean allowModifiers) {
        List<RoleDefinition> candidates = RoleRegistry.all().stream()
            .filter(role -> role.archetype() == archetype)
            .filter(role -> preset.possibleRoleIds().contains(role.id()))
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

    public List<RoleDefinition> generateInstigatorSafeClaims(ArchetypePreset preset,
            RoleRoster roster, int count, Random random) {
        List<RoleDefinition> candidates = RoleRegistry.all().stream()
            .filter(role -> role.team() == Team.GOOD)
            .filter(role -> role.archetype() == RoleArchetype.VILLAGER)
            .filter(role -> preset.possibleRoleIds().contains(role.id()))
            .filter(role -> !roster.containsRole(role.id()))
            .collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        if (candidates.size() < count) throw new IllegalStateException(
            "Preset cannot provide " + count + " Instigator safe claims");
        Collections.shuffle(candidates, random);
        return candidates.subList(0, count);
    }
}
