package net.methanium.veiled.game.meeting;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.TickMath;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.history.MeetingRecord;
import net.methanium.veiled.game.history.NominationRecord;
import net.methanium.veiled.game.history.RegistrationSnapshot;
import net.methanium.veiled.game.history.VoteRecord;
import net.methanium.veiled.game.history.VoteOutcomeRecord;
import net.methanium.veiled.game.history.RoleSnapshot;
import net.methanium.veiled.game.role.RoleModifierBinding;
import net.methanium.veiled.game.action.NominationPlacementEffect;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.map.PositionKind;
import net.methanium.veiled.map.MapCapacity;
import net.methanium.veiled.position.PositionAssignment;
import net.methanium.veiled.position.PositionTiming;
import net.methanium.veiled.server.GameRuleException;

public final class MeetingController {

    private final GameSession session;
    private final ExecutionBoard executionBoard;
    private MeetingState state = MeetingState.POSITIONING;
    private VoteSession currentVote;
    private NominationSession currentNomination;
    private long discussionRemainingTicks;
    private long lastDiscussionTick;
    private EarlyEndVote earlyEndVote;
    private final Map<UUID, Integer> earlyEndCalls = new HashMap<>();
    private long currentTurnEndTick;
    private long voteSettlementTick;
    private long nominationEndTick;
    private long positioningDeadline;
    private long positioningForceDeadline;
    private long executionPositioningDeadline;
    private long executionPositioningForceDeadline;
    private long nextNominationId;
    private List<BoardEntry> pendingExecutions = List.of();
    private int executionIndex;
    private long nextExecutionEndTick;
    private int executionsPerformed;
    private long carriedDiscussionTicks;
    private final Map<UUID, RoleSnapshot> voteRoleSnapshots = new HashMap<>();
    private final Map<UUID, RegistrationSnapshot> voteRegistrationSnapshots = new HashMap<>();

    public MeetingController(GameSession session) {
        this.session = session;
        executionBoard = new ExecutionBoard(MapCapacity.executionSlots(session.map(), session.config()));
    }

    public void begin(long tick) {
        begin(tick, 0);
    }

    public void begin(long tick, long carriedDayTicks) {
        clearPendingNomineePresentation();
        state = MeetingState.POSITIONING;
        currentVote = null;
        discussionRemainingTicks = 0;
        earlyEndVote = null;
        earlyEndCalls.clear();
        pendingExecutions = List.of();
        executionIndex = 0;
        executionsPerformed = 0;
        voteRoleSnapshots.clear();
        voteRegistrationSnapshots.clear();
        currentNomination = null;
        executionBoard.clear();
        carriedDiscussionTicks = Math.max(0, carriedDayTicks);
        assignInitialPositions(tick);
        if (session.positionController().allConnectedPlayersInside(session.players())) {
            beginDiscussion(tick);
        }
    }

    public void removeDeadExecutionBoardOccupants() {
        List<UUID> dead = executionBoard.executionOrder().stream()
            .map(BoardEntry::nominee)
            .filter(player -> !session.player(player).alive())
            .toList();
        if (dead.isEmpty()) return;

        dead.forEach(executionBoard::remove);
        switch (state) {
            case POSITIONING, DISCUSSION, NOMINATION_PENDING, VOTING -> {
                dead.forEach(player -> positionMeetingSeat(player, session.currentTick()));
                positionExecutionBoard(executionBoard.executionOrder(), session.currentTick(),
                    boardTransitionTiming());
            }
            case EXECUTION_POSITIONING -> repositionLivingScheduledExecutions();
            case EXECUTING, FINISHED -> { }
        }
        session.views().publishAll();
    }

    private void assignInitialPositions(long tick) {
        PositionTiming timing = new PositionTiming(
            session.config().meetingPositioningTicks(),
            session.config().positionPullTicks()
        );
        for (GamePlayer player : session.players()) {
            session.positionController().assignAndTransition(
                player.id(),
                new PositionAssignment(PositionKind.MEETING_SEAT,
                    session.slot(player).meetingSeat(), true),
                tick, timing);
        }
        positioningDeadline = TickMath.deadline(tick, session.config().meetingPositioningTicks());
        positioningForceDeadline = TickMath.deadline(positioningDeadline, session.config().positionPullTicks());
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
    }

