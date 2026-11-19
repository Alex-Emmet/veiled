package net.methanium.veiled.client.onboarding;

import java.util.UUID;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;

final class OnboardingMatchContext {
    private OnboardingMatchContext() {}

    static ClientRoomSession.Token connection;
    static UUID match;
    static UUID viewer;
    static UUID roomEpoch;
    static String role;
    static boolean nightCompleted;
    static boolean revived;
    static boolean identityChanged;
    static boolean ended;
    record TargetOccurrence(UUID handle, int round, String topic) {}
    static final java.util.Set<TargetOccurrence> retiredTargets = new java.util.HashSet<>();
    static TargetOccurrence activeTarget;
    static OnboardingExposure.DocumentExposure activeDocument;

    static void clear() {
        connection = null; match = null; viewer = null; roomEpoch = null; role = null;
        nightCompleted = false; revived = false; identityChanged = false; ended = false;
        retiredTargets.clear();
        activeTarget = null;
        activeDocument = null;
    }

    static boolean isNight(PlayerGameView view) {
        return view.phase() == MatchPhase.NIGHT_SELECTION || view.phase() == MatchPhase.NIGHT_RESOLUTION;
    }
}
