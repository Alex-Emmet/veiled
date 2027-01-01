package net.methanium.veiled.infrastructure.navigation.runtime;

/** @param visibilityDistance how many blocks of the route are drawn */
public record NavigationSettings(double visibilityDistance) {
    public NavigationSettings {
        if (!Double.isFinite(visibilityDistance) || visibilityDistance <= 0 || visibilityDistance > 128)
            throw new IllegalArgumentException("Invalid navigation settings");
    }

    public static NavigationSettings defaults() { return new NavigationSettings(40); }
}
