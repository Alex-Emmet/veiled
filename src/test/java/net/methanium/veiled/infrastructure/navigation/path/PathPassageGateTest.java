package net.methanium.veiled.infrastructure.navigation.path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBoundaryClearance;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.model.geometry.PolygonArea;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class PathPassageGateTest {
    @Test
    void rejectsABodySweepAcrossANotchBetweenTwoLegalPoints() throws IOException {
        var from = new Vec3(2.5, 1, 5.5);
        var to = new Vec3(8.5, 1, 7.5);
        var area = new PolygonArea(List.of(new MapPoint(0, 0), new MapPoint(10, 0), new MapPoint(10, 10), new MapPoint(6, 10),
            new MapPoint(6, 4), new MapPoint(4, 4), new MapPoint(4, 10), new MapPoint(0, 10)));
        var boundary = NavigationBoundaryClearance.compile(area);
        assertTrue(boundary.contains(NavigationBoundaryClearance.body(from.x, from.z)));
        assertTrue(boundary.contains(NavigationBoundaryClearance.body(to.x, to.z)));

        var piece = new CompiledPathPiece(from, TraversalType.WALK, from.distanceTo(to), List.of(to), List.of());
        var road = new PathPassage(false, 0, from, to, piece.cost(), 1, 1);
        assertEquals(PathPassage.Availability.ALLOWED, gate(piece, Set.of(), null).check(road, new PathWork(1)));
        assertEquals(PathPassage.Availability.BLOCKED, gate(piece, Set.of(), boundary).check(road, new PathWork(1)));
    }

    @Test
    void disallowsTheTerminalApproachWhenItsPortalIsForbidden() throws IOException {
        var from = new Vec3(2.5, 1, 5.5);
        var door = new BlockPos(3, 1, 5);
        var to = new Vec3(4.5, 1, 5.5);
        var piece = new CompiledPathPiece(from, TraversalType.WALK, 2, List.of(to), List.of(door));
        var terminal = new PathPassage(true, 0, from, to, 2, 1, 1);
        assertEquals(PathPassage.Availability.BLOCKED, gate(piece, Set.of(door), null).check(terminal, new PathWork(1)));
    }

    private static PathPassage.Gate gate(CompiledPathPiece piece, Set<BlockPos> blocked, CompiledMovementPlan boundary) {
        var geometry = new NavigationSeedGeometry(NavigationObstacles.EMPTY, Set.of(), Set.of(), Set.of(), Set.of());
        var context = new PathSearchContext(piece.from(), false, blocked, geometry, boundary);
        return new PathPassage.Gate(new PathGraphAccess() {
            @Override public boolean hasCatalogue() { return true; }
            @Override public Asset<PathCatalogue> catalogue() { throw new UnsupportedOperationException(); }
            @Override public Asset<List<CompiledPathPiece>> chunk(PathAssetKey key) { return new Asset.Available<>(List.of(piece)); }
        }, context);
    }
}
