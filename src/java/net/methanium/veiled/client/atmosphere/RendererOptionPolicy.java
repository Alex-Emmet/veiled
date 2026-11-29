package net.methanium.veiled.client.atmosphere;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

public final class RendererOptionPolicy {
    private static final String LPV = "VEILED_LPV";
    private static final String REPLACE = "VEILED_LPV_REPLACE";
    private static final String DIRECT = "VEILED_DIRECT_BLOCK_LIGHTS";
    private static final String TAA = "VEILED_TAA";
    private static final String LAYERED = "VEILED_LAYERED_ATMOSPHERE";

    public static Decision resolve(Map<String, Boolean> requested, String bridgeFailure, String lpvFailure,
            boolean perBufferBlending) {
        Map<String, String> disabled = new LinkedHashMap<>();
        for (String option : new String[]{LPV, REPLACE, DIRECT, TAA, LAYERED}) {
            if (!Boolean.TRUE.equals(requested.get(option))) continue;

            String reason = bridgeFailure;
            if (reason == null) {
                reason = switch (option) {
                    case LPV -> lpvFailure;
                    case REPLACE -> "legacy LPV intensity replacement removed";
                    case DIRECT -> "optical baseline and secondary field have no validated client publication";
                    case TAA -> perBufferBlending ? null : "Iris per-buffer blending unavailable";
                    case LAYERED -> "translucent routes have not been validated on the client";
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
