package net.methanium.veiled.spatial.navigation.format;

import java.io.IOException;

public final class InvalidNavigationArtifactException extends IOException {
    public InvalidNavigationArtifactException(String message) {
        super(message);
    }

    public InvalidNavigationArtifactException(String message, Throwable cause) {
        super(message, cause);
    }
}
