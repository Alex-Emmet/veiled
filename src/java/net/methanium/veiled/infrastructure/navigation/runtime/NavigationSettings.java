package net.methanium.veiled.infrastructure.navigation.runtime;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


/** Bounds apply to each search, measured from its starting position. */
public record NavigationSettings(int searchRadius, int verticalRange, int maxVisitedNodes,
        int recheckTicks, int retryTicks, double visibilityDistance) {
    public NavigationSettings {
        if (searchRadius < 1 || searchRadius > 512 || verticalRange < 1 || verticalRange > 128
                || maxVisitedNodes < 1 || maxVisitedNodes > 100_000 || recheckTicks < 1 || retryTicks < recheckTicks
                || !Double.isFinite(visibilityDistance) || visibilityDistance <= 0 || visibilityDistance > 128) {
            throw new IllegalArgumentException("Invalid navigation settings");
        }
    }

    public static NavigationSettings defaults() {
        return new NavigationSettings(96, 24, 12_000, 10, 40, 12);
    }
}
