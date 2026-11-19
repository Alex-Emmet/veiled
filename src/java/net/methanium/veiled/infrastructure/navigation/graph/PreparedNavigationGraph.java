package net.methanium.veiled.infrastructure.navigation.graph;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


public record PreparedNavigationGraph(NavigationGraph graph, NavigationSpatialIndex spatialIndex, NavigationReverseIndex reverseIndex) {
    public static PreparedNavigationGraph build(NavigationGraph graph) {
        return new PreparedNavigationGraph(graph, NavigationSpatialIndex.build(graph), NavigationReverseIndex.build(graph));
    }
}
