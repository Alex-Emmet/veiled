package net.methanium.veiled.infrastructure.voice;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Role;

public final class VoiceAudiencePolicy {
    private VoiceAudiencePolicy() {}
    public static boolean maySend(Role speaker, Role listener) {
        return speaker != Role.OBSERVER || listener != Role.PARTICIPANT;
    }
    public static AcousticListeningProfile listeningProfile(Role listener) {
        return listener == Role.PARTICIPANT ? AcousticListeningProfile.PARTICIPANT : AcousticListeningProfile.OBSERVER;
    }
}
