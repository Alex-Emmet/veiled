package net.methanium.veiled.game.content.role.roster.model;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

public record RosterConfiguration(
    RosterCounts publicCounts,
    Set<String> possibleRoleIds
) {
    public RosterConfiguration {
        Objects.requireNonNull(publicCounts, "publicCounts");
        Objects.requireNonNull(possibleRoleIds, "possibleRoleIds");
        if (publicCounts.villagers() < 0 || publicCounts.burdeners() < 0
                || publicCounts.accomplices() < 0 || publicCounts.instigators() < 0 || publicCounts.neutrals() < 0) {
            throw new IllegalArgumentException("Public archetype counts cannot be negative");
        }
        LinkedHashSet<String> normalized = RoleFamilies.expand(possibleRoleIds).stream().peek(id -> {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("Role IDs cannot be blank");
        }).sorted().collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        possibleRoleIds = Collections.unmodifiableSet(normalized);
    }

    public static RosterConfiguration empty() {
        return new RosterConfiguration(new RosterCounts(0, 0, 0, 0), Set.of());
    }

    public RosterConfiguration withCounts(RosterCounts counts) {
        return new RosterConfiguration(counts, possibleRoleIds);
    }

    public RosterConfiguration withPossibleRoleIds(Set<String> roleIds) {
        return new RosterConfiguration(publicCounts, roleIds);
    }
}
