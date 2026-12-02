package net.methanium.veiled.client.onboarding.model;

import java.util.UUID;
import net.methanium.veiled.audience.ObserverMode;
import net.methanium.veiled.client.session.ClientRoomSession.Token;
import net.methanium.veiled.presentation.recap.model.RecapKey;

public sealed interface OnboardingScope {
    Token connection();

    record Participant(Token connection, UUID roomEpoch, UUID matchId, UUID viewerId) implements OnboardingScope {}
    record Observer(Token connection, UUID sessionId, UUID matchId, ObserverMode mode) implements OnboardingScope {}
    record Room(Token connection, UUID roomEpoch) implements OnboardingScope {}
    record Editor(Token connection, UUID sessionId, String mapId) implements OnboardingScope {}
    record Recap(Token connection, RecapKey key, long storeGeneration) implements OnboardingScope {}
}
