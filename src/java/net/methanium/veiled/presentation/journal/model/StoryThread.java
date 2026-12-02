package net.methanium.veiled.presentation.journal.model;

import java.util.List;
import java.util.Set;
import net.methanium.veiled.presentation.text.GameTerm;

public record StoryThread(Kind kind, Relationship relationship, Importance importance, String title,
        List<Long> supportingFacts, String narratorHint, Set<GameTerm> terminology) {
    public StoryThread(Kind kind, Relationship relationship, Importance importance,
            List<Long> supportingFacts, String narratorHint, Set<GameTerm> terminology) {
        this(kind, relationship, importance, defaultTitle(kind), supportingFacts, narratorHint, terminology);
    }
    public StoryThread(Kind kind, Relationship relationship, Importance importance,
            List<Long> supportingFacts, String narratorHint) {
        this(kind, relationship, importance, defaultTitle(kind), supportingFacts, narratorHint, Set.of());
    }
    public StoryThread(Kind kind, Importance importance, List<Long> supportingFacts, String narratorHint) {
        this(kind, Relationship.EXPLANATORY, importance, supportingFacts, narratorHint);
    }
    public StoryThread {
        if (title == null || title.isBlank()) throw new IllegalArgumentException("Story thread title is required");
        supportingFacts = List.copyOf(supportingFacts);
        terminology = Set.copyOf(terminology);
    }

    private static String defaultTitle(Kind kind) {
        return switch (kind) {
            case INFORMATION_INTERACTION -> "Information changes an event";
            case VOTE_QUALIFICATION -> "Nomination qualification";
            case GHOST_VOTE -> "Ghost vote affects qualification";
            case NIGHT_DEATH -> "Night death";
            case PROTECTION -> "Protection";
            case ROLE_CHANGE -> "Role change";
            case EXECUTION -> "Execution";
            case OUTCOME -> "Match outcome";
            case MECHANICAL_REGISTRATION -> "Registration changes";
            case REVIVAL -> "Revival";
            case ABILITY_SUPPRESSION -> "Ability suppression";
            case LETHAL_REPLACEMENT -> "Lethal replacement";
            case WIN_SUPPRESSION -> "Victory suppression";
        };
    }

    public enum Kind { INFORMATION_INTERACTION, VOTE_QUALIFICATION, GHOST_VOTE, NIGHT_DEATH, PROTECTION, ROLE_CHANGE,
        EXECUTION, OUTCOME, MECHANICAL_REGISTRATION, REVIVAL, ABILITY_SUPPRESSION, LETHAL_REPLACEMENT, WIN_SUPPRESSION }
    public enum Relationship { CAUSAL, EXPLANATORY, CONTEXTUAL, OUTCOME_BOUNDARY, COINCIDENCE }
    public enum Importance { NOTABLE, TURNING_POINT }
}
