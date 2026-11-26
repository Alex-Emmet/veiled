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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.content.ContentCatalog;

public final class RosterAllocator implements AutoCloseable {
    private final RosterCalibrationCache calibrationCache;
    private final ContentCatalog content;
    private final RosterSampler sampler;

    public RosterAllocator() {
        this(ContentCatalog.fromRegistries());
    }

    public RosterAllocator(ContentCatalog content) {
        this(content, new RosterPlanner(content));
    }

    public RosterAllocator(ContentCatalog content, RosterPlanner planner) {
        this(content, planner, () -> {});
    }

    public RosterAllocator(ContentCatalog content, RosterPlanner planner, Runnable checkCancellation) {
        this(content, planner, checkCancellation, ExactRosterStore::resident);
    }

    public RosterAllocator(ContentCatalog content, RosterPlanner planner, Runnable checkCancellation,
            java.util.function.Supplier<ExactRosterStore> exactStore) {
        this.content = java.util.Objects.requireNonNull(content);
        this.calibrationCache = new RosterCalibrationCache(content, 64);
        this.sampler = new RosterSampler(content, planner, calibrationCache, checkCancellation, exactStore);
    }

    public RoleRoster allocate(List<UUID> playerIds, RosterConfiguration configuration,
            Map<UUID, String> pinnedRoles, RosterSamplingRules rules, Random random) {
        if (pinnedRoles.isEmpty()) return allocate(playerIds, configuration, List.of(), rules, random);
        var participants = Set.copyOf(playerIds);
        if (participants.size() != playerIds.size() || !participants.containsAll(pinnedRoles.keySet()))
            throw new IllegalArgumentException("Reservations require unique participating players");
        var pins = Map.copyOf(pinnedRoles);
        var exactIds = pins.values().stream().sorted().toList();
        if (exactIds.stream().map(RoleSamplingIdentity::of).distinct().count() != exactIds.size())
            throw new IllegalArgumentException("Reserved role identities must be unique");
        var forced = exactIds.stream().map(id -> {
            var role = content.roles().get(id);
            if (role == null || !configuration.possibleRoleIds().contains(id))
                throw new IllegalArgumentException("Reserved role unavailable: " + id);
            return role;
        }).toList();
        var base = rules == null ? RosterSamplingRules.unrestricted() : rules;
        var exact = new RosterSamplingRules(roster -> base.accepts(roster)
            && exactIds.stream().allMatch(roster::containsRole), base.cacheKey().isEmpty() ? "" : base.cacheKey() + "|exact-pins:" + exactIds);
        sampler.calibrate(configuration, playerIds.size(), forced, exact);
        var plan = sampler.sample(configuration, playerIds.size(), forced, exact, random);
        var remainingRoles = new ArrayList<>(plan.selectedRoles());
        var assignments = new LinkedHashMap<UUID, RoleDefinition>();
        for (UUID player : pins.keySet().stream().sorted().toList()) {
            var role = content.role(pins.get(player));
            if (!remainingRoles.remove(role)) throw new IllegalStateException("Sampler omitted reserved role");
            assignments.put(player, role);
        }
        var remainingPlayers = new ArrayList<>(playerIds.stream().filter(id -> !pins.containsKey(id)).toList());
        Collections.shuffle(remainingPlayers, random);
        Collections.shuffle(remainingRoles, random);
        if (remainingPlayers.size() != remainingRoles.size()) throw new IllegalStateException("Assignment totals differ");
        for (int index = 0; index < remainingPlayers.size(); index++)
            assignments.put(remainingPlayers.get(index), remainingRoles.get(index));
        var result = new RoleRoster(Map.copyOf(assignments), List.copyOf(plan.selectedRoles()), plan.actualCounts());
        var errors = RosterPreflight.validateAssignments(configuration, result, content, playerIds, pins);
        if (!errors.isEmpty()) throw new IllegalStateException("Invalid pinned roster: " + errors);
        return result;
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
    @Override public void close() { calibrationCache.close(); }
}
