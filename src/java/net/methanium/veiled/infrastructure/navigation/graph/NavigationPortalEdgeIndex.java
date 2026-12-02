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

    private final long portalReferences;

    private NavigationPortalEdgeIndex(List<NavigationEdge>[] byPortal, List<NavigationEdge> allEdges, long portalReferences) {
        this.byPortal = byPortal;
        this.allEdges = allEdges;
        this.portalReferences = portalReferences;
    }

    public static NavigationPortalEdgeIndex build(NavigationGraph graph) {
        return build(graph, () -> {});
    }

    @SuppressWarnings("unchecked")
    static NavigationPortalEdgeIndex build(NavigationGraph graph, Runnable checkpoint) {
        var mutable = (List<NavigationEdge>[]) new List<?>[graph.portals().size()];
        var allEdges = new ArrayList<NavigationEdge>();
        long references = 0;
        for (int from = 0; from < graph.adjacency().size(); from++) {
            NavigationGraphValidator.checkInterrupted(from, checkpoint);
            for (var edge : graph.adjacency().get(from)) {
                allEdges.add(edge);
                for (int portal : edge.portals()) {
                    if (mutable[portal] == null) mutable[portal] = new ArrayList<>();
                    mutable[portal].add(edge);
                    references++;
                }
            }
        }

        for (int i = 0; i < mutable.length; i++) {
            NavigationGraphValidator.checkInterrupted(i, checkpoint);
            if (mutable[i] != null) mutable[i] = List.copyOf(mutable[i]);
        }
        return new NavigationPortalEdgeIndex(mutable, List.copyOf(allEdges), references);
    }

    long portalReferences() { return portalReferences; }
    int edgeCount() { return allEdges.size(); }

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
