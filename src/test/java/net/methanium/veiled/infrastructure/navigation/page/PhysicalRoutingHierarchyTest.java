package net.methanium.veiled.infrastructure.navigation.page;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.util.List;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class PhysicalRoutingHierarchyTest {
    @Test
    void stackedFloorsKeepTheDirectedStairsDetourAndRoundTrip() throws Exception {
        var builder = new PhysicalRoutingHierarchy.Builder(true, () -> {});
        var lower = new Vec3(1, 1, 1);
        var corner = new Vec3(1, 1, 9);
        var stairs = new Vec3(33, 1, 9);
        var upperStairs = new Vec3(33, 9, 9);
        var upper = new Vec3(1, 9, 9);
        edge(builder, lower, corner, 8);
        edge(builder, corner, stairs, 32);
        edge(builder, stairs, upperStairs, 8);
        edge(builder, upperStairs, upper, 32);
        var hierarchy = PhysicalRoutingHierarchy.decode(ByteBuffer.wrap(builder.finish().encode()), true);
        var estimate = hierarchy.to(target(upper));
        assertTrue(estimate.applyAsDouble(lower) >= 79.5);
        assertTrue(estimate.applyAsDouble(lower) > lower.distanceTo(upper));
        assertTrue(estimate.applyAsDouble(lower) <= 80);
        assertTrue(estimate.applyAsDouble(stairs) <= 40);
        assertTrue(estimate.applyAsDouble(upperStairs) <= 32);
        assertEquals(0, estimate.applyAsDouble(upper));
        assertEquals(0, hierarchy.to(target(lower)).applyAsDouble(upper));
    }

    @Test
    void coarseningKeepsLargePhysicalMapsBoundedAndOptimistic() throws Exception {
        var builder = new PhysicalRoutingHierarchy.Builder(false, () -> {});
        for (int i = 0; i < 2048; i++) edge(builder, new Vec3(i * 16 + 1, 1, 1), new Vec3((i + 1) * 16 + 1, 1, 1), 16);
        byte[] bytes = builder.finish().encode();
        assertEquals(4096, bytes.length);
        var estimate = PhysicalRoutingHierarchy.decode(ByteBuffer.wrap(bytes), false).to(target(new Vec3(32769, 1, 1)));
        for (int i = 0; i <= 2048; i++) {
            double cost = estimate.applyAsDouble(new Vec3(i * 16 + 1, 1, 1));
            assertTrue(cost >= 0 && cost <= (2048 - i) * 16);
        }
    }

    private static PositionTarget target(Vec3 point) {
        return new PositionTarget(new PositionAnchor(point.x, point.y, point.z, 0, 0), 0.1, 0.1);
    }

    private static void edge(PhysicalRoutingHierarchy.Builder builder, Vec3 from, Vec3 to, double cost) {
        var source = new NavigationNodeRef(NavigationPageId.containing(from), 0, 0);
        var end = new NavigationNodeRef(NavigationPageId.containing(to), 0, 0);
        var arc = new NavigationPage.Arc(end, TraversalType.WALK, cost, List.of(to), List.of());
        builder.accept(new ShardedNavigationPage.Outgoing(
            ShardedNavigationPage.Key.adjacency(source, ShardedNavigationPage.Kind.OUTGOING, 0), List.of(arc)));
    }
}
