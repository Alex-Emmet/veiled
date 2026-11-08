package net.methanium.veiled.navigation;

import java.util.UUID;
import net.methanium.veiled.map.PositionRegion;

public record NavigationSearchKey(UUID contextId, long contextSequence, String targetId, long targetRevision,
        long graphRevision, long accessRevision, PositionRegion destination, int startRegion, NavigationObstacles obstacles) {}
