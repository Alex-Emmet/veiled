package net.methanium.veiled.infrastructure.navigation.storage;

import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;

import java.io.IOException;
import java.util.Objects;

public final class NavigationAssetException extends IOException {
    public enum Kind {
        TRANSIENT_TRANSFER,
        INCOMPATIBLE_ARTIFACT,
        INVALID_ARTIFACT,
        READ_UNAVAILABLE
    }

    private final Kind kind;

    public NavigationAssetException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = Objects.requireNonNull(kind);
    }

    public Kind kind() { return kind; }

    public static boolean retryable(Throwable failure) {
        return kindOf(failure) == Kind.TRANSIENT_TRANSFER;
    }

    public static Kind kindOf(Throwable failure) {
        for (var cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof NavigationAssetException asset) return asset.kind;
            if (cause instanceof InvalidNavigationArtifactException) return Kind.INVALID_ARTIFACT;
        }
        return null;
    }
}
