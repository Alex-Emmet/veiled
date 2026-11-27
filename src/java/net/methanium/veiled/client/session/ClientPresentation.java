package net.methanium.veiled.client.session;

import net.methanium.veiled.client.*;

import java.util.*;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.publicview.MeetingPublicView;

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
        boolean historyChanged = net.methanium.veiled.client.history.ClientMatchHistory.participantStream(current.matchId())
            ? previous.knowledge() != current.knowledge() || previous.publicActions() != current.publicActions()
            : !previous.knowledge().equals(current.knowledge()) || !previous.publicActions().equals(current.publicActions());
        if (!previous.players().equals(current.players()) || !Objects.equals(previous.tableLayout(), current.tableLayout())
                || !previous.abilities().equals(current.abilities()) || historyChanged
                || !previous.publicActionMarkers().equals(current.publicActionMarkers()) || !sameMeeting(previous.meeting(), current.meeting())
                || !previous.roleState().plaguePlayers().equals(current.roleState().plaguePlayers())
                || !previous.roleState().hostessNeighbours().equals(current.roleState().hostessNeighbours())
                || !previous.roleState().adderPoisonPlayers().equals(current.roleState().adderPoisonPlayers())
                || !previous.roleState().adderKillPlayers().equals(current.roleState().adderKillPlayers())) changes.add(UiDomain.DIAGRAM);
        if (!previous.abilities().equals(current.abilities()) || !previous.prompts().equals(current.prompts())
                || !previous.roleState().observedLunaticDecisions().equals(current.roleState().observedLunaticDecisions())
                || previous.round() != current.round() || previous.phase() != current.phase() || previous.alive() != current.alive()
                || previous.nightReady() != current.nightReady() || previous.deadYesVotesRemaining() != current.deadYesVotesRemaining()
                || !Objects.equals(previous.vote(), current.vote())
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
