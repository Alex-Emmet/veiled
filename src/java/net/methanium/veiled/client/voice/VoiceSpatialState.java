package net.methanium.veiled.client.voice;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

public final class VoiceSpatialState {
    private final AtomicReference<Map<UUID, VoiceRenderParameters>> state = new AtomicReference<>(Map.of());
    public void publish(Map<UUID, VoiceRenderParameters> next) { state.set(Map.copyOf(next)); }
    public VoiceRenderParameters get(UUID speaker) { return state.get().get(speaker); }
    public void clear() { state.set(Map.of()); }
}
