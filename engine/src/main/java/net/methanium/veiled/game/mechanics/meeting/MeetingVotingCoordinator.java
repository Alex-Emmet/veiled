package net.methanium.veiled.game.mechanics.meeting;

import net.methanium.veiled.game.history.output.CommittedHistoryBatch;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.meeting.board.BoardEntry;
import net.methanium.veiled.game.mechanics.meeting.board.BoardPlacementResolution;
import net.methanium.veiled.game.mechanics.meeting.board.BoardPlacementResolver;
import net.methanium.veiled.game.mechanics.meeting.board.BoardUpdate;
import net.methanium.veiled.game.mechanics.meeting.voting.state.BaseVoteCause;
import net.methanium.veiled.game.mechanics.meeting.voting.state.CountedVote;
import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;
import net.methanium.veiled.game.mechanics.meeting.voting.state.FirstYesConsumption;
import net.methanium.veiled.game.mechanics.meeting.voting.state.LockedVote;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteChangeCause;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteEvaluation;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteLockContext;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteModifierSnapshot;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteProgress;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.random.TickMath;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.history.information.RegistrationSnapshot;
import net.methanium.veiled.game.history.meeting.VoteRecord;
import net.methanium.veiled.game.history.meeting.VoteOutcomeRecord;
import net.methanium.veiled.game.history.role.RoleSnapshot;
import net.methanium.veiled.game.content.role.definition.RoleModifierBinding;
import net.methanium.veiled.game.participant.player.GamePlayer;

final class MeetingVotingCoordinator {
    private final GameSession session;
    private final MeetingController meeting;
    VoteSession currentVote;
    long currentTurnEndTick;
    long voteSettlementTick;
    private net.methanium.veiled.game.history.meeting.BallotCheckpointRecord lastCheckpoint;
    final Map<UUID, RoleSnapshot> voteRoleSnapshots = new HashMap<>();
    final Map<UUID, RegistrationSnapshot> voteRegistrationSnapshots = new HashMap<>();
    final Map<UUID, net.methanium.veiled.game.history.information.ObserverRegistrationSnapshot> observerRegistrationSnapshots = new HashMap<>();

    MeetingVotingCoordinator(GameSession session, MeetingController meeting) {
        this.session = session;
        this.meeting = meeting;
    }

    MeetingDisplaySnapshot displaySnapshot() {
        var vote = currentVote;
        if (session.phase() != net.methanium.veiled.game.session.state.MatchPhase.MEETING
                || meeting.state() != MeetingState.VOTING || vote == null) return null;
        var intents = vote.lockedIntents();
        var rows = vote.order().stream()
            .filter(intents::containsKey)
            .map(id -> new MeetingDisplaySnapshot.ShownVote(id, intents.get(id)))
            .toList();
        boolean settling = vote.settling() || !session.resolution().stable();
        UUID voter = settling ? null : vote.currentVoter();
        long remaining = voter == null ? -1 : meeting.remainingTicks(session.currentTick());
        return new MeetingDisplaySnapshot(vote.nomination().nominationId(), vote.nominee(), vote.order(), rows, voter, remaining, settling);
    }

    void tickVoting(long tick) {
        if (currentVote == null) {
            throw new IllegalStateException("Voting state without VoteSession");
        }
        if (currentVote.settling()) return;
        if (currentVote.complete()) {
            resolveVote(tick);
            return;
        }
        if (tick >= currentTurnEndTick) lockCurrentVoter(tick);
    }

