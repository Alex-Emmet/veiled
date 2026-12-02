package net.methanium.veiled.map.persistence;

import java.util.List;
import java.util.Map;

public record DeletionRecoveryReport(List<MapDeletionRecovery.Artifact> invalidated,
        Map<String, Entry> entries, List<JournalProblem> journalProblems) {
    public DeletionRecoveryReport {
        invalidated = List.copyOf(invalidated);
        entries = Map.copyOf(entries);
        journalProblems = List.copyOf(journalProblems);
    }

    public enum Disposition {
        CANCELLED_BEFORE_METADATA_MOVE, COMPLETED, RETAINED
    }

    public enum Blocker {
        OUTCOME_UNKNOWN, AMBIGUOUS_METADATA_MOVE, UNREADABLE_JOURNAL, MAP_METADATA,
        ARTIFACT_PIN, TEMPLATE_REFERENCE, SAVE_TRANSACTION, IO_FAILURE
    }

    public record Entry(String mapId, String templateId, String quarantineId, Disposition disposition,
            boolean metadataRemoved, Blocker blocker) {}

    public record JournalProblem(String fileName, String mapId, String diagnostic) {}

    public boolean blocked(String mapId) {
        var entry = entries.get(mapId);
        return (entry != null && entry.disposition() == Disposition.RETAINED)
            || journalProblems.stream().anyMatch(problem -> problem.mapId() == null || problem.mapId().equals(mapId));
    }
}
