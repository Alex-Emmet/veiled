package net.methanium.veiled.game.meeting;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.TickMath;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.history.MeetingRecord;
import net.methanium.veiled.game.history.NominationRecord;
import net.methanium.veiled.game.action.NominationPlacementEffect;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.config.VeiledTicks;
import net.methanium.veiled.map.PositionKind;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.map.MapCapacity;
import net.methanium.veiled.position.PositionAssignment;
import net.methanium.veiled.position.PositionAssignments;
import net.methanium.veiled.position.PositionLockMode;
import net.methanium.veiled.position.PositionTiming;
import net.methanium.veiled.server.GameRuleException;
import net.methanium.veiled.server.VeiledOperationException;

public final class MeetingController {

    private final GameSession session;
    private final MeetingEarlyEndCoordinator earlyEnd;
    final ExecutionBoard executionBoard;
    private final MeetingVotingCoordinator voting;
    MeetingState state = MeetingState.POSITIONING;

    NominationSession currentNomination;
    long discussionRemainingTicks;
    long lastDiscussionTick;

    private long nominationEndTick;
    private long returnToSeatsDeadline;
    private long positioningDeadline;
    private long positioningForceDeadline;
    private long executionPositioningDeadline;
    private long executionPositioningForceDeadline;
    private long nextNominationId;
    private List<BoardEntry> pendingExecutions = List.of();
    private int executionIndex;
    private long nextExecutionEndTick;
    private int executionAttemptsPerformed;
    private long carriedDiscussionTicks;
    private net.methanium.veiled.game.history.ExecutionRecord pendingExecution;
    private boolean endingMeeting;
    private final java.util.Deque<UUID> pendingVetoes = new java.util.ArrayDeque<>();

