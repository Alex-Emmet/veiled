package net.methanium.veiled.client.atmosphere;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

public final class RendererOptionPolicy {
    private static final String LPV = "VEILED_LPV";
    private static final String REPLACE = "VEILED_LPV_REPLACE";
    private static final String DIRECT = "VEILED_DIRECT_BLOCK_LIGHTS";
    private static final String ACTOR_SHADOWS = "VEILED_ACTOR_SHADOWS";
    private static final String COLORED_CELESTIAL = "VEILED_COLORED_CELESTIAL_SHADOWS";
    private static final String REFLECTIONS = "VEILED_REFLECTIONS";
    private static final String REFLECTION_DENOISE = "VEILED_REFLECTION_DENOISE";
    private static final String PERSISTENCE = "VISUAL_PERSISTENCE";
    private static final String TAA = "VEILED_TAA";
    private static final String LAYERED = "VEILED_LAYERED_ATMOSPHERE";
    private static final String FOG_VOLUME = "VEILED_FOG_VOLUME";
    private static final String WATER_REFRACTION = "VEILED_WATER_REFRACTION";
    private static final String ACTOR_AMBIENT_OCCLUSION = "VEILED_ACTOR_AMBIENT_OCCLUSION";

    public static Decision resolve(Map<String, Boolean> requested, String bridgeFailure, String lpvFailure,
            boolean perBufferBlending) {
        return resolve(requested, bridgeFailure, lpvFailure, perBufferBlending, "optical scene adapter unavailable");
    }

    public static Decision resolve(Map<String, Boolean> requested, String bridgeFailure, String lpvFailure,
            boolean perBufferBlending, String directFailure) {
        return resolve(requested, bridgeFailure, lpvFailure, perBufferBlending, directFailure, null, null, null);
    }

    public static Decision resolve(Map<String, Boolean> requested, String bridgeFailure, String lpvFailure,
            boolean perBufferBlending, String directFailure, String actorFailure, String reflectionFailure,
            String coloredCelestialFailure) {
        return resolve(requested, bridgeFailure, lpvFailure, perBufferBlending, directFailure, actorFailure,
            reflectionFailure, coloredCelestialFailure, null, null, null);
    }

    public static Decision resolve(Map<String, Boolean> requested, String bridgeFailure, String lpvFailure,
            boolean perBufferBlending, String directFailure, String actorFailure, String reflectionFailure,
            String coloredCelestialFailure, String denoiseFailure, String fogVolumeFailure, String waterRefractionFailure) {
        Map<String, String> disabled = new LinkedHashMap<>();
        for (String option : new String[]{LPV, REPLACE, DIRECT, ACTOR_SHADOWS, REFLECTIONS, COLORED_CELESTIAL, TAA,
                LAYERED, PERSISTENCE, REFLECTION_DENOISE, FOG_VOLUME, WATER_REFRACTION, ACTOR_AMBIENT_OCCLUSION}) {
            if (!Boolean.TRUE.equals(requested.get(option))) continue;

            String reason = bridgeFailure;
            if (reason == null) {
                reason = switch (option) {
                    case LPV -> lpvFailure;
                    case REPLACE -> "legacy LPV intensity replacement removed";
                    case DIRECT -> Boolean.TRUE.equals(requested.get(LPV))
                        ? (lpvFailure != null ? lpvFailure : directFailure) : "direct lighting requires LPV";
                    case ACTOR_SHADOWS, REFLECTIONS -> {
                        if (!Boolean.TRUE.equals(requested.get(DIRECT))) yield "requires traced terrain";
                        String terrainFailure = disabled.get(DIRECT);
                        yield terrainFailure != null ? terrainFailure
                            : option.equals(ACTOR_SHADOWS) ? actorFailure : reflectionFailure;
                    }
                    case REFLECTION_DENOISE -> {
                        if (!Boolean.TRUE.equals(requested.get(REFLECTIONS)) || !Boolean.TRUE.equals(requested.get(TAA)))
                            yield "reflection reconstruction requires reflections and TAA";
                        if (disabled.containsKey(REFLECTIONS)) yield disabled.get(REFLECTIONS);
                        yield disabled.getOrDefault(TAA, denoiseFailure);
                    }
                    case FOG_VOLUME -> {
                        if (!Boolean.TRUE.equals(requested.get("VEILED_FOG")) || !Boolean.TRUE.equals(requested.get(LAYERED)))
                            yield "fog volume requires fog and layered atmosphere";
                        yield disabled.getOrDefault(LAYERED, fogVolumeFailure);
                    }
                    case WATER_REFRACTION -> {
                        if (!Boolean.TRUE.equals(requested.get(REFLECTIONS)) || !Boolean.TRUE.equals(requested.get(LAYERED))) {
                            yield "water refraction requires reflections and layered atmosphere";
                        }
                        if (disabled.containsKey(REFLECTIONS)) yield disabled.get(REFLECTIONS);
                        yield disabled.getOrDefault(LAYERED, waterRefractionFailure);
                    }
                    case COLORED_CELESTIAL -> coloredCelestialFailure;
                    case TAA, LAYERED, PERSISTENCE, ACTOR_AMBIENT_OCCLUSION ->
                        perBufferBlending ? null : "Iris per-buffer blending unavailable";
                    default -> throw new IllegalArgumentException(option);
                };
            }
            if (reason != null) disabled.put(option, reason);
        }
        Map<String, Boolean> effective = new HashMap<>(requested);
        disabled.keySet().forEach(option -> effective.put(option, false));
        return new Decision(Map.copyOf(requested), Map.copyOf(effective), Map.copyOf(disabled));
    }

    public record Decision(Map<String, Boolean> requested, Map<String, Boolean> effective,
            Map<String, String> disabled) {
        public Map<String, String> apply(Map<String, String> overrides) {
            if (disabled.isEmpty()) return overrides;
            var corrected = new HashMap<>(overrides);
            disabled.keySet().forEach(option -> corrected.put(option, "false"));
            return corrected;
        }
    }

    private RendererOptionPolicy() {
    }
}
