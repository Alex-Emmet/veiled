package net.methanium.veiled.client.onboarding;

import java.util.UUID;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.client.onboarding.model.OnboardingScope;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;

final class OnboardingMatchContext {
    ClientRoomSession.Token connection;
    UUID match;
    UUID viewer;
    UUID roomEpoch;
    String role;
    OnboardingScope.Participant scope() {
        return match == null ? null : new OnboardingScope.Participant(connection, roomEpoch, match, viewer);
    }
    boolean nightCompleted;
    boolean revived;
    boolean identityChanged;
    boolean ended;
    record TargetOccurrence(UUID handle, int round, String topic) {}
    final java.util.Set<TargetOccurrence> retiredTargets = new java.util.HashSet<>();
    TargetOccurrence activeTarget;
    OnboardingExposureStore.DocumentExposure activeDocument;

    static boolean isNight(PlayerGameView view) {
        return view.phase() == MatchPhase.NIGHT_SELECTION || view.phase() == MatchPhase.NIGHT_RESOLUTION;
    }
}
