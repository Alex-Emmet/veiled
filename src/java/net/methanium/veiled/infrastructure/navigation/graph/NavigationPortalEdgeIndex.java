package net.methanium.veiled.infrastructure.navigation.graph;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.*;

/** Portal-to-directed-edge lookup used to limit permission repairs to affected edges. */
public final class NavigationPortalEdgeIndex {
    private final List<NavigationEdge>[] byPortal;
    private final List<NavigationEdge> allEdges;

    @SuppressWarnings("unchecked")
    private NavigationPortalEdgeIndex(List<NavigationEdge>[] byPortal, List<NavigationEdge> allEdges) {
        this.byPortal = byPortal;
        this.allEdges = allEdges;
    }

    @SuppressWarnings("unchecked")
    public static NavigationPortalEdgeIndex build(NavigationGraph graph) {
        var mutable = (List<NavigationEdge>[]) new List<?>[graph.portals().size()];
        var allEdges = new ArrayList<NavigationEdge>();
        for (var outgoing : graph.adjacency()) for (var edge : outgoing) {
            allEdges.add(edge);
            for (int portal : edge.portals()) {
            if (mutable[portal] == null) mutable[portal] = new ArrayList<>();
            mutable[portal].add(edge);
            }
        }
        for (int i = 0; i < mutable.length; i++) if (mutable[i] != null) mutable[i] = List.copyOf(mutable[i]);
        return new NavigationPortalEdgeIndex(mutable, List.copyOf(allEdges));
    }

    public List<NavigationEdge> affected(NavigationAccessSnapshot before, NavigationAccessSnapshot after) {
        if (before.permitted() != after.permitted()) return allEdges;
        var changed = new HashSet<>(before.blockedPortals());
        changed.addAll(after.blockedPortals());
        var retained = new HashSet<>(before.blockedPortals());
        retained.retainAll(after.blockedPortals());
        changed.removeAll(retained);
        var edges = Collections.newSetFromMap(new IdentityHashMap<NavigationEdge, Boolean>());
        for (int portal : changed) if (portal >= 0 && portal < byPortal.length && byPortal[portal] != null)
            edges.addAll(byPortal[portal]);
        return List.copyOf(edges);
    }
}
