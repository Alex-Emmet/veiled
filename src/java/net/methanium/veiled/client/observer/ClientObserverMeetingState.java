package net.methanium.veiled.client.observer;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import java.util.Objects;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.network.payload.observer.ObserverMeetingPayload;

public final class ClientObserverMeetingState {
    private static ObserverMeetingPayload current;
    private static ObserverMeetingPayload clockSample;
    private static CountdownProjection countdown;
    private ClientObserverMeetingState() {}

    public static void receive(ObserverMeetingPayload next) {
        var room = ClientRoomState.view();
        var observer = ClientAudienceState.view();
        if (room == null || observer == null || !room.roomEpoch().equals(next.roomEpoch())
                || !Objects.equals(ClientAudienceState.observerSessionId(), next.observerSessionId())
                || !observer.match().matchId().equals(next.publicView().matchId())
                || observer.match().revision() > next.publicView().revision()) return;
        if (current != null && (next.meetingRevision() < current.meetingRevision()
                || next.publicView().revision() < current.publicView().revision()
                || next.eventRevision() < current.eventRevision()
                || next.meetingRevision() == current.meetingRevision()
                    && next.publicView().revision() == current.publicView().revision()
                    && next.publicView().sampledTick() <= Math.max(current.publicView().sampledTick(),
                        clockSample == null ? Long.MIN_VALUE : clockSample.publicView().sampledTick())
                    && next.eventRevision() == current.eventRevision())) return;
        boolean clockChanged = clockSample == null || next.meetingRevision() > clockSample.meetingRevision()
            || next.publicView().revision() > clockSample.publicView().revision()
            || next.publicView().sampledTick() > clockSample.publicView().sampledTick();
        current = next;
        if (clockChanged) {
            clockSample = next;
            countdown = CountdownProjection.sample(next.meeting() == null ? -1 : next.meeting().turnTicksRemaining(),
                net.methanium.veiled.client.hud.ClientUiState.clientTick(), next.publicView().paused());
        }
        ClientAudienceState.receive(next.publicView());
    }

    public static ObserverMeetingPayload view() { return current; }
    public static long remainingTicks() {
        return countdown == null ? -1 : countdown.remaining(net.methanium.veiled.client.hud.ClientUiState.clientTick());
    }
    public static void clear() { current = null; clockSample = null; countdown = null; }
}