    void lockCurrentVoter(long tick) {
        voteSettlementTick = tick;
        UUID voterId = currentVote.currentVoter();
        if (voterId == null) {
            throw new IllegalStateException("Attempted to lock a completed vote");
        }
        GamePlayer voter = session.player(voterId);
        VoteIntent intent = session.handState(voterId) == HandState.UP ? VoteIntent.YES : VoteIntent.NO;
        GamePlayer nominee = session.player(currentVote.nominee());
        if (nominee.alive() && nominee.role().definition().id().equals("provocateur")) {
            var query = session.registration().beginQuery(nominee.id());
            var resolution = query.resolve(voter.id());
            var trace = query.trace().getFirst();
            observerRegistrationSnapshots.put(voterId, new net.methanium.veiled.game.history.information.ObserverRegistrationSnapshot(
                nominee.id(), RegistrationSnapshot.from(resolution)));
            session.ledger().causalFact(session.factContext(), new net.methanium.veiled.game.history.information.RegistrationCheckRecord(
                nominee.id(), null, "provocateur_vote_registration", voter.id(), trace));
        }
        boolean aliveAtLock = voter.alive();
        boolean consumedDeadYes = false;
        boolean baseYes = false;
        BaseVoteCause baseCause;
        if (intent == VoteIntent.NO) baseCause = BaseVoteCause.SHOWN_NO;
        else if (session.participation().contributesVote(voter)) {
            baseYes = true;
            baseCause = BaseVoteCause.LIVING_VOTE;
        } else if (session.participation().devoured(voter)) baseCause = BaseVoteCause.DEVOURED;
        else if (session.participation().canSpendDeadYes(voter) && voter.voting().consumeDeadYes()) {
            baseYes = true;
            consumedDeadYes = true;
            baseCause = BaseVoteCause.GHOST_VOTE_SPENT;
        } else baseCause = BaseVoteCause.NO_GHOST_VOTES;
        LockedVote locked = new LockedVote(voterId, intent, aliveAtLock, baseYes, consumedDeadYes,
            currentVote.nextLockSequence(), snapshot(voterId), registrationSnapshot(voterId),
            snapshotVoteModifiers(voter), baseCause);
        voteRoleSnapshots.put(voterId, locked.roleSnapshot());
        voteRegistrationSnapshots.put(voterId, locked.registrationSnapshot());
        currentVote.lock(locked);
        VoteChangeCause baseCauseSource = baseCause == BaseVoteCause.DEVOURED
            ? session.statuses().find(voter, net.methanium.veiled.game.content.core.CoreStatuses.DEVOURED)
                .map(status -> new VoteChangeCause("devoured", status.source().actor(), null, status.source().abilityId()))
                .orElse(null) : null;
        session.ledger().causalFact(session.factContext(), new net.methanium.veiled.game.history.meeting.VoteLockedRecord(
            currentVote.nomination().nominationId(), voterId, intent, aliveAtLock, baseYes, consumedDeadYes,
            baseCause, locked.sequence(), locked.roleSnapshot(), locked.registrationSnapshot(),
            locked.modifierSnapshots().stream().map(VoteModifierSnapshot::id).toList(), baseCauseSource));
        session.presentation().playVoteSound(voterId, intent);
        session.audit("vote_lock", voterId + ":" + intent + ":alive=" + aliveAtLock + ":baseYes=" + baseYes);
        currentVote.advance();
        currentVote.beginSettlement();
        session.resolveEvent(new GameEvent.VoteLocked(voterId, currentVote.nominee(),
            currentVote.nomination().nominationId(), intent, baseYes));
    }

    List<VoteModifierSnapshot> snapshotVoteModifiers(GamePlayer voter) {
        if (voter.role() == null) return List.of();
        VoteLockContext context = new VoteLockContext(session, voter);
        var snapshots = new ArrayList<VoteModifierSnapshot>(voter.role().functionalDefinition().voteModifiers().stream()
            .filter(binding -> binding.active(session, voter))
            .map(binding -> VoteModifierSnapshot.named(binding.id(), binding.modifier().snapshot(context)))
            .toList());
        snapshots.addAll(session.voteEffects().forVoter(voter.id()));
        return List.copyOf(snapshots);
    }

    void onResolutionStable() {
        if (meeting.state != MeetingState.VOTING || currentVote == null || !currentVote.settling()) return;
        VoteProgress previous = currentVote.progress();
        VoteEvaluation evaluation = new VoteResolver().evaluate(session, currentVote);
        VoteProgress next = evaluation.progress();
        currentVote.setEvaluation(evaluation);
        if (!next.equals(previous)) {
            if (previous.livingCount() > 0 && previous.livingCount() != next.livingCount()) {
                currentVote.markWinCheckPending();
            }
            session.audit("vote_progress", currentVote.nominee() + ":yes=" + next.yesCount()
                + ":required=" + next.requiredCount() + ":qualified=" + next.qualified());
            session.resolveEvent(new GameEvent.VoteProgressed(currentVote.nominee(), previous, next));
            return;
        }
        currentVote.finishSettlement();
        recordCheckpoint();
        if (currentVote.consumeWinCheckPending() && session.checkWinConditions()) {
            session.host().resumeWorldTime();
            meeting.state = MeetingState.FINISHED;
            session.beginGameEnd();
        } else if (currentVote.complete()) {
            resolveVote(Math.max(voteSettlementTick, session.currentTick()));
        } else {
            beginCurrentVoterTurn(Math.max(voteSettlementTick, session.currentTick()));
        }
    }

