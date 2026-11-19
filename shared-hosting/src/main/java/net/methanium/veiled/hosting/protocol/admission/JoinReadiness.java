package net.methanium.veiled.hosting.protocol.admission;

public record JoinReadiness(boolean gameListenerReady, boolean identityGateReady, boolean veiledAdmissionReady,
        boolean contentReady, boolean voiceEndpointReady, boolean relayGameReady, boolean relayVoiceReady) {
    public boolean readyFor(JoinRoute route) {
        return gameListenerReady && identityGateReady && veiledAdmissionReady && contentReady && voiceEndpointReady
            && (route == JoinRoute.DIRECT_LAN || relayGameReady && relayVoiceReady);
    }
}
