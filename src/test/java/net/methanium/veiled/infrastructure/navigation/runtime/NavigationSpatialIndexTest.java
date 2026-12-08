package net.methanium.veiled.infrastructure.navigation.runtime;

import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.*;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NavigationSpatialIndexTest {
    @Test void indexMatchesFullScanIncludingTiesFloorsAndNegativeChunkBoundaries() {
        var random = new Random(42);
        var nodes = new ArrayList<NavigationNode>();
        for (int i = 0; i < 1000; i++) nodes.add(new NavigationNode(i,
            new Vec3(random.nextInt(-40, 40) / 2.0, random.nextInt(4) * 3, random.nextInt(-40, 40) / 2.0)));
        var graph = new NavigationGraph(1, NavigationGraph.STANDARD_PLAYER, nodes,
            nodes.stream().map(ignored -> List.<NavigationEdge>of()).toList(), List.of());
        var index = NavigationSpatialIndex.build(graph);
        var obstacles = new NavigationObstacles(List.of(new AABB(-1, 0, -1, 1, 2, 1)));
        for (int i = 0; i < 500; i++) {
            var origin = new Vec3(random.nextDouble(-20, 20), random.nextInt(4) * 3, random.nextDouble(-20, 20));
            int expected = -1;
            double distance = 2.25;
            for (var node : nodes) {
                double next = origin.distanceToSqr(node.position());
                if (next < distance && Math.abs(origin.y - node.position().y) <= .6 && obstacles.allows(origin, List.of(node.position()))) {
                    expected = node.id(); distance = next;
                }
            }
            assertEquals(expected, index.nearest(graph, origin, obstacles));
        }
    }
}
