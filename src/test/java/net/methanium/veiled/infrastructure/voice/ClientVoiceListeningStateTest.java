package net.methanium.veiled.infrastructure.voice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile;
import org.junit.jupiter.api.Test;

class ClientVoiceListeningStateTest {
    @Test void managedPlaybackCapsEachProfileWithoutExpandingWhispers() {
        try {
            ClientVoiceListeningState.clear();
            assertEquals(50, ClientVoiceListeningState.playbackDistance(50));
            ClientVoiceListeningState.publish(AcousticListeningProfile.PARTICIPANT);
            assertEquals(30, ClientVoiceListeningState.playbackDistance(50));
            assertEquals(12, ClientVoiceListeningState.playbackDistance(12));
            ClientVoiceListeningState.publish(AcousticListeningProfile.OBSERVER);
            assertEquals(50, ClientVoiceListeningState.playbackDistance(50));
            assertEquals(12, ClientVoiceListeningState.playbackDistance(12));
        } finally { ClientVoiceListeningState.clear(); }
    }
}
