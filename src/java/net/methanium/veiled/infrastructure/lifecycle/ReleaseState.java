package net.methanium.veiled.infrastructure.lifecycle;

public enum ReleaseState {
    WAITING_FOR_DEPENDENCIES, READY, RUNNING, RETRYABLE_FAILURE, BLOCKED, RELEASED
}
