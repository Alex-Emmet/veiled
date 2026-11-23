package net.methanium.veiled.infrastructure.navigation.graph;

public record PreparedNavigationGraph(NavigationGraph graph, NavigationSpatialIndex spatialIndex,
        NavigationReverseIndex reverseIndex, NavigationPortalEdgeIndex portalEdgeIndex, IndexShape indexShape) {
    public record IndexShape(long spatialNodeIds, long spatialBuckets, long reverseOffsets,
            long reversePredecessors, long portalEdgeReferences, long allEdgeReferences, long portalSlots) {
        public long units() {
            return spatialNodeIds + spatialBuckets + reverseOffsets + reversePredecessors
                + portalEdgeReferences + allEdgeReferences + portalSlots;
        }

        public long primitivePayloadBytes() {
            return Integer.BYTES * (spatialNodeIds + reverseOffsets + reversePredecessors);
        }
    }

    public static PreparedNavigationGraph build(NavigationGraph graph) {
        return build(graph, () -> {});
    }

    public static PreparedNavigationGraph build(NavigationGraph graph, Runnable checkpoint) {
        var spatial = NavigationSpatialIndex.build(graph, checkpoint);
        var reverse = NavigationReverseIndex.build(graph, checkpoint);
        var portals = NavigationPortalEdgeIndex.build(graph, checkpoint);
        var shape = new IndexShape(graph.nodes().size(), spatial.bucketCount(), reverse.offsets().length,
            reverse.predecessors().length, portals.portalReferences(), portals.edgeCount(), graph.portals().size());
        return new PreparedNavigationGraph(graph, spatial, reverse, portals, shape);
    }
}
