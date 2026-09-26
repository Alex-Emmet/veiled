package net.methanium.veiled.journal;

import java.util.List;

public record StoryThread(Kind kind, Relationship relationship, Importance importance,
        List<Long> supportingFacts, String narratorHint) {
    public StoryThread(Kind kind, Importance importance, List<Long> supportingFacts, String narratorHint) {
        this(kind, Relationship.EXPLANATORY, importance, supportingFacts, narratorHint);
    }
    public StoryThread {
        supportingFacts = List.copyOf(supportingFacts);
    }

    public enum Kind { INFORMATION_INTERACTION, VOTE_QUALIFICATION, GHOST_VOTE, NIGHT_DEATH, PROTECTION, ROLE_CHANGE, EXECUTION, OUTCOME }
    public enum Relationship { CAUSAL, EXPLANATORY, OUTCOME_BOUNDARY, COINCIDENCE }
    public enum Importance { NOTABLE, TURNING_POINT }
}
