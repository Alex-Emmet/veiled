package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;

final class CandidateContentRejected extends IOException {
    enum Reason { MANIFEST_INVALID, IDENTITY_CHANGED, ARTIFACT_MISSING, ARTIFACT_INVALID, HOST_INCOMPATIBLE }

    private final Reason reason;

    CandidateContentRejected(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    Reason reason() {
        return reason;
    }
}
