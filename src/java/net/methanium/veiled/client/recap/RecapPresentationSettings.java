package net.methanium.veiled.client.recap;

import java.time.Duration;
import java.util.Objects;

/** Client presentation choices, independent of server phase timing. */
public record RecapPresentationSettings(Duration summaryMinimumDisplay,
        Duration historyMinimumDisplay, boolean reducedMotion) {
    public static final RecapPresentationSettings DEFAULT = new RecapPresentationSettings(
        Duration.ofSeconds(5), Duration.ofSeconds(3), false);

    public RecapPresentationSettings {
        Objects.requireNonNull(summaryMinimumDisplay);
        Objects.requireNonNull(historyMinimumDisplay);
        if (summaryMinimumDisplay.isNegative() || historyMinimumDisplay.isNegative()) {
            throw new IllegalArgumentException("Negative recap display duration");
        }
    }

    /** Editable client configuration, loaded once per client launch. */
    public static RecapPresentationSettings load() {
        return load(net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("veiled/recap.json"));
    }

    static RecapPresentationSettings load(java.nio.file.Path path) {
        var gson = new com.google.gson.GsonBuilder().setPrettyPrinting().create();
        try {
            java.nio.file.Files.createDirectories(path.getParent());
            if (!java.nio.file.Files.exists(path)) {
                var defaults = new com.google.gson.JsonObject();
                defaults.addProperty("summaryMinimumSeconds", DEFAULT.summaryMinimumDisplay().toSeconds());
                defaults.addProperty("historyMinimumSeconds", DEFAULT.historyMinimumDisplay().toSeconds());
                defaults.addProperty("reducedMotion", DEFAULT.reducedMotion());
                java.nio.file.Files.writeString(path, gson.toJson(defaults));
                return DEFAULT;
            }
            var json = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(path)).getAsJsonObject();
            long summary = json.get("summaryMinimumSeconds").getAsLong();
            long history = json.get("historyMinimumSeconds").getAsLong();
            if (summary < 0 || history < 0 || summary > 3600 || history > 3600) return DEFAULT;
            return new RecapPresentationSettings(Duration.ofSeconds(summary), Duration.ofSeconds(history), json.get("reducedMotion").getAsBoolean());
        } catch (java.io.IOException | RuntimeException exception) {
            return DEFAULT;
        }
    }
}
