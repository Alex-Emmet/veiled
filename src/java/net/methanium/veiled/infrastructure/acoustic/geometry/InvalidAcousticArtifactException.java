package net.methanium.veiled.infrastructure.acoustic.geometry;

import java.io.IOException;

public final class InvalidAcousticArtifactException extends IOException {
    public InvalidAcousticArtifactException(String message) {
        super(message);
    }

    public InvalidAcousticArtifactException(String message, Throwable cause) {
        super(message, cause);
    }
}
