package net.methanium.veiled.infrastructure.persistence;

import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public sealed interface DurableWriteResult<T> {
    List<StorageWarning> warnings();

    record Committed<T>(T value, List<StorageWarning> warnings) implements DurableWriteResult<T> {
        public Committed {
            Objects.requireNonNull(value);
            warnings = List.copyOf(warnings);
        }
    }

    record NotCommitted<T>(Optional<T> retained, IOException cause, List<StorageWarning> warnings)
            implements DurableWriteResult<T> {
        public NotCommitted {
            Objects.requireNonNull(retained);
            Objects.requireNonNull(cause);
            warnings = List.copyOf(warnings);
        }
    }

    record Unresolved<T>(WriteIdentity attempt, IOException cause, List<StorageWarning> warnings)
            implements DurableWriteResult<T> {
        public Unresolved {
            Objects.requireNonNull(attempt);
            Objects.requireNonNull(cause);
            warnings = List.copyOf(warnings);
        }
    }
}