    public void tick(long tick) {
        switch (state) {
            case POSITIONING -> tickPositioning(tick);
            case DISCUSSION -> tickDiscussion(tick);
            case NOMINATION_PENDING -> tickNominationPending(tick);
            case VOTING -> tickVoting(tick);
            case EXECUTION_POSITIONING -> tickExecutionPositioning(tick);
            case EXECUTING -> tickExecution(tick);
            case FINISHED -> {}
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
            cancelEarlyEndVote("discussion_expired");
            startExecution(tick);
            return;
        }
        if (earlyEndVote == null) return;
        // Consensus on the final tick still counts.
        if (earlyEndConsensusReached()) {
            completeEarlyEnd(tick);
        } else if (tick >= earlyEndVote.endTick()) {
            session.audit("early_end_expired", earlyEndVote.caller().toString());
            earlyEndVote = null;
            session.views().publishAll();
        }
    }

    private void tickNominationPending(long tick) {
        if (currentNomination == null || !session.player(currentNomination.nominee()).alive()) {
            clearPendingNomineePresentation();
            currentNomination = null;
            state = MeetingState.DISCUSSION;
            lastDiscussionTick = tick;
            return;
        }
        if (tick >= nominationEndTick) startVote(currentNomination.nominee(), tick);
    }

    private void tickVoting(long tick) {
        if (currentVote == null) {
            throw new IllegalStateException("VOTING state without VoteSession");
        }
        if (currentVote.settling()) return;
        if (currentVote.complete()) {
            resolveVote(tick);
            return;
        }
        if (tick >= currentTurnEndTick) lockCurrentVoter(tick);
    }

    private void lockCurrentVoter(long tick) {
        voteSettlementTick = tick;
        UUID voterId = currentVote.currentVoter();
        if (voterId == null) {
            throw new IllegalStateException("Attempted to lock a completed vote");
        }
        GamePlayer voter = session.player(voterId);
        VoteIntent intent = session.handState(voterId) == HandState.UP ? VoteIntent.YES : VoteIntent.NO;
        boolean aliveAtLock = voter.alive();
        boolean consumedDeadYes = false;
        boolean baseYes = intent == VoteIntent.YES && aliveAtLock;
        if (intent == VoteIntent.YES && !aliveAtLock && voter.voting().consumeDeadYes()) {
            baseYes = true;
            consumedDeadYes = true;
        }
        LockedVote locked = new LockedVote(voterId, intent, aliveAtLock, baseYes, consumedDeadYes,
            currentVote.nextLockSequence(), snapshot(voterId), registrationSnapshot(voterId),
            snapshotVoteModifiers(voter));
        voteRoleSnapshots.put(voterId, locked.roleSnapshot());
        voteRegistrationSnapshots.put(voterId, locked.registrationSnapshot());
        currentVote.lock(locked);
        session.audit("vote_lock", voterId + ":" + intent + ":alive=" + aliveAtLock + ":baseYes=" + baseYes);
        currentVote.advance();
        currentVote.beginSettlement();
        session.resolveEvent(new GameEvent.VoteLocked(voterId, currentVote.nominee(),
            currentVote.nomination().nominationId(), intent, baseYes));
    }

    private List<VoteModifierSnapshot> snapshotVoteModifiers(GamePlayer voter) {
        if (voter.role() == null) return List.of();
        VoteLockContext context = new VoteLockContext(session, voter);
        return voter.role().definition().voteModifiers().stream()
            .filter(binding -> binding.active(session, voter))
            .map(RoleModifierBinding::modifier)
            .map(modifier -> modifier.snapshot(context))
            .toList();
    }

