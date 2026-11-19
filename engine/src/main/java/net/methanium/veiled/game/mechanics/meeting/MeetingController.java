package net.methanium.veiled.game.mechanics.meeting;

import net.methanium.veiled.game.history.output.CommittedHistoryBatch;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;


import net.methanium.veiled.game.mechanics.meeting.board.BoardEntry;
import net.methanium.veiled.game.mechanics.meeting.board.ExecutionBoard;
import net.methanium.veiled.game.mechanics.meeting.nomination.NominationModifier;
import net.methanium.veiled.game.mechanics.meeting.nomination.NominationPolicy;
import net.methanium.veiled.game.mechanics.meeting.nomination.NominationSession;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.random.TickMath;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.history.meeting.MeetingRecord;
import net.methanium.veiled.game.history.meeting.NominationRecord;
import net.methanium.veiled.game.mechanics.action.resolution.NominationPlacementEffect;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.position.PositionLockMode;
import net.methanium.veiled.position.PositionTiming;
import net.methanium.veiled.game.session.error.GameRuleException;
import net.methanium.veiled.game.session.error.GameRuleException;

public final class MeetingController {

    private final GameSession session;
    private final MeetingEarlyEndCoordinator earlyEnd;
    final ExecutionBoard executionBoard;
    private final MeetingVotingCoordinator voting;
    private final MeetingPositioningCoordinator positioning;
    private final MeetingExecutionCoordinator execution;
    MeetingState state = MeetingState.POSITIONING;

    NominationSession currentNomination;
    long discussionRemainingTicks;
    long lastDiscussionTick;

    private long nominationEndTick;
    private long nextNominationId;
    private int executionAttemptsPerformed;
    private long carriedDiscussionTicks;
    private boolean endingMeeting;

    public MeetingController(GameSession session) {
        this.session = session;
        earlyEnd = new MeetingEarlyEndCoordinator(session, this);
        voting = new MeetingVotingCoordinator(session, this);
        positioning = new MeetingPositioningCoordinator(session, this);
        execution = new MeetingExecutionCoordinator(session, this, positioning);
        executionBoard = new ExecutionBoard(Math.min(session.config().configuredExecutionSlots(), session.map().executionPositions().size()));
    }

    public void begin(long tick) {
        begin(tick, 0);
    }

    public void begin(long tick, long carriedDayTicks) {
        begin(tick, carriedDayTicks, false);
    }

    public void begin(long tick, long carriedDayTicks, boolean immediate) {
        session.presentation().clearDefendingSpeaker();
        clearPendingNomineePresentation();
        state = MeetingState.POSITIONING;
        voting.currentVote = null;
        discussionRemainingTicks = 0;
        earlyEnd.earlyEndVote = null;
        earlyEnd.earlyEndCalls.clear();
        execution.reset();
        executionAttemptsPerformed = 0;
        endingMeeting = false;
        voting.voteRoleSnapshots.clear();
        voting.voteRegistrationSnapshots.clear();
        voting.observerRegistrationSnapshots.clear();
        currentNomination = null;
        executionBoard.clear();
        carriedDiscussionTicks = Math.max(0, carriedDayTicks);
        positioning.assignInitialPositions(tick);
        if (immediate) positioning.teleportOutsideMeetingArea();
        if (immediate || session.positionController().allConnectedPlayersInside(session.players())) {
            beginDiscussion(tick);
        }
    }

    public void beginFreeDay() {
        earlyEnd.earlyEndVote = null;
        earlyEnd.earlyEndCalls.clear();
    }

    public boolean tickFreeDayEarlyEnd(long tick) {
        if (earlyEnd.earlyEndVote == null || tick < earlyEnd.earlyEndVote.endTick()) return false;
        boolean passed = earlyEnd.earlyEndConsensusReached();
        session.audit(passed ? "early_end_passed" : "early_end_expired", earlyEnd.earlyEndVote.caller().toString());
        earlyEnd.earlyEndVote = null;
        session.views().publishAll();
        return passed;
    }

    public void removeDeadExecutionBoardOccupants() {
        if (state == MeetingState.EXECUTING) return;
        List<UUID> dead = executionBoard.executionOrder().stream()
            .map(BoardEntry::nominee)
            .filter(player -> !session.player(player).alive())
            .toList();
        if (dead.isEmpty()) return;

        dead.forEach(executionBoard::remove);
        switch (state) {
            case DISCUSSION -> {
                allowMeetingMovement();
                positionExecutionBoard(executionBoard.executionOrder(), session.currentTick(),
                    boardTransitionTiming());
            }
            case POSITIONING, RETURNING_TO_SEATS, NOMINATION_PENDING, VOTING -> { }
            case EXECUTION_POSITIONING -> execution.repositionLivingScheduledExecutions();
            case EXECUTING, FINISHED -> { }
        }
        session.views().publishAll();
    }

