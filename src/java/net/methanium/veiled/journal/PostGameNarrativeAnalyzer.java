package net.methanium.veiled.journal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import net.methanium.veiled.game.history.MatchLedger;
import net.methanium.veiled.game.history.ObservationLedgerRecord;
import net.methanium.veiled.game.history.VoteOutcomeRecord;

public final class PostGameNarrativeAnalyzer {
    private record SequencedFact(long sequence, Object value) {}

    private final JournalFormatter format;

    public PostGameNarrativeAnalyzer(JournalFormatter format) {
        this.format = format;
    }

    public List<StoryThread> analyze(MatchLedger ledger) {
        List<StoryThread> threads = new ArrayList<>();
        List<SequencedFact> facts = Stream.concat(
            ledger.observations().stream().map(record -> new SequencedFact(record.sequence(), record)),
            ledger.voteOutcomes().stream().map(record -> new SequencedFact(record.sequence(), record)))
            .sorted(Comparator.comparingLong(SequencedFact::sequence)).toList();
        for (SequencedFact fact : facts) {
            if (fact.value() instanceof ObservationLedgerRecord information
                    && information.observation().unreliable()) {
                var observation = information.observation();
                String result = format.informationValue(observation.deliveredValue());
                String hint = format.player(observation.observer()) + " received unreliable information: " + result;
                if (!observation.trueValue().equals(observation.deliveredValue())) {
                    hint += "; the true server result was " + format.informationValue(observation.trueValue());
                } else {
                    hint += "; it happened to match the true server result";
                }
                threads.add(new StoryThread(StoryThread.Kind.UNRELIABLE_INFORMATION,
                    StoryThread.Importance.NOTABLE, List.of(fact.sequence()), hint + "."));
            } else if (fact.value() instanceof VoteOutcomeRecord vote && vote.qualified()
                    && !vote.thresholdBypassed() && vote.qualificationBlockSources().isEmpty()
                    && vote.yesVotes() == vote.placementScore()
                    && vote.yesVotes() == vote.qualificationScore()) {
                threads.add(new StoryThread(StoryThread.Kind.DECISIVE_VOTE,
                    StoryThread.Importance.TURNING_POINT, List.of(fact.sequence()),
                    format.player(vote.nominee()) + " qualified for execution with exactly " + vote.yesVotes()
                        + " effective YES votes. Every counted YES vote was necessary; "
                        + vote.requiredVotes() + " met the ordinary threshold and "
                        + vote.qualificationScore() + " were needed to qualify."));
            }
        }
        return List.copyOf(threads);
    }
}
