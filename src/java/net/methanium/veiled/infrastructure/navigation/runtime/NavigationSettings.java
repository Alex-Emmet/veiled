package net.methanium.veiled.infrastructure.navigation.runtime;

public record NavigationSettings(int maxVisitedNodes, double visibilityDistance) {
    public NavigationSettings {
        if (maxVisitedNodes < 1 || maxVisitedNodes > 100_000
                || !Double.isFinite(visibilityDistance) || visibilityDistance <= 0 || visibilityDistance > 128) {
            throw new IllegalArgumentException("Invalid navigation settings");
        }
    }

    public static NavigationSettings defaults() {
        return new NavigationSettings(12_000, 40);
    }
}
