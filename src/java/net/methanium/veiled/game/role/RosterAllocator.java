package net.methanium.veiled.game.role;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.ContentCatalog;

public final class RosterAllocator {
    private final RosterSampler sampler;

    public RosterAllocator() {
        this(ContentCatalog.fromRegistries());
    }

    public RosterAllocator(ContentCatalog content) {
        this(content, new RosterPlanner(content));
    }

    public RosterAllocator(ContentCatalog content, RosterPlanner planner) {
        this.sampler = new RosterSampler(content, planner);
    }

    public RoleRoster allocate(List<UUID> playerIds, RosterConfiguration configuration,
            List<RoleDefinition> forcedRoles, Random random) {
        return allocate(playerIds, configuration, forcedRoles, RosterSamplingRules.unrestricted(), random);
    }

    public RoleRoster allocate(List<UUID> playerIds, RosterConfiguration configuration,
            List<RoleDefinition> forcedRoles, RosterSamplingRules rules, Random random) {
        if (rules == null) rules = RosterSamplingRules.unrestricted();
        if (Set.copyOf(playerIds).size() != playerIds.size()) {
            throw new IllegalArgumentException("Player IDs must be unique");
        }
        sampler.calibrate(configuration, playerIds.size(), forcedRoles, rules);
        RosterPlan plan = sampler.sample(configuration, playerIds.size(), forcedRoles, rules, random);
        List<RoleDefinition> selected = new ArrayList<>(plan.selectedRoles());
        Collections.shuffle(selected, random);
        List<UUID> shuffledPlayers = new ArrayList<>(playerIds);
        Collections.shuffle(shuffledPlayers, random);
        Map<UUID, RoleDefinition> assignments = new LinkedHashMap<>();
        for (int i = 0; i < shuffledPlayers.size(); i++) assignments.put(shuffledPlayers.get(i), selected.get(i));
        return new RoleRoster(Map.copyOf(assignments), List.copyOf(selected), plan.actualCounts());
    }
}
