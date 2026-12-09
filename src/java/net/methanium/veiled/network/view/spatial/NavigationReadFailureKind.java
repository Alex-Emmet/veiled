package net.methanium.veiled.network.view.spatial;

public enum NavigationReadFailureKind {
    TRANSIENT_TRANSFER(true),
    INCOMPATIBLE_ARTIFACT(false),
    INVALID_ARTIFACT(false),
    READ_UNAVAILABLE(false),
    // The server refused the request before reading; retry it shortly without spending an attempt.
    BUSY(true);

    private final boolean retryable;

    NavigationReadFailureKind(boolean retryable) {
        this.retryable = retryable;
    }

    public boolean retryable() { return retryable; }
}
