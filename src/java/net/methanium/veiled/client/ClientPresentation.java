package net.methanium.veiled.client;

import java.util.*;
import net.methanium.veiled.network.view.PlayerGameView;
import net.methanium.veiled.network.view.MeetingPublicView;

final class ClientPresentation {
    private ClientPresentation() {}
    static Set<UiDomain> changes(PlayerGameView previous, PlayerGameView current, boolean lettersChanged) {
        if (previous == null || !previous.matchId().equals(current.matchId()) || !previous.selfId().equals(current.selfId()))
            return EnumSet.of(UiDomain.CONTEXT, UiDomain.CLOCK, UiDomain.LETTERS, UiDomain.DIAGRAM, UiDomain.ACTIONS);
        var changes = EnumSet.noneOf(UiDomain.class);
        if (previous.paused() != current.paused()) {
            changes.add(UiDomain.CLOCK);
            changes.add(UiDomain.ACTIONS);
        }
        if (lettersChanged) changes.add(UiDomain.LETTERS);
        if (previous.ticksRemaining() != current.ticksRemaining() || !Objects.equals(previous.clientTiming(), current.clientTiming())
                || previous.meeting() != null && current.meeting() != null
                    && previous.meeting().meetingRemainingTicks() != current.meeting().meetingRemainingTicks()) changes.add(UiDomain.CLOCK);
        if (!previous.players().equals(current.players()) || !Objects.equals(previous.tableLayout(), current.tableLayout())
                || !previous.abilities().equals(current.abilities()) || !previous.knowledge().equals(current.knowledge())
                || !previous.publicActions().equals(current.publicActions()) || !sameMeeting(previous.meeting(), current.meeting())
                || !previous.privatePlaguePlayers().equals(current.privatePlaguePlayers())
                || !previous.privateHostessNeighbours().equals(current.privateHostessNeighbours())
                || !previous.privateAdderPoisonPlayers().equals(current.privateAdderPoisonPlayers())
                || !previous.privateAdderKillPlayers().equals(current.privateAdderKillPlayers())) changes.add(UiDomain.DIAGRAM);
        if (!previous.abilities().equals(current.abilities()) || !previous.prompts().equals(current.prompts())
                || previous.round() != current.round() || previous.phase() != current.phase() || previous.alive() != current.alive()
                || previous.nightReady() != current.nightReady() || previous.deadYesVotesRemaining() != current.deadYesVotesRemaining()
                || !Objects.equals(previous.nightResponse(), current.nightResponse()) || !Objects.equals(previous.vote(), current.vote())
                || !sameMeeting(previous.meeting(), current.meeting()) || !Objects.equals(previous.nomination(), current.nomination())
                || !Objects.equals(previous.earlyEndVote(), current.earlyEndVote()) || !Objects.equals(previous.result(), current.result())
                || !Objects.equals(previous.requiredPosition(), current.requiredPosition())) changes.add(UiDomain.ACTIONS);
        return changes;
    }

    private static boolean sameMeeting(MeetingPublicView previous, MeetingPublicView current) {
        if (previous == null || current == null) return previous == current;
        return previous.state() == current.state() && Objects.equals(previous.currentNominee(), current.currentNominee())
            && previous.boardOccupants().equals(current.boardOccupants()) && previous.nominationEndTick() == current.nominationEndTick();
    }
}
