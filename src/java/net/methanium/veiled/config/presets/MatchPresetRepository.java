package net.methanium.veiled.config.presets;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.google.gson.Gson;

public final class MatchPresetRepository {
    private final Path path;
    private Map<String, MatchPreset> presets = Map.of();
    private String lastLoadError;

    public MatchPresetRepository(Path path) {
        this.path = path;
        try {
            reload();
        } catch (IllegalStateException failure) {
            net.methanium.veiled.Veiled.LOGGER.error(
                "Match presets are unavailable because the initial configuration could not load", failure);
        }
    }

    public void reload() {
        try {
            if (!Files.exists(path)) {
                presets = Map.of();
                lastLoadError = null;
                return;
            }
            MatchPreset[] loaded = net.methanium.veiled.config.json.ExactIntegers.configure(new com.google.gson.GsonBuilder())
                .create().fromJson(Files.readString(path), MatchPreset[].class);
            if (loaded == null) throw new IllegalArgumentException("Match preset file must contain a JSON array");
            var next = new java.util.HashMap<String, MatchPreset>();
            for (var preset : loaded) {
                if (preset == null) throw new IllegalArgumentException("Null match preset entry");
                if (next.putIfAbsent(preset.id(), preset) != null)
                    throw new IllegalArgumentException("Duplicate match preset: " + preset.id());
            }
            presets = Map.copyOf(next);
        } catch (IOException | RuntimeException failure) {
            lastLoadError = failure.getClass().getSimpleName() + ": " + failure.getMessage();
            throw new IllegalStateException("Unable to load match presets from " + path, failure);
        }
        lastLoadError = null;
    }

    public List<MatchPreset> all() {
        return presets.values().stream().sorted(java.util.Comparator.comparing(MatchPreset::id)).toList();
    }

    public MatchPreset require(String id) {
        var preset = presets.get(id);
        if (preset == null) throw new IllegalArgumentException("Unknown match preset: " + id);
        return preset;
    }

    public boolean hasLoadError() { return lastLoadError != null; }

    public Optional<String> lastLoadError() { return Optional.ofNullable(lastLoadError); }
}
