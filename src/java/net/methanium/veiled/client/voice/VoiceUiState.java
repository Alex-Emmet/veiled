package net.methanium.veiled.client.voice;

import net.methanium.veiled.infrastructure.voice.ClientVoiceStatusBridge;

record VoiceUiState(boolean supported, boolean pushToTalk, boolean muted, boolean disabled,
                    boolean talking, boolean microphoneAvailable, boolean voiceAvailable) {
    static VoiceUiState current() {
        var status = ClientVoiceStatusBridge.local();
        return new VoiceUiState(SvcClientUiAdapter.supported(),
            SvcClientUiAdapter.activationMode().equals("PUSH_TO_TALK"), status.muted(), status.disabled(),
            status.talking(), SvcClientUiAdapter.canToggleMicrophone(), SvcClientUiAdapter.canToggleVoiceChat());
    }
}
