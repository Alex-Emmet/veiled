package net.methanium.veiled.map.runtime;

import java.util.Objects;
import java.util.UUID;

public record EditorCaptureIdentity(UUID workspaceId, String runtimeId, long documentRevision,
        long contentRevision, long geometryRevision, long cartographyRevision, long pathSourceRevision) {
    public EditorCaptureIdentity {
        Objects.requireNonNull(workspaceId);
        Objects.requireNonNull(runtimeId);
    }
}