    public void beginPositioning() {
        begin(session.currentTick());
    }

    public void beginDiscussion(long tick) {
        if (state == MeetingState.POSITIONING) {
            carriedDiscussionTicks = TickMath.deadline(carriedDiscussionTicks,
                Math.max(0, positioning.positioningDeadline - tick));
        }
        state = MeetingState.DISCUSSION;
        discussionRemainingTicks = TickMath.deadline(session.config().meetingTicks(), carriedDiscussionTicks);
        carriedDiscussionTicks = 0;
        lastDiscussionTick = tick;
        allowMeetingMovement();
    }

    private void tickReturnToSeats(long tick) {
        if (cancelDeadNomination(tick)) return;
        if (tick >= positioning.returnToSeatsDeadline) session.positionController().forceAllIntoPosition();
        else if (!session.positionController().allConnectedPlayersInside(session.players())) return;
        session.positionController().lockAllCurrentAssignments(PositionLockMode.CORRECTIVE);
        nominationEndTick = TickMath.deadline(tick, session.config().nominationDelayTicks());
        state = MeetingState.NOMINATION_PENDING;
        session.presentation().setDefendingSpeaker(currentNomination.nominee(), session.config().defenderVoiceGain());
        session.views().publishAll();
    }

    public void tick(long tick) {
        switch (state) {
            case POSITIONING -> tickPositioning(tick);
            case DISCUSSION -> tickDiscussion(tick);
            case RETURNING_TO_SEATS -> tickReturnToSeats(tick);
            case NOMINATION_PENDING -> tickNominationPending(tick);
            case VOTING -> voting.tickVoting(tick);
            case EXECUTION_POSITIONING -> execution.tickExecutionPositioning(tick);
            case EXECUTING -> execution.tickExecution(tick);
            case FINISHED -> {
                if (endingMeeting && session.resolution().stable()) completeMeeting();
            }
        }
    }

    private void tickPositioning(long tick) {
        if (session.positionController().allConnectedPlayersInside(session.players())) {
            beginDiscussion(tick);
            session.views().publishAll();
            return;
        }
        if (tick >= positioning.positioningForceDeadline) {
            session.positionController().forceAllIntoPosition();
            beginDiscussion(tick);
            session.views().publishAll();
        }
    }

    private void tickDiscussion(long tick) {
        long elapsed = tick - lastDiscussionTick;
        lastDiscussionTick = tick;
        discussionRemainingTicks = Math.max(0, discussionRemainingTicks - elapsed);
        if (discussionRemainingTicks == 0) {
            earlyEnd.cancelEarlyEndVote("discussion_expired");
            startExecution(tick);
            return;
        }
        if (earlyEnd.earlyEndVote == null || tick < earlyEnd.earlyEndVote.endTick()) return;
        if (earlyEnd.earlyEndConsensusReached()) {
            earlyEnd.completeEarlyEnd(tick);
        } else {
            session.audit("early_end_expired", earlyEnd.earlyEndVote.caller().toString());
            earlyEnd.earlyEndVote = null;
            session.views().publishAll();
        }
    }

    private void tickNominationPending(long tick) {
        if (cancelDeadNomination(tick)) return;
        if (tick >= nominationEndTick) voting.startVote(currentNomination.nominee(), tick);
    }

    private boolean cancelDeadNomination(long tick) {
        if (currentNomination == null || !session.player(currentNomination.nominee()).alive()) {
            session.presentation().clearDefendingSpeaker();
            clearPendingNomineePresentation();
            currentNomination = null;
            state = MeetingState.DISCUSSION;
            lastDiscussionTick = tick;
            allowMeetingMovement();
            positionExecutionBoard(executionBoard.executionOrder(), tick, boardTransitionTiming());
            session.views().publishAll();
            return true;
        }
        return false;
    }

    public void onResolutionStable() { voting.onResolutionStable(); }

