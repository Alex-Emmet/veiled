package net.methanium.veiled.navigation;

import java.util.List;

public record NavigationRoutePlan(List<Integer> nodeIds, List<NavigationEdge> edges,
        NavigationRoute rawRoute, NavigationRoute displayRoute) {
    public NavigationRoutePlan {
        nodeIds = List.copyOf(nodeIds);
        edges = List.copyOf(edges);
    }
}
