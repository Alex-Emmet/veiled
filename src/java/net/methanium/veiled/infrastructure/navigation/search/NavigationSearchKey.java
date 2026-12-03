package net.methanium.veiled.infrastructure.navigation.search;

import java.util.UUID;
import net.methanium.veiled.map.model.position.PositionRegion;

public record NavigationSearchKey(UUID contextId, long contextSequence, String targetId, long targetRevision,
        long graphRevision, long accessRevision, PositionRegion destination, int startRegion, long obstacleRevision) {}
