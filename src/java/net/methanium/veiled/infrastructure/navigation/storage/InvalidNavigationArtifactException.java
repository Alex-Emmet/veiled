package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.IOException;

public final class InvalidNavigationArtifactException extends IOException {
    public InvalidNavigationArtifactException(String message) {
        super(message);
    }

    InvalidNavigationArtifactException(String message, Throwable cause) {
        super(message, cause);
    }
}
