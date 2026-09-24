package net.methanium.veiled.journal;

import java.util.ArrayList;
import java.util.List;

public final class PostGameNarrativeAnalyzer {
    private final JournalFormatter format;

    public PostGameNarrativeAnalyzer(JournalFormatter format) {
        this.format = format;
    }

    public List<StoryThread> analyze(NarrativeLedger ledger) {
        List<StoryThread> threads = new ArrayList<>();
        for (NarrativeFact fact : ledger.facts()) {
            if (fact instanceof NarrativeFact.Information information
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
            } else if (fact instanceof NarrativeFact.Vote vote && vote.qualified()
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
