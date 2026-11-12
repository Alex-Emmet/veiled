package net.methanium.veiled.recap.model;

import java.util.Objects;

public record RecapRole(String id, String nameKey, String timingKey, String descriptionKey, String afterDeathKey,
        net.methanium.veiled.game.role.Team defaultTeam, net.methanium.veiled.game.role.RoleArchetype archetype,
        String displayArchetype) {
    public RecapRole {
        Objects.requireNonNull(id); Objects.requireNonNull(nameKey);
        Objects.requireNonNull(timingKey); Objects.requireNonNull(descriptionKey);
        Objects.requireNonNull(defaultTeam); Objects.requireNonNull(archetype); Objects.requireNonNull(displayArchetype);
        if (!id.matches("[a-z0-9_]{1,128}")) throw new IllegalArgumentException("Invalid role ID");
        net.methanium.veiled.game.role.RoleArchetype.valueOf(displayArchetype);
        afterDeathKey = afterDeathKey == null ? "" : afterDeathKey;
    }
}
