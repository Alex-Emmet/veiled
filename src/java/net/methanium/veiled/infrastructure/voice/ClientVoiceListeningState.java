package net.methanium.veiled.infrastructure.voice;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile;

public final class ClientVoiceListeningState {
    private static volatile AcousticListeningProfile profile;
    private ClientVoiceListeningState() {}

    public static void publish(AcousticListeningProfile next) { profile = next; }
    public static AcousticListeningProfile profile() { return profile; }
    public static void clear() { profile = null; }
    public static float playbackDistance(float packetDistance) {
        var current = profile;
        return current == null ? packetDistance : Math.min(packetDistance, current.maxCost());
    }
}
