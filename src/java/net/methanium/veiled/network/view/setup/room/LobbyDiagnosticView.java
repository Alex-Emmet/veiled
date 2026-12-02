package net.methanium.veiled.network.view.setup.room;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public record LobbyDiagnosticView(Reason reason, Optional<UUID> incidentId) {
    public enum Reason { ARTIFACT_VERIFICATION, PREPARATION, CLEANUP, FINALIZATION, CAPACITY_BUSY, CAPACITY_LIMIT }

    public LobbyDiagnosticView {
        Objects.requireNonNull(reason);
        Objects.requireNonNull(incidentId);
    }
}
