package net.methanium.veiled.infrastructure.navigation.graph;

import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.List;
import java.util.Objects;
import net.minecraft.world.phys.Vec3;

public record NavigationEdge(int from, int to, TraversalType traversal, double cost, List<Vec3> passage, List<Integer> portals) {
    public NavigationEdge { Objects.requireNonNull(traversal); passage = List.copyOf(passage); portals = List.copyOf(portals); }
    public NavigationEdge(int from, int to, double cost, List<Vec3> passage, List<Integer> portals) {
        this(from, to, TraversalType.WALK, cost, passage, portals);
    }
}
