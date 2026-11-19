package net.methanium.veiled.game.mechanics.meeting;

import net.methanium.veiled.game.history.output.CommittedHistoryBatch;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.meeting.board.BoardEntry;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.random.TickMath;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.meeting.MeetingRecord;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.position.PositionAssignments;

final class MeetingExecutionCoordinator {
    private final GameSession session;
    private final MeetingController meeting;
    private final MeetingPositioningCoordinator positioning;
    private List<BoardEntry> pendingExecutions = List.of();
    private int executionIndex;
    private ExecutionRecord pendingExecution;
    long nextExecutionEndTick;
    private final Deque<UUID> pendingVetoes = new ArrayDeque<>();

    MeetingExecutionCoordinator(GameSession session, MeetingController meeting, MeetingPositioningCoordinator positioning) {
        this.session = session;
        this.meeting = meeting;
        this.positioning = positioning;
    }

    void reset() {
        pendingExecutions = List.of();
        executionIndex = 0;
        pendingExecution = null;
        pendingVetoes.clear();
    }

    void startExecution(long tick) {
        meeting.clearEarlyEndVote();
        pendingExecutions = meeting.executionBoard.executionOrder();
        executionIndex = 0;
        if (session.journal() != null) session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.ExecutionOrder(pendingExecutions)));
        if (pendingExecutions.isEmpty()) {
            meeting.finishMeeting();
            return;
        }
        positioning.beginExecutionPositioning(pendingExecutions, tick);
        meeting.setState(MeetingState.EXECUTION_POSITIONING);
        session.playersBySeat().stream().filter(player -> player.alive() && player.abilities().stream()
            .anyMatch(ability -> ability.definition().id().equals("councillor_veto") && ability.hasUses()))
            .map(GamePlayer::id).forEach(pendingVetoes::addLast);
        while (offerNextVeto()) { }
        session.views().publishAll();
    }

    void tickExecutionPositioning(long tick) {
        if (!session.resolution().stable()) return;
        if (offerNextVeto()) return;
        if (tick < positioning.executionPositioningDeadline) return;
        if (pendingExecutions.isEmpty()) { meeting.finishMeeting(); return; }
        List<UUID> players = livingPendingExecutions().stream().map(BoardEntry::nominee).toList();
        if (session.positionController().allConnectedPlayersInside(
                players.stream().map(session::player).toList())) {
            beginExecuting(tick);
            return;
        }
        if (tick >= positioning.executionPositioningForceDeadline) {
            session.positionController().forceIntoPosition(players);
            beginExecuting(tick);
        }
    }

    private void beginExecuting(long tick) {
        meeting.setState(MeetingState.EXECUTING);
        nextExecutionEndTick = TickMath.deadline(tick, session.config().executionIntervalTicks());
        session.views().publishAll();
    }

    void tickExecution(long tick) {
        if (!session.resolution().stable()) return;
        if (pendingExecution != null) {
            completeExecution(tick);
            return;
        }
        if (tick < nextExecutionEndTick) return;
        BoardEntry next = nextLivingScheduledExecution();
        if (next == null) {
            meeting.finishMeeting();
            return;
        }
        session.positionController().forceIntoPosition(List.of(next.nominee()));
        pendingExecution = session.executePlayerRecord(next.nominee(), next.nominationId());
        if (pendingExecution == null) {
            meeting.executionBoard.remove(next.nominee());
            return;
        }
        if (session.resolution().stable()) completeExecution(tick);
    }

    private void completeExecution(long tick) {
        UUID executed = pendingExecution.player();
        pendingExecution = null;
        meeting.executionBoard.remove(executed);
        if (session.phase() == MatchPhase.GAME_END) {
            meeting.executionBoard.clear();
            session.views().publishAll();
            return;
        }
        session.positionController().assign(executed,
            PositionAssignments.corrective(PositionKind.FREE, session.map().meetingArea()));
        if (session.checkWinConditions()) {
            session.ledger().meeting(session.factContext(), new MeetingRecord(session.round(), meeting.executionAttemptsPerformed()));
            meeting.setState(MeetingState.FINISHED);
            meeting.executionBoard.clear();
            session.beginGameEnd();
            return;
        }
        boolean hasLivingExecution = pendingExecutions.subList(executionIndex, pendingExecutions.size())
            .stream()
            .anyMatch(entry -> session.player(entry.nominee()).alive());
        if (!hasLivingExecution) meeting.finishMeeting();
        else {
            nextExecutionEndTick = TickMath.deadline(tick, session.config().executionIntervalTicks());
            session.views().publishAll();
        }
    }

    private BoardEntry nextLivingScheduledExecution() {
        while (executionIndex < pendingExecutions.size()) {
            BoardEntry entry = pendingExecutions.get(executionIndex++);
            if (session.player(entry.nominee()).alive()) return entry;
        }
        return null;
    }

    private List<BoardEntry> livingPendingExecutions() {
        return pendingExecutions.stream()
            .filter(entry -> session.player(entry.nominee()).alive())
            .toList();
    }

    void repositionLivingScheduledExecutions() {
        positioning.positionExecutionBoard(livingPendingExecutions(), session.currentTick(),
            positioning.boardTransitionTiming());
    }

    private boolean offerNextVeto() {
        if (pendingVetoes.isEmpty() || pendingExecutions.isEmpty()) return false;
        UUID councillor = pendingVetoes.removeFirst();
        session.resolveEvent(new GameEvent.ExecutionBoardFinalized(session.round(), councillor));
        return true;
    }

    void veto(UUID player, long nominationId) {
        var entry = meeting.boardEntry(player);
        if (meeting.state() != MeetingState.EXECUTION_POSITIONING || entry == null || entry.nominationId() != nominationId)
            throw new IllegalStateException("Stale execution-board veto");
        meeting.executionBoard.remove(player);
        pendingExecutions = pendingExecutions.stream().filter(value -> value.nominationId() != nominationId).toList();
        positioning.allowMeetingMovement();
        repositionLivingScheduledExecutions();
    }
}
