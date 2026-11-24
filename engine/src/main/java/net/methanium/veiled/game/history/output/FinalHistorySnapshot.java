package net.methanium.veiled.game.history.output;

import java.util.List;
import java.util.Objects;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.mechanics.resolution.SegmentedList;
import net.methanium.veiled.game.history.outcome.MatchOutcomeRecord;

public record FinalHistorySnapshot(FinalResultSnapshot result, List<RecordedFact<?>> facts) {
    public FinalHistorySnapshot {
        Objects.requireNonNull(result);
        facts = SegmentedList.freeze(facts);
        long previous = 0;
        boolean foundOutcome = result.outcomeFactId() == 0;
        for (var fact : facts) {
            Objects.requireNonNull(fact.context());
            if (fact.id() <= previous || !fact.value().getClass().isRecord())
                throw new IllegalArgumentException("Invalid committed history fact");
            previous = fact.id();
            if (fact.id() == result.outcomeFactId() && fact.value() instanceof MatchOutcomeRecord) foundOutcome = true;
        }
        if (previous != result.throughFactId() || result.evaluatedAfterFactId() > previous || !foundOutcome)
            throw new IllegalArgumentException("Final history does not match its result boundary");
    }
}
