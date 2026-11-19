package net.methanium.veiled.map.publication;

import java.util.List;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.MapRepository;

/** Durable publication evidence and the state of its cleanup. */
public sealed interface PublicationOutcome {
    enum Finalization { COMPLETE, RECOVERY_REQUIRED }

    record Committed(MapRepository.PersistedDefinition receipt, Finalization finalization,
            List<Throwable> diagnostics) implements PublicationOutcome {
        public Committed {
            java.util.Objects.requireNonNull(receipt);
            java.util.Objects.requireNonNull(finalization);
            diagnostics = List.copyOf(diagnostics);
        }
    }

    record NotCommitted(MapDefinition requested, Finalization finalization, Throwable failure)
            implements PublicationOutcome {
        public NotCommitted { java.util.Objects.requireNonNull(requested); java.util.Objects.requireNonNull(finalization); java.util.Objects.requireNonNull(failure); }
    }

    record Unresolved(MapDefinition requested, Throwable failure) implements PublicationOutcome {
        public Unresolved { java.util.Objects.requireNonNull(requested); java.util.Objects.requireNonNull(failure); }
    }
}
