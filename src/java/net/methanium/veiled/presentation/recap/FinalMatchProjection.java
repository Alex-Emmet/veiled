package net.methanium.veiled.presentation.recap;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.meeting.BallotCheckpointRecord;
import net.methanium.veiled.game.history.meeting.BallotCloseRecord;
import net.methanium.veiled.game.history.meeting.VoteLockedRecord;
import net.methanium.veiled.game.history.meeting.VoteOutcomeRecord;
import net.methanium.veiled.game.history.output.FinalFactIndex;
import net.methanium.veiled.game.history.output.FinalHistorySnapshot;
import net.methanium.veiled.presentation.recap.ending.MatchEndPlan;
import net.methanium.veiled.presentation.recap.model.FinalPublicHistory;
import net.methanium.veiled.presentation.recap.model.MatchRecap;

public final class FinalMatchProjection {
    public record Identity(UUID room, UUID match, long throughFact, long outcomeFact, long generation) {}
    public record BallotHistory(List<RecordedFact<BallotCheckpointRecord>> checkpoints,
            List<RecordedFact<VoteLockedRecord>> locks, List<RecordedFact<BallotCloseRecord>> closes,
            List<RecordedFact<VoteOutcomeRecord>> outcomes) {
        public BallotHistory {
            checkpoints = List.copyOf(checkpoints);
            locks = List.copyOf(locks);
            closes = List.copyOf(closes);
            outcomes = List.copyOf(outcomes);
        }
    }

    public record Result(Identity identity, FinalFactIndex facts, MatchRecap recap, MatchEndPlan plan,
            RuntimeException recapFailure, RuntimeException planFailure, BallotHistory ballots) {}

    private final Identity identity;
    private final FinalHistorySnapshot history;
    private final ContentCatalog content;
    private final FinalPublicHistory publicHistory;
    private Result result;

    public FinalMatchProjection(Identity identity, FinalHistorySnapshot history, ContentCatalog content,
            FinalPublicHistory publicHistory) {
        this.identity = Objects.requireNonNull(identity);
        this.history = Objects.requireNonNull(history);
        this.content = Objects.requireNonNull(content);
        this.publicHistory = Objects.requireNonNull(publicHistory);
        var boundary = history.result();
        if (!identity.match().equals(boundary.matchId()) || identity.throughFact() != boundary.throughFactId()
                || identity.outcomeFact() != boundary.outcomeFactId())
            throw new IllegalArgumentException("Final projection identity does not match history");
    }

    public Identity identity() { return identity; }

    public synchronized Result project() {
        if (result != null) return result;
        var facts = new FinalFactIndex(history.facts());
        var projector = new MatchRecapProjector();
        MatchRecap recap;
        RuntimeException recapFailure = null;
        try {
            recap = projector.project(history, content, facts);
        } catch (RuntimeException failure) {
            recapFailure = failure;
            recap = projector.summary(history.result());
        }
        recap = recap.withPublicHistory(publicHistory);

        RuntimeException planFailure = recapFailure;
        MatchEndPlan plan;
        try {
            plan = recapFailure == null ? MatchEndPlan.prepare(recap) : MatchEndPlan.fallback(recap);
        } catch (RuntimeException failure) {
            planFailure = failure;
            plan = MatchEndPlan.fallback(projector.summary(history.result()));
        }
        result = new Result(identity, facts, recap, plan, recapFailure, planFailure, ballots(facts));
        return result;
    }

    private static BallotHistory ballots(FinalFactIndex facts) {
        var checkpoints = new LinkedHashMap<net.methanium.veiled.game.history.meeting.BallotRef, RecordedFact<BallotCheckpointRecord>>();
        var locks = new ArrayList<RecordedFact<VoteLockedRecord>>();
        var closes = new ArrayList<RecordedFact<BallotCloseRecord>>();
        var outcomes = new ArrayList<RecordedFact<VoteOutcomeRecord>>();
        for (var fact : facts.timeline()) {
            if (fact.value() instanceof BallotCheckpointRecord value)
                checkpoints.put(new net.methanium.veiled.game.history.meeting.BallotRef(fact.context().round(), value.nominationId()),
                    new RecordedFact<>(fact.id(), fact.context(), value));
            else if (fact.value() instanceof VoteLockedRecord value) locks.add(new RecordedFact<>(fact.id(), fact.context(), value));
            else if (fact.value() instanceof BallotCloseRecord value) closes.add(new RecordedFact<>(fact.id(), fact.context(), value));
            else if (fact.value() instanceof VoteOutcomeRecord value) outcomes.add(new RecordedFact<>(fact.id(), fact.context(), value));
        }
        return new BallotHistory(List.copyOf(checkpoints.values()), locks, closes, outcomes);
    }
}