    void resolveVote(long tick) {
        VoteProgress resolution = currentVote.progress();
        if (resolution.effectiveVotes().containsValue(EffectiveVoteState.PENDING)) {
            throw new IllegalStateException("Completed vote still contains pending votes");
        }
        GamePlayer nominee = session.player(currentVote.nominee());
        for (CountedVote counted : currentVote.evaluation().votes()) {
            LockedVote vote = currentVote.lockedVotes().get(counted.voter());
            UUID voter = vote.voter();
            for (var rule : counted.pendingConsumptions()) {
                if (session.voteEffects().consumed(rule)) continue;
                session.ledger().causalFact(session.factContext(), new FirstYesConsumption(session.round(),
                    currentVote.nomination().nominationId(), rule));
            }
            for (var change : counted.changes()) {
                session.ledger().causalFact(session.factContext(),
                    new net.methanium.veiled.game.history.meeting.VoteModificationRecord(session.round(),
                        currentVote.nomination().nominationId(), voter, change.cause().reasonId(), change.before(), change.after()));
            }
            boolean effectiveYes = resolution.effectiveVotes().get(voter) == EffectiveVoteState.YES;
            session.ledger().vote(session.factContext(), new VoteRecord(session.round(), currentVote.nomination().nominationId(), nominee.id(), voter,
                vote.intent(), vote.aliveAtLock(), vote.consumedDeadYes(), vote.baseYes(), effectiveYes,
                voteRoleSnapshots.get(voter),
                voteRegistrationSnapshots.get(voter),
                java.util.Optional.ofNullable(observerRegistrationSnapshots.get(voter)).stream().toList()));
        }
        BoardPlacementResolution placement = new BoardPlacementResolver().resolve(session, currentVote);
        BoardUpdate update;
        if (!nominee.alive()) update = new BoardUpdate.Rejected(BoardUpdate.RejectionReason.NOMINEE_NOT_LIVING, null);
        else if (!placement.blocks().isEmpty()) update = new BoardUpdate.Rejected(BoardUpdate.RejectionReason.QUALIFICATION_BLOCKED, null);
        else if (!placement.ordinaryThresholdMet() && !placement.thresholdBypassed())
            update = new BoardUpdate.Rejected(BoardUpdate.RejectionReason.PASSING_THRESHOLD_NOT_MET, placement.requiredForQualification());
        else update = meeting.executionBoard.consider(new BoardEntry(nominee.id(), placement.placementScore(),
            currentVote.nomination().nominationId()));
        BoardEntry admitted = switch (update) {
            case BoardUpdate.Added added -> added.entry();
            case BoardUpdate.Replaced replaced -> replaced.added();
            case BoardUpdate.Rejected ignored -> null;
        };
        List<UUID> shownYes = currentVote.lockedIntents().entrySet().stream()
            .filter(entry -> entry.getValue() == VoteIntent.YES).map(Map.Entry::getKey).toList();
        List<UUID> countedYes = resolution.effectiveVotes().entrySet().stream()
            .filter(entry -> entry.getValue() == EffectiveVoteState.YES).map(Map.Entry::getKey).toList();
        Integer scoreRequiredForBoard = switch (update) {
            case BoardUpdate.Added ignored -> placement.requiredForQualification();
            case BoardUpdate.Replaced replaced -> Math.max(placement.requiredForQualification(), replaced.removed().placementScore() + 1);
            case BoardUpdate.Rejected rejected -> rejected.requiredPlacementScore();
        };
        var rejectionReason = update instanceof BoardUpdate.Rejected rejected
            ? net.methanium.veiled.game.history.meeting.VoteBoardRejectionReason.valueOf(rejected.reason().name()) : null;
        VoteOutcomeRecord outcome = session.ledger().voteOutcome(session.round(), currentVote.nomination().nominationId(), session.currentTick(),
            nominee.id(), shownYes, countedYes, resolution.yesCount(), placement.requiredForQualification(),
            scoreRequiredForBoard, !(update instanceof BoardUpdate.Rejected), placement.placementScore(),
            placement.thresholdBypassed(), placement.blocks().stream().map(block -> new net.methanium.veiled.game.history.meeting.QualificationBlockRecord(
                block.sourceActor(), block.sourceRoleId(), block.ruleId(), block.sourceAbilityInstanceId(),
                block.sourceAbilityId(), block.statusId(), block.statusAppliedRound())).toList(), rejectionReason);
        session.ledger().causalFact(session.factContext(), new net.methanium.veiled.game.history.meeting.BallotCloseRecord(
            currentVote.nomination().nominationId(), net.methanium.veiled.game.history.meeting.BallotCloseRecord.Status.COMPLETED, update));
        if (session.journal() != null) {
            session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.VoteResolved(outcome, update)));
        }

        meeting.clearPendingNomineePresentation();
        session.host().resumeWorldTime();

        session.audit("board_update", update.getClass().getSimpleName() + ":" + nominee.id());
        meeting.currentNomination = null;
        currentVote = null;
        meeting.discussionRemainingTicks = Math.max(meeting.discussionRemainingTicks,
            session.config().postNominationMinimumTicks());
        meeting.state = MeetingState.DISCUSSION;
        meeting.lastDiscussionTick = tick;
        meeting.allowMeetingMovement();
        if (admitted != null) {
            session.resolveEvent(new GameEvent.PlayerAddedToExecutionBoard(
                admitted.nominee(), admitted.nominationId()));
            if (session.phase() != net.methanium.veiled.game.session.state.MatchPhase.MEETING) return;
        }
        meeting.positionExecutionBoard(meeting.executionBoard.executionOrder(), tick, meeting.boardTransitionTiming());
        session.views().publishAll();
    }

    void startVote(UUID nominee, long tick) {
        session.presentation().clearDefendingSpeaker();
        observerRegistrationSnapshots.clear();
        currentVote = new VoteSession(meeting.currentNomination, createVotingOrder(nominee));
        lastCheckpoint = null;
        currentVote.setEvaluation(new VoteResolver().evaluate(session, currentVote));
        recordCheckpoint();
        meeting.state = MeetingState.VOTING;
        session.host().pauseWorldTime();
        beginCurrentVoterTurn(tick);
    }

    void recordCheckpoint() {
        var progress = currentVote.progress();
        var rows = currentVote.evaluation().votes().stream().map(vote ->
            new net.methanium.veiled.game.history.meeting.BallotCheckpointRecord.Row(vote.voter(), vote.shown(),
                vote.counted(), vote.baseCause(), vote.changes())).toList();
        var checkpoint = new net.methanium.veiled.game.history.meeting.BallotCheckpointRecord(
            currentVote.nomination().nominationId(), currentVote.order(), rows, progress.yesCount(),
            progress.livingCount(), progress.requiredCount(), progress.qualified());
        if (!checkpoint.equals(lastCheckpoint)) {
            session.ledger().causalFact(session.factContext(), checkpoint);
            lastCheckpoint = checkpoint;
        }
    }

    void closeInterruptedBallot() {
        if (currentVote == null) return;
        session.ledger().causalFact(session.factContext(), new net.methanium.veiled.game.history.meeting.BallotCloseRecord(
            currentVote.nomination().nominationId(), net.methanium.veiled.game.history.meeting.BallotCloseRecord.Status.INTERRUPTED_BY_MATCH_END, null));
        currentVote = null;
    }

    void beginCurrentVoterTurn(long tick) {
        long step = session.config().voterTurnStepTicks();
        long minSteps = session.config().voterTurnMinTicks() / step;
        long maxSteps = session.config().voterTurnMaxTicks() / step;
        long steps = session.random(net.methanium.veiled.game.session.random.RandomDomain.PRESENTATION_DELAY)
            .betweenInclusive(minSteps, maxSteps);
        long duration = Math.multiplyExact(steps, step);
        currentTurnEndTick = TickMath.deadline(tick, duration);
        session.views().publishAll();
    }

    RoleSnapshot snapshot(UUID playerId) {
        var definition = session.player(playerId).role().definition();
        return new RoleSnapshot(definition.id(), definition.team(), definition.archetype());
    }

    RegistrationSnapshot registrationSnapshot(UUID playerId) {
        return RegistrationSnapshot.from(session.registration().beginQuery(playerId).resolve(playerId));
    }

    List<UUID> createVotingOrder(UUID nomineeId) {
        List<GamePlayer> seats = session.playersBySeat();
        int nomineeSeat = seats.indexOf(session.player(nomineeId));
        List<UUID> result = new ArrayList<>();
        for (int offset = 1; offset <= seats.size(); offset++) {
            UUID id = seats.get((nomineeSeat + offset) % seats.size()).id();
            result.add(id);
        }
        return result;
    }

}
