package net.methanium.veiled.game.role;

import java.util.ArrayList;
import java.util.Collections;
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
    private final RosterPlanner planner;

    public RosterAllocator() {
        this(ContentCatalog.fromRegistries());
    }

    public RosterAllocator(ContentCatalog content) {
        this(content, new RosterPlanner(content));
    }

    public RosterAllocator(ContentCatalog content, RosterPlanner planner) {
        this.content = content;
        this.planner = planner;
    }

    @Deprecated
    public RoleRoster allocate(List<UUID> playerIds, ArchetypePreset preset, Set<String> roles,
            List<RoleDefinition> forcedRoles, Random random) {
        return allocate(playerIds, new RosterConfiguration(preset.countsFor(playerIds.size()), roles), forcedRoles, random);
    }

    @Deprecated
    public RoleRoster allocate(List<UUID> playerIds, ArchetypePreset preset,
            List<RoleDefinition> forcedRoles, Random random) {
        return allocate(playerIds, preset, content.possibleRoleIds(toRosterPreset(preset)), forcedRoles, random);
    }

    private static net.methanium.veiled.config.RosterPreset toRosterPreset(ArchetypePreset preset) {
        return new net.methanium.veiled.config.RosterPreset(preset.id(), preset.mode(), preset.countsByPlayerCount(),
            preset.explicitRoleIds(), preset.minimumStability());
    }

    public RoleRoster allocate(List<UUID> playerIds, RosterConfiguration configuration,
            List<RoleDefinition> forcedRoles, Random random) {
        if (Set.copyOf(playerIds).size() != playerIds.size()) {
            throw new IllegalArgumentException("Player IDs must be unique");
        }
        RosterPlan plan = planner.plan(configuration, playerIds.size(), forcedRoles, random);
        List<RoleDefinition> selected = new ArrayList<>(plan.selectedRoles());
        Collections.shuffle(selected, random);
        List<UUID> shuffledPlayers = new ArrayList<>(playerIds);
        Collections.shuffle(shuffledPlayers, random);
        Map<UUID, RoleDefinition> assignments = new LinkedHashMap<>();
        for (int i = 0; i < shuffledPlayers.size(); i++) assignments.put(shuffledPlayers.get(i), selected.get(i));
        return new RoleRoster(Map.copyOf(assignments), List.copyOf(selected), plan.actualCounts());
    }
}