    public void onResolutionStable() {
        if (state != MeetingState.VOTING || currentVote == null || !currentVote.settling()) return;
        VoteProgress previous = currentVote.progress();
        VoteProgress next = new VoteResolver().resolveProgress(session, currentVote);
        if (!next.equals(previous)) {
            if (previous.livingCount() > 0 && previous.livingCount() != next.livingCount()) {
                currentVote.markWinCheckPending();
            }
            currentVote.setProgress(next);
            session.audit("vote_progress", currentVote.nominee() + ":yes=" + next.yesCount()
                + ":required=" + next.requiredCount() + ":qualified=" + next.qualified());
            session.resolveEvent(new GameEvent.VoteProgressed(currentVote.nominee(), previous, next));
            return;
        }
        currentVote.finishSettlement();
        if (currentVote.consumeWinCheckPending() && session.checkWinConditions()) {
            session.host().resumeWorldTime();
            state = MeetingState.FINISHED;
            session.beginGameEnd();
        } else if (currentVote.complete()) {
            resolveVote(Math.max(voteSettlementTick, session.currentTick()));
        } else {
            beginCurrentVoterTurn(Math.max(voteSettlementTick, session.currentTick()));
        }
    }

    private void resolveVote(long tick) {
        VoteProgress resolution = currentVote.progress();
        if (resolution.effectiveVotes().containsValue(EffectiveVoteState.PENDING)) {
            throw new IllegalStateException("Completed vote still contains pending votes");
        }
        int yesVotes = resolution.yesCount();
        GamePlayer nominee = session.player(currentVote.nominee());
        for (LockedVote vote : currentVote.lockedVotes().values()) {
            UUID voter = vote.voter();
            boolean effectiveYes = resolution.effectiveVotes().get(voter) == EffectiveVoteState.YES;
            session.ledger().vote(session.factContext(), new VoteRecord(session.round(), currentVote.nomination().nominationId(), nominee.id(), voter,
                vote.intent(), vote.aliveAtLock(), vote.consumedDeadYes(), vote.baseYes(), effectiveYes,
                voteRoleSnapshots.get(voter),
                voteRegistrationSnapshots.get(voter)));
        }
        BoardPlacementResolution placement = new BoardPlacementResolver().resolve(session, currentVote);
        BoardUpdate update = nominee.alive() && placement.qualifies()
            ? executionBoard.consider(new BoardEntry(nominee.id(), placement.placementScore(), currentVote.nomination().nominationId()))
            : new BoardUpdate.Rejected();
        List<UUID> shownYes = currentVote.lockedIntents().entrySet().stream()
            .filter(entry -> entry.getValue() == VoteIntent.YES).map(Map.Entry::getKey).toList();
        List<UUID> countedYes = resolution.effectiveVotes().entrySet().stream()
            .filter(entry -> entry.getValue() == EffectiveVoteState.YES).map(Map.Entry::getKey).toList();
        int qualificationScore = switch (update) {
            case BoardUpdate.Added ignored -> resolution.requiredCount();
            case BoardUpdate.Replaced replaced -> Math.max(resolution.requiredCount(), replaced.removed().placementScore() + 1);
            case BoardUpdate.Rejected ignored -> Integer.MAX_VALUE;
        };
        VoteOutcomeRecord outcome = session.ledger().voteOutcome(session.round(), currentVote.nomination().nominationId(), session.currentTick(),
            nominee.id(), shownYes, countedYes, resolution.yesCount(), resolution.requiredCount(),
            qualificationScore, !(update instanceof BoardUpdate.Rejected), placement.placementScore(),
            placement.thresholdBypassed(), placement.blocks().stream().map(BoardQualificationBlock::source).toList());
        if (session.journal() != null) {
            session.journal().voteResolved(outcome, update);
        }

        if (update instanceof BoardUpdate.Replaced replaced) {
            positionMeetingSeat(replaced.removed().nominee(), session.currentTick());
        }
        if (!(update instanceof BoardUpdate.Rejected)) {
            positionExecutionBoard(executionBoard.executionOrder(), session.currentTick(),
                boardTransitionTiming());
        }
        clearPendingNomineePresentation();
        session.host().resumeWorldTime();

        session.audit("board_update", update.getClass().getSimpleName() + ":" + nominee.id());
        currentNomination = null;
        currentVote = null;
        discussionRemainingTicks = Math.max(discussionRemainingTicks,
            session.config().postNominationMinimumTicks());
        state = MeetingState.DISCUSSION;
        lastDiscussionTick = tick;
        session.views().publishAll();
    }

