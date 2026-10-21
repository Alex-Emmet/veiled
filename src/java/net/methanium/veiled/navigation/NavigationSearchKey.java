package net.methanium.veiled.navigation;

import java.util.UUID;
import net.methanium.veiled.map.PositionKind;
import net.methanium.veiled.map.PositionRegion;

public record NavigationSearchKey(UUID matchId, long graphRevision, long accessRevision, PositionKind destinationKind,
        PositionRegion destination, int startRegion, NavigationObstacles obstacles) {}
