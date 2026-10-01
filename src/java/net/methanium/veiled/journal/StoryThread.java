package net.methanium.veiled.journal;

import java.util.List;
import java.util.Set;
import net.methanium.veiled.text.GameTerm;

public record StoryThread(Kind kind, Relationship relationship, Importance importance,
        List<Long> supportingFacts, String narratorHint, Set<GameTerm> terminology) {
    public StoryThread(Kind kind, Relationship relationship, Importance importance,
            List<Long> supportingFacts, String narratorHint) {
        this(kind, relationship, importance, supportingFacts, narratorHint, Set.of());
    }
    public StoryThread(Kind kind, Importance importance, List<Long> supportingFacts, String narratorHint) {
        this(kind, Relationship.EXPLANATORY, importance, supportingFacts, narratorHint);
    }
    public StoryThread {
        supportingFacts = List.copyOf(supportingFacts);
        terminology = Set.copyOf(terminology);
    }

    public enum Kind { INFORMATION_INTERACTION, VOTE_QUALIFICATION, GHOST_VOTE, NIGHT_DEATH, PROTECTION, ROLE_CHANGE,
        EXECUTION, OUTCOME, MECHANICAL_REGISTRATION, REVIVAL, ABILITY_SUPPRESSION, LETHAL_REPLACEMENT, WIN_SUPPRESSION }
    public enum Relationship { CAUSAL, EXPLANATORY, OUTCOME_BOUNDARY, COINCIDENCE }
    public enum Importance { NOTABLE, TURNING_POINT }
}