    public void applyPlacementEffect(NominationPlacementEffect effect) {
        if (currentNomination == null || currentNomination.nominationId() != effect.nominationId()) {
            throw new IllegalStateException("Placement effect targets stale nomination");
        }
        currentNomination.addPlacementEffect(effect.effect());
        if (session.journal() != null) session.journal().nominationPlacementEffectActivated(currentNomination, effect.effect());
    }

    private void startExecution(long tick) {
        earlyEndVote = null;
        pendingExecutions = executionBoard.executionOrder();
        executionIndex = 0;
        if (session.journal() != null) session.journal().executionOrder(pendingExecutions);
        if (pendingExecutions.isEmpty()) {
            finishMeeting();
            return;
        }
        PositionTiming timing = new PositionTiming(
            session.config().executionPositioningTicks(),
            session.config().positionPullTicks()
        );
        positionExecutionBoard(pendingExecutions, tick, timing);
        executionPositioningDeadline = TickMath.deadline(tick, session.config().executionPositioningTicks());
        executionPositioningForceDeadline = TickMath.deadline(executionPositioningDeadline,
            session.config().positionPullTicks());
        state = MeetingState.EXECUTION_POSITIONING;
        session.views().publishAll();
    }

    private void positionExecutionBoard(List<BoardEntry> entries, long tick, PositionTiming timing) {
        for (int index = 0; index < entries.size(); index++) {
            BoardEntry entry = entries.get(index);
            PositionAssignment current = session.positionFor(entry.nominee());
            var region = session.map().executionPositions().get(index);
            if (current != null && current.kind() == PositionKind.EXECUTION_SLOT
                    && current.region().equals(region)) continue;
            session.positionController().assignAndTransition(
                entry.nominee(),
                new PositionAssignment(PositionKind.EXECUTION_SLOT, region, true),
                tick, timing);
        }
    }

    private void positionMeetingSeat(UUID playerId, long tick) {
        GamePlayer player = session.player(playerId);
        PositionAssignment current = session.positionFor(playerId);
        if (current != null && current.kind() == PositionKind.MEETING_SEAT
                && current.region().equals(session.slot(player).meetingSeat())) return;
        session.positionController().assignAndTransition(
            playerId,
            new PositionAssignment(PositionKind.MEETING_SEAT,
                session.slot(player).meetingSeat(), true),
            tick,
            boardTransitionTiming());
    }

    private PositionTiming boardTransitionTiming() {
        return new PositionTiming(session.config().executionPositioningTicks(),
            session.config().positionPullTicks());
    }

