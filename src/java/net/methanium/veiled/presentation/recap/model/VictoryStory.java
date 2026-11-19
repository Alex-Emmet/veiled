package net.methanium.veiled.presentation.recap.model;

import java.util.List;
import java.util.Objects;

public record VictoryStory(RecapMessage title, List<RecapSubtitle> subtitles, List<String> endingRuleIds,
        List<ResultContribution> contributions, List<ResultEdge> edges, VictoryTitlePlan titlePlan) {
    public VictoryStory(RecapMessage title, List<RecapSubtitle> subtitles, List<String> endingRuleIds) {
        this(title, subtitles, endingRuleIds, List.of(), List.of(), null);
    }
    public VictoryStory {
        Objects.requireNonNull(title); subtitles = List.copyOf(subtitles); endingRuleIds = List.copyOf(endingRuleIds);
        contributions = List.copyOf(contributions); edges = List.copyOf(edges);
    }
}
