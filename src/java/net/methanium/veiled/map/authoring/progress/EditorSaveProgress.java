package net.methanium.veiled.map.authoring.progress;

import java.util.UUID;

public record EditorSaveProgress(UUID operationId, long sequence, Purpose purpose, Origin origin,
        Phase phase, Outcome outcome, Finalization finalization, Long committedRevision, Units compilation) {
    public EditorSaveProgress(UUID operationId, long sequence, Purpose purpose, Origin origin,
            Phase phase, Outcome outcome, Finalization finalization, Long committedRevision) {
        this(operationId, sequence, purpose, origin, phase, outcome, finalization, committedRevision, null);
    }

    public EditorSaveProgress {
        java.util.Objects.requireNonNull(operationId); java.util.Objects.requireNonNull(purpose); java.util.Objects.requireNonNull(origin);
        java.util.Objects.requireNonNull(phase); java.util.Objects.requireNonNull(outcome); java.util.Objects.requireNonNull(finalization);
        if (sequence < 0 || (outcome == Outcome.RUNNING) != (finalization == Finalization.NOT_TERMINAL)
                || compilation != null && (phase != Phase.COMPILING || outcome != Outcome.RUNNING)
                || committedRevision != null && (committedRevision < 0 || outcome != Outcome.SUCCEEDED && outcome != Outcome.COMMITTED_WITH_PROBLEM))
            throw new IllegalArgumentException("Invalid editor save progress");
    }

    public record Units(long completed, long total) {
        public Units {
            if (total <= 0 || completed < 0 || completed > total)
                throw new IllegalArgumentException("Invalid compilation progress");
        }
    }

    public enum Purpose { DRAFT, PUBLISH }
    public enum Origin { USER, AUTOMATIC_CHECKPOINT }
    public enum Phase { PREPARING, CAPTURING, COMPILING, VALIDATING_MEDIA, PREPARING_TRANSACTION, SAVING_WORLD, COPYING_WORLD,
        PREPARING_TEMPLATE, WRITING_ACOUSTICS, WRITING_NAVIGATION, COMMITTING, FINALIZING, RECONCILING, SNAPSHOT_SEALED }
    public enum Outcome { RUNNING, SUCCEEDED, FAILED, COMMITTED_WITH_PROBLEM, RECONCILIATION_REQUIRED }
    public enum Finalization { NOT_TERMINAL, COMPLETE, RECOVERY_REQUIRED }
}
