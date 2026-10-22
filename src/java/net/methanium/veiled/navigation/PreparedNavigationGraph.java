package net.methanium.veiled.navigation;

public record PreparedNavigationGraph(NavigationGraph graph, NavigationSpatialIndex spatialIndex, NavigationReverseIndex reverseIndex) {
    public static PreparedNavigationGraph build(NavigationGraph graph) {
        return new PreparedNavigationGraph(graph, NavigationSpatialIndex.build(graph), NavigationReverseIndex.build(graph));
    }
}
