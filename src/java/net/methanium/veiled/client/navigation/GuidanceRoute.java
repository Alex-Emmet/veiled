package net.methanium.veiled.client.navigation;

import net.methanium.veiled.spatial.GuidanceTarget;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;

public record GuidanceRoute(long contextSequence, String dimension, GuidanceTarget target, NavigationRoute route,
        long generation, long startSegment, double startDistance, boolean authoredProgress) {}