    private void tickExecutionPositioning(long tick) {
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
        if (tick < nextExecutionEndTick) return;
        BoardEntry next = nextLivingScheduledExecution();
        if (next == null) {
            finishMeeting();
            return;
        }
        session.executePlayer(next.nominee());
        if (session.phase() == MatchPhase.GAME_END) return;
        if (session.checkWinConditions()) {
            session.ledger().meeting(session.factContext(), new MeetingRecord(session.round(), executionsPerformed));
            session.resolveEvent(new GameEvent.MeetingEnded(session.round(), executionsPerformed));
            state = MeetingState.FINISHED;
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
        if (!target.alive()) throw new GameRuleException("TARGET_DEAD");
        if (executionBoard.contains(nominee)) throw new GameRuleException("TARGET_ALREADY_ON_EXECUTION_BOARD");
        var rejection = NominationPolicy.rejection(session.ledger().nominationsInRound(session.round()),
            nominator, nominee, session.config());
        if (rejection.isPresent()) throw new GameRuleException("NOMINATION_" + rejection.get().name());
        cancelEarlyEndVote("nomination");
        if (session.journal() != null) session.journal().nomination(nominator, nominee);
        currentNomination = new NominationSession(nextNominationId++, nominator, nominee);
        nominationEndTick = TickMath.deadline(session.currentTick(), session.config().nominationDelayTicks());
        state = MeetingState.NOMINATION_PENDING;
        session.presentation().setNomineeGlow(nominee, true);
        session.presentation().splashAll("splash.veiled.nomination.title",
            "splash.veiled.nomination.subtitle", session.playerName(nominee));
        session.ledger().nomination(session.factContext(), new NominationRecord(session.round(), session.currentTick(),
            nominator, nominee, currentNomination.nominationId(), snapshot(nominator), registrationSnapshot(nominator)));
        session.resolveEvent(new GameEvent.PlayerNominated(nominator, nominee, session.round(), currentNomination.nominationId()));
        if (session.phase() != MatchPhase.MEETING) return;
        session.audit("nomination", nominator + ":" + nominee);
        session.views().publishAll();
    }

    public void callEarlyEnd(UUID callerId) {
        if (session.phase() != MatchPhase.MEETING || state != MeetingState.DISCUSSION) {
            throw new GameRuleException("EARLY_END_NOT_OPEN");
        }
        GamePlayer caller = session.findPlayer(callerId);
        if (caller == null) throw new GameRuleException("UNKNOWN_EARLY_END_CALLER");
        if (!caller.alive()) throw new GameRuleException("EARLY_END_GHOST_CANNOT_CALL");
        if (!caller.connected()) throw new GameRuleException("EARLY_END_CALLER_DISCONNECTED");
        if (earlyEndVote != null) throw new GameRuleException("EARLY_END_ALREADY_ACTIVE");
        int calls = earlyEndCalls.getOrDefault(callerId, 0);
        if (calls >= session.config().maxEarlyEndCallsByPlayer()) {
            throw new GameRuleException("EARLY_END_CALL_LIMIT_REACHED");
        }
        earlyEndCalls.put(callerId, calls + 1);
        earlyEndVote = new EarlyEndVote(callerId,
            TickMath.deadline(session.currentTick(), session.config().earlyEndVoteTicks()));
        session.audit("early_end_called", callerId.toString());
        if (earlyEndConsensusReached()) completeEarlyEnd(session.currentTick());
        else session.views().publishAll();
    }

    private boolean earlyEndConsensusReached() {
        List<GamePlayer> electorate = session.players().stream()
            .filter(GamePlayer::alive).filter(GamePlayer::connected).toList();
        return !electorate.isEmpty()
            && electorate.stream().allMatch(player -> session.handState(player.id()) == HandState.UP);
    }

    private void completeEarlyEnd(long tick) {
        UUID caller = earlyEndVote.caller();
        earlyEndVote = null;
        session.audit("early_end_passed", caller.toString());
        startExecution(tick);
    }

    private void cancelEarlyEndVote(String reason) {
        if (earlyEndVote == null) return;
        session.audit("early_end_cancelled", reason + ":" + earlyEndVote.caller());
        earlyEndVote = null;
    }

    public boolean earlyEndVoteActive() { return earlyEndVote != null; }

    public long earlyEndVoteRemainingTicks(long tick) {
        return earlyEndVote == null ? 0 : Math.max(0, earlyEndVote.endTick() - tick);
    }

    public boolean canCallEarlyEnd(UUID playerId) {
        if (session.phase() != MatchPhase.MEETING || state != MeetingState.DISCUSSION || earlyEndVote != null) return false;
        GamePlayer player = session.findPlayer(playerId);
        return player != null && player.alive() && player.connected()
            && earlyEndCalls.getOrDefault(playerId, 0) < session.config().maxEarlyEndCallsByPlayer();
    }

    public int nominationsRemaining(UUID nominator) {
        return NominationPolicy.remainingNominations(session.ledger().nominationsInRound(session.round()),
            nominator, session.config());
    }

    public boolean nominationBlockedByHistory(UUID nominator, UUID nominee) {
        return NominationPolicy.rejection(session.ledger().nominationsInRound(session.round()),
            nominator, nominee, session.config()).isPresent();
    }

    private void startVote(UUID nominee, long tick) {
        currentVote = new VoteSession(currentNomination, createVotingOrder(nominee));
        currentVote.setProgress(new VoteResolver().resolveProgress(session, currentVote));
        state = MeetingState.VOTING;
        session.host().pauseWorldTime();
        beginCurrentVoterTurn(tick);
    }

    private void beginCurrentVoterTurn(long tick) {
        long step = session.config().voterTurnStepTicks();
        long minSteps = session.config().voterTurnMinTicks() / step;
        long maxSteps = session.config().voterTurnMaxTicks() / step;
        long steps = session.random().betweenInclusive(minSteps, maxSteps);
        long duration = Math.multiplyExact(steps, step);
        currentTurnEndTick = TickMath.deadline(tick, duration);
        session.views().publishAll();
    }


    public MeetingState state() { return state; }
    public void registerExecution() { executionsPerformed++; }

    public long remainingTicks(long tick) {
        return switch (state) {
            case POSITIONING -> Math.max(0, positioningDeadline - tick);
            case DISCUSSION -> discussionRemainingTicks;
            case NOMINATION_PENDING -> Math.max(0, nominationEndTick - tick);
            case VOTING -> Math.max(0, currentTurnEndTick - tick);
            case EXECUTION_POSITIONING -> Math.max(0, executionPositioningDeadline - tick);
            case EXECUTING -> Math.max(0, nextExecutionEndTick - tick);
            case FINISHED -> 0;
        };
    }

    private void finishMeeting() {
            session.ledger().meeting(session.factContext(), new MeetingRecord(session.round(), executionsPerformed));
        session.resolveEvent(new GameEvent.MeetingEnded(session.round(), executionsPerformed));
        state = MeetingState.FINISHED;
        if (session.phase() == MatchPhase.GAME_END) return;
        if (session.checkWinConditions()) {
            session.beginGameEnd();
            return;
        }
        session.onMeetingFinished();
    }

    private RoleSnapshot snapshot(UUID playerId) {
        var definition = session.player(playerId).role().definition();
        return new RoleSnapshot(definition.id(), definition.team(), definition.archetype());
    }

    private RegistrationSnapshot registrationSnapshot(UUID playerId) {
        return RegistrationSnapshot.from(session.registration().beginQuery(playerId).resolve(playerId));
    }
    public UUID currentNominee() { return currentVote == null ? currentNomination == null ? null : currentNomination.nominee() : currentVote.nominee(); }
    public UUID currentVoter() { return currentVote == null ? null : currentVote.currentVoter(); }
    public long discussionRemainingTicks() { return discussionRemainingTicks; }
    public long nominationEndTick() { return state == MeetingState.NOMINATION_PENDING ? nominationEndTick : 0; }
    public List<UUID> boardOccupants() { return executionBoard.executionOrder().stream().map(BoardEntry::nominee).toList(); }
    public int executionSlotCount() { return executionBoard.capacity(); }

    public void clearPendingNomineePresentation() {
        UUID nominee = currentVote != null ? currentVote.nominee() : currentNomination == null ? null : currentNomination.nominee();
        if (nominee != null) session.presentation().setNomineeGlow(nominee, false);
    }

    public List<UUID> createVotingOrder(UUID nomineeId) {
        List<GamePlayer> seats = session.playersBySeat();
        int nomineeSeat = session.player(nomineeId).seatIndex();
        List<UUID> result = new ArrayList<>();
        for (int offset = 1; offset <= seats.size(); offset++) {
            UUID id = seats.get((nomineeSeat + offset) % seats.size()).id();
            result.add(id);
        }
        return result;
    }
}
