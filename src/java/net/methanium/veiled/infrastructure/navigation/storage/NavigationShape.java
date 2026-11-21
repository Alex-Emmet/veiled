package net.methanium.veiled.infrastructure.navigation.storage;

import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;

public record NavigationShape(long nodes, long edges, long passagePoints, long portalReferences,
        long graphPortals, long adjacencyRows, long nonEmptyAdjacencyRows, long nonEmptyPortalLists,
        long inflatedBytes) {
    public static NavigationShape of(NavigationGraph graph) {
        long edges = 0, points = 0, references = 0, rows = 0, lists = 0;
        for (var row : graph.adjacency()) {
            if (!row.isEmpty()) rows++;
            edges += row.size();
            for (var edge : row) {
                points += edge.passage().size();
                references += edge.portals().size();
                if (!edge.portals().isEmpty()) lists++;
            }
        }

        return new NavigationShape(graph.nodes().size(), edges, points, references, graph.portals().size(),
            graph.adjacency().size(), rows, lists, 0);
    }

    long graphUnits() {
        return nodes + edges * 2 + passagePoints + portalReferences + graphPortals + adjacencyRows
            + nonEmptyAdjacencyRows + nonEmptyPortalLists;
    }

    long indexUnits() {
        return nodes * 3 + 1 + edges * 2 + portalReferences + graphPortals;
    }

    long builderUnits(boolean prepared) {
        return graphUnits() + (prepared ? indexUnits() + nodes * 3 + graphPortals : 0);
    }

    public long destinationUnits() {
        return nodes * 3 + edges + 2 + 2 * ((nodes + Long.SIZE - 1) / Long.SIZE);
    }

    // Estimated retained bytes for the Java 25 object representation with compressed references and 8-byte alignment.
    public long estimatedGraphBytes() {
        return 128 + nodes * (24 + 40 + 4) + graphPortals * (24 + 4) + adjacencyRows * 4
            + nonEmptyAdjacencyRows * 40 + edges * (40 + 4 + 40) + passagePoints * (40 + 4)
            + nonEmptyPortalLists * 40 + portalReferences * (16 + 4);
    }
}
