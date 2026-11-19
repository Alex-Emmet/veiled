package net.methanium.veiled.client.voice;

import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.Files;
import net.fabricmc.loader.api.FabricLoader;

/** Client presentation settings, never hearing permissions. Restart to reload. */
public record VoiceSpatialSettings(boolean enabled, VoiceDirectionSettings direction,
        int capturePadding, int maximumSpan, int captureCellsPerTick, int maximumExpandedNodes,
        double movementThreshold, double channelIdleSeconds, double smoothingSeconds,
        double routeSwitchSeconds, double routeHysteresis, double obstructedGain,
        double attenuationFloor, double maximumGain, double closedPortalGain, double lowPassAlpha, boolean debug) {
    public VoiceSpatialSettings(boolean enabled, VoiceDirectionSettings direction, int capturePadding, int maximumSpan,
            int captureCellsPerTick, int maximumExpandedNodes, double movementThreshold, double channelIdleSeconds,
            double smoothingSeconds, double routeSwitchSeconds, double routeHysteresis, double obstructedGain,
            double attenuationFloor, double maximumGain, boolean debug) {
        this(enabled, direction, capturePadding, maximumSpan, captureCellsPerTick, maximumExpandedNodes, movementThreshold,
            channelIdleSeconds, smoothingSeconds, routeSwitchSeconds, routeHysteresis, obstructedGain, attenuationFloor,
            maximumGain, 0.3, 0.3, debug);
    }

    public VoiceSpatialSettings {
        if (direction == null || capturePadding < 1 || capturePadding > 16
                || maximumSpan < 8 || maximumSpan > 80 || captureCellsPerTick < 256 || captureCellsPerTick > 32768
                || maximumExpandedNodes < 100 || maximumExpandedNodes > 100000
                || !positive(movementThreshold) || !positive(channelIdleSeconds)
                || !positive(smoothingSeconds) || !positive(routeSwitchSeconds)
                || !Double.isFinite(routeHysteresis) || routeHysteresis < 0
                || !unit(obstructedGain) || !unit(attenuationFloor) || !positive(maximumGain)
                || !positive(closedPortalGain) || closedPortalGain > 1 || !positive(lowPassAlpha) || lowPassAlpha > 1
                || maximumGain > Float.MAX_VALUE
                || !Double.isFinite(direction.speakerFrontGain() * direction.listenerFrontGain()))
            throw new IllegalArgumentException("Invalid spatial voice settings");
    }

    private static boolean positive(double value) { return Double.isFinite(value) && value > 0; }
    private static boolean unit(double value) { return Double.isFinite(value) && value >= 0 && value <= 1; }

    public static VoiceSpatialSettings defaults() {
        return new VoiceSpatialSettings(true, new VoiceDirectionSettings(0.55, 1, 0.8, 1),
            6, 64, 8192, 16000, 0.5, 5, 0.12, 0.12, 1.5, 0.3, 0, 4, false);
    }

    public static VoiceSpatialSettings load() {
        var path = FabricLoader.getInstance().getConfigDir().resolve("veiled/voice-spatial.json");
        var gson = new GsonBuilder().setPrettyPrinting().create();
        try {
            Files.createDirectories(path.getParent());
            if (!Files.exists(path)) {
                var settings = defaults();
                Files.writeString(path, gson.toJson(settings));
                return settings;
            }
            var json = com.google.gson.JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            if (!json.has("closedPortalGain")) json.addProperty("closedPortalGain", defaults().closedPortalGain());
            if (!json.has("lowPassAlpha")) json.addProperty("lowPassAlpha", defaults().lowPassAlpha());
            return java.util.Objects.requireNonNull(gson.fromJson(json, VoiceSpatialSettings.class));
        } catch (IOException | RuntimeException exception) {
            System.getLogger(VoiceSpatialSettings.class.getName()).log(System.Logger.Level.WARNING,
                "Unable to load spatial voice settings from " + path + "; using defaults", exception);
            return defaults();
        }
    }
}
