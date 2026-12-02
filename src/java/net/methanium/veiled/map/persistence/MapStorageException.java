package net.methanium.veiled.map.persistence;

import java.util.List;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.map.publication.PublicationOutcome;

public final class MapStorageException extends RuntimeException {
    public enum Kind { NOT_FOUND, MIGRATION_UNAVAILABLE, INVALID_CONTENT, STORAGE_FAILURE, RECONCILIATION_REQUIRED, COMMITTED_CLEANUP_FAILED }

    private final Kind kind;
    private final String mapId;
    private final List<ValidationIssue> issues;
    private final PublicationOutcome outcome;

    public MapStorageException(Kind kind, String mapId, Throwable cause) {
        this(kind, mapId, cause, List.of(), null);
    }

    public MapStorageException(Kind kind, String mapId, Throwable cause, List<ValidationIssue> issues,
            PublicationOutcome outcome) {
        super(kind + ": " + mapId, cause);
        this.kind = java.util.Objects.requireNonNull(kind);
        this.mapId = java.util.Objects.requireNonNull(mapId);
        this.issues = List.copyOf(issues);
        this.outcome = outcome;
    }

    public Kind kind() { return kind; }
    public String mapId() { return mapId; }
    public List<ValidationIssue> issues() { return issues; }
    public PublicationOutcome outcome() { return outcome; }
}