    public MeetingController(GameSession session) {
        this.session = session;
        earlyEnd = new MeetingEarlyEndCoordinator(session, this);
        voting = new MeetingVotingCoordinator(session, this);
        executionBoard = new ExecutionBoard(MapCapacity.executionSlots(session.map(), session.config()));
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
        pendingExecutions = List.of();
        executionIndex = 0;
        executionAttemptsPerformed = 0;
        pendingExecution = null;
        endingMeeting = false;
        pendingVetoes.clear();
        voting.voteRoleSnapshots.clear();
        voting.voteRegistrationSnapshots.clear();
        voting.observerRegistrationSnapshots.clear();
        currentNomination = null;
        executionBoard.clear();
        carriedDiscussionTicks = Math.max(0, carriedDayTicks);
        assignInitialPositions(tick);
        if (immediate) {
            for (GamePlayer player : session.players()) {
                if (!session.positionController().inside(player.id(),
                        new net.methanium.veiled.position.PositionConstraint.Region(session.map().meetingArea())))
                    session.positionController().teleportToAssignment(player.id());
            }
        }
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
            case EXECUTION_POSITIONING -> repositionLivingScheduledExecutions();
            case EXECUTING, FINISHED -> { }
        }
        session.views().publishAll();
    }

    private void assignInitialPositions(long tick) {
        PositionTiming timing = new PositionTiming(
            session.config().meetingPositioningTicks()
        );
        for (GamePlayer player : session.players()) {
            session.positionController().assignAndTransition(
                player.id(),
                PositionAssignments.corrective(PositionKind.MEETING_SEAT,
                    session.slot(player).meetingSeat()),
                tick, timing);
        }
        positioningDeadline = TickMath.deadline(tick, session.config().meetingPositioningTicks());
        positioningForceDeadline = positioningDeadline;
    }

    public void beginPositioning() {
        begin(session.currentTick());
    }

    public void beginDiscussion(long tick) {
        if (state == MeetingState.POSITIONING) {
            carriedDiscussionTicks = TickMath.deadline(carriedDiscussionTicks,
                Math.max(0, positioningDeadline - tick));
        }
        state = MeetingState.DISCUSSION;
        discussionRemainingTicks = TickMath.deadline(session.config().meetingTicks(), carriedDiscussionTicks);
        carriedDiscussionTicks = 0;
        lastDiscussionTick = tick;
        allowMeetingMovement();
    }

    void allowMeetingMovement() {
        for (GamePlayer player : session.players()) {
            if (executionBoard.contains(player.id())) continue;
            session.positionController().assign(player.id(),
                PositionAssignments.corrective(PositionKind.FREE, session.map().meetingArea()));
        }
    }

    private void beginReturnToSeats(long tick) {
        PositionTiming timing = new PositionTiming(session.config().nominationReturnToSeatsTicks());
        returnToSeatsDeadline = TickMath.deadline(tick, timing.arrivalTicks());
        for (GamePlayer player : session.players()) {
            if (executionBoard.contains(player.id())) continue;
            session.positionController().assignAndTransition(player.id(),
                PositionAssignments.corrective(PositionKind.MEETING_SEAT, session.slot(player).meetingSeat()),
                tick, timing);
        }
        state = MeetingState.RETURNING_TO_SEATS;
    }

    private void tickReturnToSeats(long tick) {
        if (cancelDeadNomination(tick)) return;
        if (tick >= returnToSeatsDeadline) session.positionController().forceAllIntoPosition();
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
            case EXECUTION_POSITIONING -> tickExecutionPositioning(tick);
            case EXECUTING -> tickExecution(tick);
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
        if (tick >= positioningForceDeadline) {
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
        if (session.journal() != null) session.journal().nominationPlacementEffectActivated(currentNomination, effect.effect());
    }

    public void skipPhase() {
        if (state == MeetingState.EXECUTION_POSITIONING || state == MeetingState.EXECUTING) {
            throw VeiledOperationException.translated("error.veiled.game.execution_cannot_be_skipped");
        }
        if (state == MeetingState.FINISHED) {
            throw VeiledOperationException.translated("error.veiled.game.meeting_already_finished");
        }
        if (state == MeetingState.NOMINATION_PENDING || state == MeetingState.VOTING) {
            throw VeiledOperationException.translated("error.veiled.game.nomination_cannot_be_skipped");
        }
        if (session.prompts().hasPending()) {
            throw VeiledOperationException.translated("error.veiled.game.resolve_prompts_before_skipping");
        }
        session.audit("admin_skip_phase", "MEETING:" + state);
        if (state == MeetingState.POSITIONING) {
            session.positionController().forceAllIntoPosition();
            positioningDeadline = session.currentTick();
            beginDiscussion(session.currentTick());
        } else {
            earlyEnd.cancelEarlyEndVote("admin_skip_phase");
            startExecution(session.currentTick());
        }
        session.views().publishAll();
    }

    void startExecution(long tick) {
        earlyEnd.earlyEndVote = null;
        pendingExecutions = executionBoard.executionOrder();
        executionIndex = 0;
        if (session.journal() != null) session.journal().executionOrder(pendingExecutions);
        if (pendingExecutions.isEmpty()) {
            finishMeeting();
            return;
        }
        PositionTiming timing = new PositionTiming(
            session.config().executionPositioningTicks()
        );
        allowMeetingMovement();
        positionExecutionBoard(pendingExecutions, tick, timing);
        executionPositioningDeadline = TickMath.deadline(tick,
            Math.max(session.config().executionPositioningTicks(), session.config().triggeredPromptTimeoutTicks()));
        executionPositioningForceDeadline = executionPositioningDeadline;
        state = MeetingState.EXECUTION_POSITIONING;
        session.playersBySeat().stream().filter(player -> player.alive() && player.abilities().stream()
            .anyMatch(ability -> ability.definition().id().equals("councillor_veto") && ability.hasUses()))
            .map(GamePlayer::id).forEach(pendingVetoes::addLast);
        while (offerNextVeto()) { }
        session.views().publishAll();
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
                PositionAssignments.corrective(PositionKind.EXECUTION_SLOT, region),
                tick, timing);
        }
    }

    PositionTiming boardTransitionTiming() {
        return new PositionTiming(session.config().executionPositioningTicks());
    }

    private void tickExecutionPositioning(long tick) {
        if (!session.resolution().stable()) return;
        if (offerNextVeto()) return;
        if (tick < executionPositioningDeadline) return;
        if (pendingExecutions.isEmpty()) { finishMeeting(); return; }
        List<UUID> players = livingPendingExecutions().stream().map(BoardEntry::nominee).toList();
        if (session.positionController().allConnectedPlayersInside(
                players.stream().map(session::player).toList())) {
            beginExecuting(tick);
            return;
        }
        if (tick >= executionPositioningForceDeadline) {
            session.positionController().forceIntoPosition(players);
            beginExecuting(tick);
        }
    }

    private void beginExecuting(long tick) {
        state = MeetingState.EXECUTING;
        nextExecutionEndTick = TickMath.deadline(tick, session.config().executionIntervalTicks());
        session.views().publishAll();
    }

    private void tickExecution(long tick) {
        if (!session.resolution().stable()) return;
        if (pendingExecution != null) {
            completeExecution(tick);
            return;
        }
        if (tick < nextExecutionEndTick) return;
        BoardEntry next = nextLivingScheduledExecution();
        if (next == null) {
            finishMeeting();
            return;
        }
        session.positionController().forceIntoPosition(List.of(next.nominee()));
        pendingExecution = session.executePlayerRecord(next.nominee(), next.nominationId());
        if (pendingExecution == null) {
            executionBoard.remove(next.nominee());
            return;
        }
        if (session.resolution().stable()) completeExecution(tick);
    }

    private void completeExecution(long tick) {
        UUID executed = pendingExecution.player();
        pendingExecution = null;
        executionBoard.remove(executed);
        if (session.phase() == MatchPhase.GAME_END) {
            executionBoard.clear();
            session.views().publishAll();
            return;
        }
        session.positionController().assign(executed,
            PositionAssignments.corrective(PositionKind.FREE, session.map().meetingArea()));
        if (session.checkWinConditions()) {
            session.ledger().meeting(session.factContext(), new MeetingRecord(session.round(), executionAttemptsPerformed));
            state = MeetingState.FINISHED;
            executionBoard.clear();
            session.beginGameEnd();
            return;
        }
        boolean hasLivingExecution = pendingExecutions.subList(executionIndex, pendingExecutions.size())
            .stream()
            .anyMatch(entry -> session.player(entry.nominee()).alive());
        if (!hasLivingExecution) finishMeeting();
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

    private void repositionLivingScheduledExecutions() {
        positionExecutionBoard(livingPendingExecutions(), session.currentTick(),
            boardTransitionTiming());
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
        if (session.journal() != null) session.journal().nomination(nominator, nominee);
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
        beginReturnToSeats(session.currentTick());
        session.presentation().setNomineeGlow(nominee, true);
        session.presentation().splashAll("splash.veiled.nomination.title",
            "splash.veiled.nomination.subtitle", session.playerName(nominee),
            net.methanium.veiled.network.notice.UiNoticePriority.NOMINATION, "nomination");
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
    public void registerExecutionAttempt() { executionAttemptsPerformed++; }

    public long remainingTicks(long tick) {
        return switch (state) {
            case POSITIONING -> Math.max(0, positioningDeadline - tick);
            case DISCUSSION -> discussionRemainingTicks;
            case NOMINATION_PENDING -> Math.max(0, nominationEndTick - tick);
            case RETURNING_TO_SEATS -> Math.max(0, returnToSeatsDeadline - tick);
            case VOTING -> Math.max(0, voting.currentTurnEndTick - tick);
            case EXECUTION_POSITIONING -> Math.max(0, executionPositioningDeadline - tick);
            case EXECUTING -> Math.max(0, nextExecutionEndTick - tick);
            case FINISHED -> 0;
        };
    }

    private void finishMeeting() {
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
        session.schedule().settleDeaths(net.methanium.veiled.game.schedule.PhaseOccurrence.execution(session.round()));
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
    private boolean offerNextVeto() {
        if (pendingVetoes.isEmpty() || pendingExecutions.isEmpty()) return false;
        UUID councillor = pendingVetoes.removeFirst();
        session.resolveEvent(new GameEvent.ExecutionBoardFinalized(session.round(), councillor));
        return true;
    }
    public void veto(UUID player, long nominationId) {
        var entry = boardEntry(player);
        if (state != MeetingState.EXECUTION_POSITIONING || entry == null || entry.nominationId() != nominationId)
            throw new IllegalStateException("Stale execution-board veto");
        executionBoard.remove(player);
        pendingExecutions = pendingExecutions.stream().filter(value -> value.nominationId() != nominationId).toList();
        allowMeetingMovement();
        repositionLivingScheduledExecutions();
    }
    public int executionSlotCount() { return executionBoard.capacity(); }

    public void clearPendingNomineePresentation() {
        UUID nominee = voting.currentVote != null ? voting.currentVote.nominee() : currentNomination == null ? null : currentNomination.nominee();
        if (nominee != null) session.presentation().setNomineeGlow(nominee, false);
    }

    public List<UUID> createVotingOrder(UUID nomineeId) { return voting.createVotingOrder(nomineeId); }
}