    public void applyPlacementEffect(NominationPlacementEffect effect) {
        if (currentNomination == null || currentNomination.nominationId() != effect.nominationId()) {
            throw new IllegalStateException("Placement effect targets stale nomination");
        }
        currentNomination.addPlacementEffect(effect.effect());
        if (session.journal() != null) session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.PlacementActivated(currentNomination.nominee(), effect.effect())));
    }

    public void skipPhase() {
        if (state == MeetingState.EXECUTION_POSITIONING || state == MeetingState.EXECUTING) {
            throw new GameRuleException("GAME.EXECUTION_CANNOT_BE_SKIPPED");
        }
        if (state == MeetingState.FINISHED) {
            throw new GameRuleException("GAME.MEETING_ALREADY_FINISHED");
        }
        if (state == MeetingState.NOMINATION_PENDING || state == MeetingState.VOTING) {
            throw new GameRuleException("GAME.NOMINATION_CANNOT_BE_SKIPPED");
        }
        if (session.prompts().hasPending()) {
            throw new GameRuleException("GAME.RESOLVE_PROMPTS_BEFORE_SKIPPING");
        }
        session.audit("admin_skip_phase", "MEETING:" + state);
        if (state == MeetingState.POSITIONING) {
            session.positionController().forceAllIntoPosition();
            positioning.positioningDeadline = session.currentTick();
            beginDiscussion(session.currentTick());
        } else {
            earlyEnd.cancelEarlyEndVote("admin_skip_phase");
            startExecution(session.currentTick());
        }
        session.views().publishAll();
    }

    public void nominate(UUID nominator, UUID nominee) {
        if (state != MeetingState.DISCUSSION) throw new GameRuleException("NOMINATION_NOT_OPEN");
        GamePlayer target = session.findPlayer(nominee);
        GamePlayer source = session.findPlayer(nominator);
        if (source == null) throw new GameRuleException("UNKNOWN_NOMINATOR");
        if (target == null) throw new GameRuleException("UNKNOWN_NOMINEE");
        if (!session.participation().canNominate(source)) throw new GameRuleException("NOMINATOR_CANNOT_NOMINATE");
        if (!target.alive()) throw new GameRuleException("TARGET_DEAD");
        if (executionBoard.contains(nominee)) throw new GameRuleException("TARGET_ALREADY_ON_EXECUTION_BOARD");
        var rejection = NominationPolicy.rejection(session.ledger().nominationsInRound(session.round()),
            nominator, nominee, session.config());
        if (rejection.isPresent()) throw new GameRuleException("NOMINATION_" + rejection.get().name());
        earlyEnd.cancelEarlyEndVote("nomination");
        if (session.journal() != null) session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.Nomination(nominator, nominee)));
        currentNomination = new NominationSession(nextNominationId++, nominator, nominee);
        var modifierContext = new NominationModifier.Context(session, source, target, currentNomination.nominationId());
        int additionalYes = 0;
        for (var binding : source.role().definition().nominationModifiers()) {
            if (!binding.active(session, source)) continue;
            int contribution = binding.modifier().additionalRequiredYes(modifierContext);
            if (contribution < 0) throw new IllegalStateException("Negative nomination requirement");
            additionalYes = Math.addExact(additionalYes, contribution);
        }
        currentNomination.requireAdditionalYes(additionalYes);
        positioning.beginReturnToSeats(session.currentTick());
        state = MeetingState.RETURNING_TO_SEATS;
        session.presentation().setNomineeGlow(nominee, true);
        session.presentation().noticeAll(new net.methanium.veiled.game.session.contract.MatchNotice(net.methanium.veiled.game.session.contract.MatchNotice.Kind.NOMINATION, "splash.veiled.nomination.title", "splash.veiled.nomination.subtitle", session.playerName(nominee), "nomination"));
        session.ledger().nomination(session.factContext(), new NominationRecord(session.round(), session.currentTick(),
            nominator, nominee, currentNomination.nominationId(), voting.snapshot(nominator), voting.registrationSnapshot(nominator)));
        session.resolveEvent(new GameEvent.PlayerNominated(nominator, nominee, session.round(), currentNomination.nominationId()));
        if (session.phase() != MatchPhase.MEETING) return;
        if (!target.alive()) {
            cancelDeadNomination(session.currentTick());
            return;
        }
        session.audit("nomination", nominator + ":" + nominee);
        session.views().publishAll();
    }

    public void callEarlyEnd(UUID callerId) { earlyEnd.callEarlyEnd(callerId); }

    public boolean earlyEndVoteActive() { return earlyEnd.earlyEndVoteActive(); }

    public long earlyEndVoteRemainingTicks(long tick) { return earlyEnd.earlyEndVoteRemainingTicks(tick); }

    public boolean canCallEarlyEnd(UUID playerId) { return earlyEnd.canCallEarlyEnd(playerId); }

    public int nominationsRemaining(UUID nominator) {
        return NominationPolicy.remainingNominations(session.ledger().nominationsInRound(session.round()),
            nominator, session.config());
    }

    public boolean nominationBlockedByHistory(UUID nominator, UUID nominee) {
        return NominationPolicy.rejection(session.ledger().nominationsInRound(session.round()),
            nominator, nominee, session.config()).isPresent();
    }

    public MeetingState state() { return state; }
    public MeetingDisplaySnapshot displaySnapshot() { return voting.displaySnapshot(); }
    public void registerExecutionAttempt() { executionAttemptsPerformed++; }

    public long remainingTicks(long tick) {
        return switch (state) {
            case POSITIONING -> Math.max(0, positioning.positioningDeadline - tick);
            case DISCUSSION -> discussionRemainingTicks;
            case NOMINATION_PENDING -> Math.max(0, nominationEndTick - tick);
            case RETURNING_TO_SEATS -> Math.max(0, positioning.returnToSeatsDeadline - tick);
            case VOTING -> Math.max(0, voting.currentTurnEndTick - tick);
            case EXECUTION_POSITIONING -> Math.max(0, positioning.executionPositioningDeadline - tick);
            case EXECUTING -> Math.max(0, execution.nextExecutionEndTick - tick);
            case FINISHED -> 0;
        };
    }

    void finishMeeting() {
        if (endingMeeting || state == MeetingState.FINISHED) return;
        session.presentation().clearDefendingSpeaker();
        executionBoard.clear();
        state = MeetingState.FINISHED;
        endingMeeting = true;
        session.ledger().meeting(session.factContext(), new MeetingRecord(session.round(), executionAttemptsPerformed));
        session.resolveEvent(new GameEvent.MeetingEnded(session.round(), executionAttemptsPerformed));
        if (session.resolution().stable()) completeMeeting();
    }

    private void completeMeeting() {
        endingMeeting = false;
        if (session.phase() == MatchPhase.GAME_END) return;
        session.schedule().settleDeaths(net.methanium.veiled.game.mechanics.schedule.PhaseOccurrence.execution(session.round()));
        if (!session.resolution().stable()) { endingMeeting = true; return; }
        if (session.checkWinConditions()) {
            session.beginGameEnd();
            return;
        }
        session.onMeetingFinished();
    }

    public UUID currentNominee() { return voting.currentVote == null ? currentNomination == null ? null : currentNomination.nominee() : voting.currentVote.nominee(); }
    public void closeInterruptedBallot() { voting.closeInterruptedBallot(); }
    public UUID currentVoter() { return voting.currentVote == null ? null : voting.currentVote.currentVoter(); }
    public VoteIntent lockedVoteIntent(UUID voter) {
        return voting.currentVote == null ? null : voting.currentVote.lockedIntents().get(voter);
    }
    public long discussionRemainingTicks() { return discussionRemainingTicks; }
    public void extendDiscussion(long additionalTicks) {
        if (state != MeetingState.DISCUSSION || additionalTicks <= 0)
            throw new IllegalArgumentException("Meeting discussion is not active");
        discussionRemainingTicks = Math.addExact(discussionRemainingTicks, additionalTicks);
    }
    public long nominationEndTick() { return state == MeetingState.NOMINATION_PENDING ? nominationEndTick : 0; }
    public List<UUID> boardOccupants() { return executionBoard.executionOrder().stream().map(BoardEntry::nominee).toList(); }
    public BoardEntry boardEntry(UUID player) {
        return executionBoard.executionOrder().stream().filter(entry -> entry.nominee().equals(player)).findFirst().orElse(null);
    }

    void clearEarlyEndVote() { earlyEnd.earlyEndVote = null; }

    int executionAttemptsPerformed() { return executionAttemptsPerformed; }

    void setState(MeetingState state) { this.state = state; }

    void allowMeetingMovement() { positioning.allowMeetingMovement(); }

    void positionExecutionBoard(List<BoardEntry> entries, long tick, PositionTiming timing) {
        positioning.positionExecutionBoard(entries, tick, timing);
    }

    PositionTiming boardTransitionTiming() { return positioning.boardTransitionTiming(); }

    void startExecution(long tick) { execution.startExecution(tick); }

    public void veto(UUID player, long nominationId) { execution.veto(player, nominationId); }

    public int executionSlotCount() { return executionBoard.capacity(); }

    public void clearPendingNomineePresentation() {
        UUID nominee = voting.currentVote != null ? voting.currentVote.nominee() : currentNomination == null ? null : currentNomination.nominee();
        if (nominee != null) session.presentation().setNomineeGlow(nominee, false);
    }

    public List<UUID> createVotingOrder(UUID nomineeId) { return voting.createVotingOrder(nomineeId); }
}
