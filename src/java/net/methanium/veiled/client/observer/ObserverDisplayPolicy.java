package net.methanium.veiled.client.observer;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView;

public final class ObserverDisplayPolicy {
    private ObserverDisplayPolicy() {}

    public static boolean showPhaseCountdown(PublicMatchView view) {
        return view.progress().state() == net.methanium.veiled.game.mechanics.resolution.PublicResolutionProgress.State.READY
            && view.ticksRemaining() >= 0
            && !(view.phase() == MatchPhase.MEETING && view.meeting().state() == MeetingState.VOTING);
    }
}
