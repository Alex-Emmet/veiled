package net.methanium.veiled.client.navigation;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationEdge;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.graph.PreparedNavigationGraph;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot;
import net.methanium.veiled.infrastructure.navigation.search.DStarLitePlanner;
import net.methanium.veiled.infrastructure.navigation.search.NavigationSearchResult;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class ClientNavigationObstructionTest {
    @Test void movingWithinTheSameSectionsChangesTheGeometryKey() {
        var region = new ClientNavigationObservation.Region(7);
        assertNotEquals(region.key(null, new BlockPos(7, 7, 7)), region.key(null, new BlockPos(8, 7, 7)));
    }

    @Test void observedMovementChecksCollisionsBetweenLegacySweepSamples() {
        var from = new Vec3(0, 1, 0);
        var to = new Vec3(1, 1, 1);
        var obstacles = new NavigationObstacles(List.of(new AABB(.75, 1, .1, .8, 2, .17)));
        var geometry = new NavigationSeedGeometry(obstacles, Set.of(), Set.of(), Set.of(), Set.of());
        var validator = new NavigationSeedValidator(from, false, geometry, null, Set.of());

        assertTrue(validator.allowsPassage(from, List.of(to)));
        assertFalse(validator.allowsObservedMovement(from, to));
    }

    @Test void newAndLaggingPlannersReceiveTheFullObstructionSnapshot() {
        var goal = new Vec3(1, 0, 0);
        var edge = new NavigationEdge(0, 1, 1, List.of(goal), List.of());
        var graph = new NavigationGraph(1, NavigationGraph.STANDARD_PLAYER,
            List.of(new NavigationNode(0, Vec3.ZERO), new NavigationNode(1, goal)),
            List.of(List.of(edge), List.of()), List.of());
        var prepared = PreparedNavigationGraph.build(graph);
        var target = new PositionRegion(1, 0, 0, 0, 0, .1);
        var access = new NavigationAccessSnapshot(1, true, Set.of());
        var source = new Object();
        var clear = new ClientNavigationObstacleTracker.Update(source, 0, 1, NavigationObstacles.EMPTY, Map.of(), Set.of());
        var unchangedBlocked = new ClientNavigationObstacleTracker.Update(source, 2, 2, NavigationObstacles.EMPTY, Map.of(), Set.of(edge));
        var clearAgain = new ClientNavigationObstacleTracker.Update(source, 3, 3, NavigationObstacles.EMPTY, Map.of(), Set.of());

        var original = new DStarLitePlanner(prepared, target, 0, access);
        ClientNavigationService.applyObstructions(original, null, clear);
        assertInstanceOf(NavigationSearchResult.Found.class, original.repairAndExtract(100));
        ClientNavigationService.applyObstructions(original, clear, unchangedBlocked);
        assertInstanceOf(NavigationSearchResult.Unreachable.class, original.repairAndExtract(100));

        var replacement = new DStarLitePlanner(prepared, target, 0, access);
        ClientNavigationService.applyObstructions(replacement, null, unchangedBlocked);
        assertInstanceOf(NavigationSearchResult.Unreachable.class, replacement.repairAndExtract(100));
        ClientNavigationService.applyObstructions(replacement, unchangedBlocked, clearAgain);
        assertInstanceOf(NavigationSearchResult.Found.class, replacement.repairAndExtract(100));
    }
}
