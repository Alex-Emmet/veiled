package net.methanium.veiled.presentation.journal.model;

import java.util.List;

public record NarrativeDossier(List<NarrativePlayerTruth> players, List<NarrativeRoleDescription> roles,
        List<NarrativeTermDefinition> terminology, List<NarrativeInformation> information, List<NarrativeFact> facts,
        List<StoryThread> storyThreads, NarrativeOutcome outcome, String publicSetup) {
    public NarrativeDossier {
        players = List.copyOf(players);
        roles = List.copyOf(roles);
        terminology = List.copyOf(terminology);
        information = List.copyOf(information);
        facts = List.copyOf(facts);
        storyThreads = List.copyOf(storyThreads);
    }
}
