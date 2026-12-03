package net.methanium.veiled.infrastructure.lifecycle;

public record ReleaseStatus(String resource, String stage, ReleaseState state, long attempt,
        long lastProgressNanos, String blocker) {}
