package net.methanium.veiled.network.view.spatial;

public enum NavigationReadFailureKind {
    FAILED,
    /** The server refused the request before reading. It is retried shortly without counting as an attempt. */
    BUSY
}
