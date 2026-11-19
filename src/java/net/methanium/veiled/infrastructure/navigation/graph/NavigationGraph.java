package net.methanium.veiled.infrastructure.navigation.graph;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.List;
import net.minecraft.core.BlockPos;

/** Published standard-player movement geometry. Adjacency and portal IDs are revision-local. */
public record NavigationGraph(long revision, String movementProfile, List<NavigationNode> nodes,
        List<List<NavigationEdge>> adjacency, List<BlockPos> portals) {
    public static final String STANDARD_PLAYER = "standing-player-0.6x1.8-v5";
    public NavigationGraph {
        nodes = List.copyOf(nodes);
        adjacency = adjacency.stream().map(List::copyOf).toList();
        portals = portals.stream().map(BlockPos::immutable).toList();
        NavigationGraphValidator.validate(revision, movementProfile, nodes, adjacency, portals);
    }
}
