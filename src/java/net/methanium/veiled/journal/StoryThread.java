package net.methanium.veiled.journal;

import java.util.List;

public record StoryThread(Kind kind, Importance importance, List<Long> supportingFacts, String narratorHint) {
    public StoryThread {
        supportingFacts = List.copyOf(supportingFacts);
    }

    public enum Kind { UNRELIABLE_INFORMATION, DECISIVE_VOTE }
    public enum Importance { NOTABLE, TURNING_POINT }
}
