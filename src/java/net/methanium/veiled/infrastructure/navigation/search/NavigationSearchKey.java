package net.methanium.veiled.infrastructure.navigation.search;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.UUID;
import net.methanium.veiled.map.model.position.PositionRegion;

public record NavigationSearchKey(UUID contextId, long contextSequence, String targetId, long targetRevision,
        long graphRevision, long accessRevision, PositionRegion destination, int startRegion, NavigationObstacles obstacles) {}
