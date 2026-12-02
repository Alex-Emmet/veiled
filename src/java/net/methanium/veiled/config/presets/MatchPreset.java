package net.methanium.veiled.config.presets;

import net.methanium.veiled.config.model.GameConfigOverrides;

import java.util.Objects;

public record MatchPreset(String id, String rosterPresetId, String mapId, GameConfigOverrides gameOverrides) {
    public MatchPreset {
        Objects.requireNonNull(id);
        Objects.requireNonNull(rosterPresetId);
        Objects.requireNonNull(gameOverrides);
        if (id.isBlank() || rosterPresetId.isBlank()) throw new IllegalArgumentException("Preset IDs must not be blank");
    }
}
