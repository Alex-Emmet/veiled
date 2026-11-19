package net.methanium.veiled.server.hosting;

import net.methanium.veiled.hosting.protocol.session.SessionKey;

public record RelayEpoch(long localGeneration, SessionKey remoteSession) {
    public RelayEpoch {
        if (localGeneration < 0) throw new IllegalArgumentException("generation");
        java.util.Objects.requireNonNull(remoteSession);
    }
}
