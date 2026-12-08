package net.methanium.veiled.infrastructure.navigation.search;

import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.List;

public record NavigationRoutePlan(List<Integer> nodeIds, List<NavigationEdge> edges,
        NavigationRoute rawRoute, NavigationRoute displayRoute) {
    public NavigationRoutePlan {
        nodeIds = List.copyOf(nodeIds);
        edges = List.copyOf(edges);
    }
}
