package net.methanium.veiled.infrastructure.voice;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

public final class ClientVoiceGainState {
    private static final AtomicReference<Map<UUID, Double>> GAINS = new AtomicReference<>(Map.of());

    private ClientVoiceGainState() {}

    public static void replace(Map<UUID, Double> gains) {
        GAINS.set(Map.copyOf(gains));
    }

    public static double gain(UUID speaker) {
        return GAINS.get().getOrDefault(speaker, 1.0D);
    }

    public static void clear() {
        GAINS.set(Map.of());
    }
}
