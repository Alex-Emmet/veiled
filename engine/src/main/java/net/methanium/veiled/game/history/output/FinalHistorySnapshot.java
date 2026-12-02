package net.methanium.veiled.game.history.output;

import java.util.List;
import java.util.Objects;
import net.methanium.veiled.game.history.CommittedTimeline;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.action.PublicActionRecord;
import net.methanium.veiled.game.history.outcome.MatchOutcomeRecord;
import net.methanium.veiled.game.knowledge.presentation.PublicDeathAnnouncement;
import net.methanium.veiled.game.knowledge.presentation.PublicDeclaration;
import net.methanium.veiled.game.mechanics.resolution.SegmentedList;

public record FinalHistorySnapshot(FinalResultSnapshot result, List<RecordedFact<?>> facts, PublicHistory publicHistory) {
    public record PublicHistory(List<PublicActionRecord> actions, List<PublicDeclaration> declarations,
            List<PublicDeathAnnouncement> deathAnnouncements) {
        public PublicHistory {
            actions = SegmentedList.freeze(actions);
            declarations = SegmentedList.freeze(declarations);
            deathAnnouncements = SegmentedList.freeze(deathAnnouncements);
        }
    }

    public FinalHistorySnapshot(FinalResultSnapshot result, List<RecordedFact<?>> facts) {
        this(result, facts, new PublicHistory(List.of(), List.of(), List.of()));
    }

    public FinalHistorySnapshot {
        Objects.requireNonNull(result);
        Objects.requireNonNull(publicHistory);
        if (facts instanceof CommittedTimeline) {
            long outcome = result.outcomeFactId();
            boolean foundOutcome = outcome == 0 || outcome > 0 && outcome <= facts.size()
                && facts.get((int) outcome - 1).value() instanceof MatchOutcomeRecord;
            validateBoundary(result, facts.size(), foundOutcome);
        } else {
            facts = SegmentedList.freeze(facts);
            validateImportedFacts(result, facts);
        }
    }

    private static void validateImportedFacts(FinalResultSnapshot result, List<RecordedFact<?>> facts) {
        long previous = 0;
        boolean foundOutcome = result.outcomeFactId() == 0;
        for (var fact : facts) {
            Objects.requireNonNull(fact.context());
            if (fact.id() <= previous || !fact.value().getClass().isRecord())
                throw new IllegalArgumentException("Invalid committed history fact");
            previous = fact.id();
            if (fact.id() == result.outcomeFactId() && fact.value() instanceof MatchOutcomeRecord) foundOutcome = true;
        }
        validateBoundary(result, previous, foundOutcome);
    }

    private static void validateBoundary(FinalResultSnapshot result, long previous, boolean foundOutcome) {
        if (previous != result.throughFactId() || result.evaluatedAfterFactId() > previous || !foundOutcome)
            throw new IllegalArgumentException("Final history does not match its result boundary");
    }
}
