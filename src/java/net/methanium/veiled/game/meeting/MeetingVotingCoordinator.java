package net.methanium.veiled.game.meeting;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.TickMath;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.history.RegistrationSnapshot;
import net.methanium.veiled.game.history.VoteRecord;
import net.methanium.veiled.game.history.VoteOutcomeRecord;
import net.methanium.veiled.game.history.RoleSnapshot;
import net.methanium.veiled.game.role.RoleModifierBinding;
import net.methanium.veiled.game.player.GamePlayer;

final class MeetingVotingCoordinator {
    private final GameSession session;
    private final MeetingController meeting;
    VoteSession currentVote;
    long currentTurnEndTick;
    long voteSettlementTick;
    final Map<UUID, RoleSnapshot> voteRoleSnapshots = new HashMap<>();
    final Map<UUID, RegistrationSnapshot> voteRegistrationSnapshots = new HashMap<>();
    final Map<UUID, net.methanium.veiled.game.history.ObserverRegistrationSnapshot> observerRegistrationSnapshots = new HashMap<>();

    MeetingVotingCoordinator(GameSession session, MeetingController meeting) {
        this.session = session;
        this.meeting = meeting;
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
            observerRegistrationSnapshots.put(voterId, new net.methanium.veiled.game.history.ObserverRegistrationSnapshot(
                nominee.id(), RegistrationSnapshot.from(resolution)));
            session.ledger().causalFact(session.factContext(), new net.methanium.veiled.game.history.RegistrationCheckRecord(
                nominee.id(), null, "provocateur_vote_registration", voter.id(), trace));
        }
        boolean aliveAtLock = voter.alive();
        boolean consumedDeadYes = false;
        boolean baseYes = intent == VoteIntent.YES && session.participation().contributesVote(voter);
        if (intent == VoteIntent.YES && session.participation().canSpendDeadYes(voter)
                && voter.voting().consumeDeadYes()) {
            baseYes = true;
            consumedDeadYes = true;
        }
        LockedVote locked = new LockedVote(voterId, intent, aliveAtLock, baseYes, consumedDeadYes,
            currentVote.nextLockSequence(), snapshot(voterId), registrationSnapshot(voterId),
            snapshotVoteModifiers(voter));
        voteRoleSnapshots.put(voterId, locked.roleSnapshot());
        voteRegistrationSnapshots.put(voterId, locked.registrationSnapshot());
        currentVote.lock(locked);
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
            .map(RoleModifierBinding::modifier)
            .map(modifier -> VoteModifierSnapshot.named(voter.role().definition().id(), modifier.snapshot(context)))
            .toList());
        snapshots.addAll(session.voteEffects().forVoter(voter.id()));
        return List.copyOf(snapshots);
    }

    void onResolutionStable() {
        if (meeting.state != MeetingState.VOTING || currentVote == null || !currentVote.settling()) return;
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
        for (LockedVote vote : currentVote.lockedVotes().values()) {
            UUID voter = vote.voter();
            for (var rule : new VoteResolver().consumedBy(session, currentVote, vote)) {
                session.ledger().causalFact(session.factContext(), new FirstYesConsumption(session.round(),
                    currentVote.nomination().nominationId(), rule));
                session.ledger().causalFact(session.factContext(), new net.methanium.veiled.game.history.VoteModificationRecord(
                    session.round(), currentVote.nomination().nominationId(), voter, rule.id(), EffectiveVoteState.YES, EffectiveVoteState.NO));
            }
            var modifierContext = new VoteEvaluationContext(session, nominee.id(), currentVote.lockedVotes());
            EffectiveVoteState state = vote.baseYes() ? EffectiveVoteState.YES : EffectiveVoteState.NO;
            for (var modifier : vote.modifierSnapshots()) {
                var modified = modifier.modify(state, modifierContext);
                if (modified != state) session.ledger().causalFact(session.factContext(),
                    new net.methanium.veiled.game.history.VoteModificationRecord(session.round(),
                        currentVote.nomination().nominationId(), voter, modifier.id(), state, modified));
                state = modified;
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
            ? net.methanium.veiled.game.history.VoteBoardRejectionReason.valueOf(rejected.reason().name()) : null;
        VoteOutcomeRecord outcome = session.ledger().voteOutcome(session.round(), currentVote.nomination().nominationId(), session.currentTick(),
            nominee.id(), shownYes, countedYes, resolution.yesCount(), placement.requiredForQualification(),
            scoreRequiredForBoard, !(update instanceof BoardUpdate.Rejected), placement.placementScore(),
            placement.thresholdBypassed(), placement.blocks().stream().map(block -> new net.methanium.veiled.game.history.QualificationBlockRecord(
                block.sourceActor(), block.sourceRoleId(), block.ruleId(), block.sourceAbilityInstanceId(),
                block.sourceAbilityId(), block.statusId(), block.statusAppliedRound())).toList(), rejectionReason);
        if (session.journal() != null) {
            session.journal().voteResolved(outcome, update);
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
            if (session.phase() != net.methanium.veiled.game.MatchPhase.MEETING) return;
        }
        meeting.positionExecutionBoard(meeting.executionBoard.executionOrder(), tick, meeting.boardTransitionTiming());
        session.views().publishAll();
    }

    void startVote(UUID nominee, long tick) {
        session.presentation().clearDefendingSpeaker();
        observerRegistrationSnapshots.clear();
        currentVote = new VoteSession(meeting.currentNomination, createVotingOrder(nominee));
        currentVote.setProgress(new VoteResolver().resolveProgress(session, currentVote));
        meeting.state = MeetingState.VOTING;
        session.host().pauseWorldTime();
        beginCurrentVoterTurn(tick);
    }

    void beginCurrentVoterTurn(long tick) {
        long step = session.config().voterTurnStepTicks();
        long minSteps = session.config().voterTurnMinTicks() / step;
        long maxSteps = session.config().voterTurnMaxTicks() / step;
        long steps = session.random(net.methanium.veiled.game.RandomDomain.PRESENTATION_DELAY)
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
