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
    private static long sampledAt;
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
            sampledAt = System.nanoTime();
        }
        ClientAudienceState.receive(next.publicView());
    }

    public static ObserverMeetingPayload view() { return current; }
    public static long remainingTicks() {
        if (clockSample == null || clockSample.meeting() == null || clockSample.meeting().turnTicksRemaining() < 0) return -1;
        long ticks = clockSample.meeting().turnTicksRemaining();
        return clockSample.publicView().paused() ? ticks : Math.max(0, ticks - (System.nanoTime() - sampledAt) / 50_000_000L);
    }
    public static void clear() { current = null; clockSample = null; sampledAt = 0; }
}
