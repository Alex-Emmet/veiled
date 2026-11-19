package net.methanium.veiled.presentation.journal.model;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.presentation.text.GameTerm;

public record NarrativeInformation(long factId, UUID recipient, String timing, String source,
        String deliveredResult, String undistortedResult, String reliabilityExplanation, String knowledgeBoundary,
        List<NarrativeRegistration> changedRegistrations, Set<GameTerm> terminology) {
    public NarrativeInformation {
        changedRegistrations = List.copyOf(changedRegistrations);
        terminology = Set.copyOf(terminology);
    }

    public boolean distorted() { return undistortedResult != null; }
}
