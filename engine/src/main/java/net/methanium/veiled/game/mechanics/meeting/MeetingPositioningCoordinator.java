package net.methanium.veiled.game.mechanics.meeting;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.meeting.board.BoardEntry;

import java.util.HashSet;
import java.util.List;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.random.TickMath;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.position.ContainmentMode;
import net.methanium.veiled.position.PositionAssignment;
import net.methanium.veiled.position.PositionAssignments;
import net.methanium.veiled.position.PositionConstraint;
import net.methanium.veiled.position.PositionTiming;

final class MeetingPositioningCoordinator {
    private final GameSession session;
    private final MeetingController meeting;
    long positioningDeadline;
    long positioningForceDeadline;
    long returnToSeatsDeadline;
    long executionPositioningDeadline;
    long executionPositioningForceDeadline;

    MeetingPositioningCoordinator(GameSession session, MeetingController meeting) {
        this.session = session;
        this.meeting = meeting;
    }

    void assignInitialPositions(long tick) {
        var timing = new PositionTiming(session.config().meetingPositioningTicks());
        var region = session.map().meetingArea();
        var assignment = new PositionAssignment(PositionKind.MEETING_AREA, region,
            new PositionConstraint.Horizontal(region.horizontalRegion()), ContainmentMode.AFTER_ARRIVAL);
        for (GamePlayer player : session.players()) {
            session.positionController().assignAndTransition(player.id(), assignment, tick, timing);
        }
        positioningDeadline = TickMath.deadline(tick, session.config().meetingPositioningTicks());
        positioningForceDeadline = positioningDeadline;
    }

    void teleportOutsideMeetingArea() {
        for (GamePlayer player : session.players()) {
            if (!session.positionController().atAssignment(player.id()))
                session.positionController().teleportToAssignment(player.id());
        }
    }

    void beginExecutionPositioning(List<BoardEntry> entries, long tick) {
        PositionTiming timing = new PositionTiming(session.config().executionPositioningTicks());
        allowMeetingMovement();
        positionExecutionBoard(entries, tick, timing);
        executionPositioningDeadline = TickMath.deadline(tick,
            Math.max(session.config().executionPositioningTicks(), session.config().triggeredPromptTimeoutTicks()));
        executionPositioningForceDeadline = executionPositioningDeadline;
    }

    void allowMeetingMovement() {
        for (GamePlayer player : session.players()) {
            if (meeting.executionBoard.contains(player.id())) continue;
            session.positionController().assign(player.id(),
                PositionAssignments.meetingArea(session.map().meetingArea()));
        }
    }

    void beginReturnToSeats(long tick) {
        PositionTiming timing = new PositionTiming(session.config().nominationReturnToSeatsTicks());
        returnToSeatsDeadline = TickMath.deadline(tick, timing.arrivalTicks());
        for (GamePlayer player : session.players()) {
            if (meeting.executionBoard.contains(player.id())) continue;
            session.positionController().assignAndTransition(player.id(),
                PositionAssignments.containAfterArrival(PositionKind.MEETING_SEAT, session.slot(player).meetingSeat()),
                tick, timing);
        }
    }

    void positionExecutionBoard(List<BoardEntry> entries, long tick, PositionTiming timing) {
        var occupied = new HashSet<PositionRegion>();
        for (BoardEntry entry : entries) {
            PositionAssignment current = session.positionFor(entry.nominee());
            if (current != null && current.kind() == PositionKind.EXECUTION_SLOT
                    && session.map().executionPositions().contains(current.target())) {
                occupied.add(current.target());
            }
        }
        for (BoardEntry entry : entries) {
            PositionAssignment current = session.positionFor(entry.nominee());
            if (current != null && current.kind() == PositionKind.EXECUTION_SLOT
                    && occupied.contains(current.target())) continue;
            var region = session.map().executionPositions().stream()
                .filter(position -> !occupied.contains(position)).findFirst().orElseThrow();
            occupied.add(region);
            session.positionController().assignAndTransition(
                entry.nominee(),
                PositionAssignments.containAfterArrival(PositionKind.EXECUTION_SLOT, region),
                tick, timing);
        }
    }

    PositionTiming boardTransitionTiming() {
        return new PositionTiming(session.config().executionPositioningTicks());
    }
}
