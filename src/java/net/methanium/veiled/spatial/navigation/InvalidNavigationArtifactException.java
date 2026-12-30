package net.methanium.veiled.spatial.navigation;

import java.io.IOException;

public final class InvalidNavigationArtifactException extends IOException {
    public InvalidNavigationArtifactException(String message) {
        super(message);
    }

    public InvalidNavigationArtifactException(String message, Throwable cause) {
        super(message, cause);
    }
}
