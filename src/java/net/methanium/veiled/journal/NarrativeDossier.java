package net.methanium.veiled.journal;

import java.util.List;
import java.util.Set;
import net.methanium.veiled.game.history.MatchOutcomeRecord;
import net.methanium.veiled.game.history.PlayerInitialState;
import net.methanium.veiled.game.history.RecordedFact;

public record NarrativeDossier(List<PlayerInitialState> players, List<InformationExplanation> information,
        List<RecordedFact<?>> timeline, List<StoryThread> storyThreads, MatchOutcomeRecord outcome,
        Set<String> relevantRoleIds, String publicSetup) {
    public NarrativeDossier(List<PlayerInitialState> players, List<InformationExplanation> information,
            List<RecordedFact<?>> timeline, List<StoryThread> storyThreads, MatchOutcomeRecord outcome,
            Set<String> relevantRoleIds) {
        this(players, information, timeline, storyThreads, outcome, relevantRoleIds, "");
    }
    public NarrativeDossier {
        players = List.copyOf(players); information = List.copyOf(information); timeline = List.copyOf(timeline);
        storyThreads = List.copyOf(storyThreads); relevantRoleIds = Set.copyOf(relevantRoleIds);
    }
}
