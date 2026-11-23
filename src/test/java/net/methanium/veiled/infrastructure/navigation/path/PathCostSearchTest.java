package net.methanium.veiled.infrastructure.navigation.path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.minecraft.world.phys.Vec3;

final class PathCostSearchTest {
    @Test
    void skipsBlockedDirectedRoadAndDoesNotInventReverseConnections() throws IOException {
        var start = point(1, 0);
        var middle = point(2, 1);
        var destination = point(3, 2);
        var wrongWay = point(4, 3);
        var region = new PositionRegion(2.5, 1, .5, 0, 0, .25);
        var catalogue = new PathCatalogue(List.of(start, middle, destination, wrongWay), List.of(
            arc(1, start, destination, 2), arc(2, start, middle, 1), arc(3, middle, destination, 1),
            arc(4, destination, wrongWay, 1)), List.of(
            new PathCatalogue.Terminal(destination.id(), DestinationKey.of(region), region, destination.position(), 0, 0, 0)));
        var search = new PathCostSearch(catalogue, 8, 8);
        assertTrue(search.seed(0));
        assertEquals(PathCostSearch.Step.COMPLETE, search.advance(new PathWork(100), (arc, work) ->
            arc == 0 ? PathCostSearch.Availability.BLOCKED : PathCostSearch.Availability.ALLOWED));

        assertEquals(2, search.settledCost(start.id()).orElseThrow());
        var next = assertInstanceOf(PathCostSearch.Next.Road.class, search.next(start.id()));
        assertEquals(middle.id(), next.nextPoint());
        assertTrue(search.settledCost(wrongWay.id()).isEmpty());
    }

    @Test
    void retainsTheGateCursorAcrossOneUnitSlicesAndMissingChunks() throws IOException {
        var start = point(1, 0);
        var end = point(2, 2);
        var region = new PositionRegion(2.5, 1, .5, 0, 0, .25);
        var catalogue = new PathCatalogue(List.of(start, end), List.of(arc(1, start, end, 2)), List.of(
            new PathCatalogue.Terminal(end.id(), DestinationKey.of(region), region, end.position(), 0, 0, 0)));
        var search = new PathCostSearch(catalogue, 8, 8);
        assertTrue(search.seed(0));

        var gate = new PathCostSearch.Gate() {
            private int pieces;
            private boolean awaited;

            @Override public PathCostSearch.Availability check(int connection, PathWork work) {
                if (pieces == 1 && !awaited) {
                    awaited = true;
                    return PathCostSearch.Availability.MISSING;
                }
                assertTrue(work.take());
                return ++pieces < 3 ? PathCostSearch.Availability.INCOMPLETE : PathCostSearch.Availability.ALLOWED;
            }
        };

        assertEquals(PathCostSearch.Step.INCOMPLETE, search.advance(new PathWork(1), gate));
        assertEquals(PathCostSearch.Step.INCOMPLETE, search.advance(new PathWork(1), gate));
        assertEquals(PathCostSearch.Step.AWAITING_ASSETS, search.advance(new PathWork(1), gate));
        assertTrue(search.settledCost(start.id()).isEmpty());
        assertEquals(PathCostSearch.Step.INCOMPLETE, search.advance(new PathWork(1), gate));
        assertEquals(PathCostSearch.Step.COMPLETE, search.advance(new PathWork(10), gate));
        assertEquals(2, search.settledCost(start.id()).orElseThrow());
    }

    private static CompiledPathNetwork.Point point(int id, double x) {
        var position = new Vec3(x + .5, 1, .5);
        return new CompiledPathNetwork.Point(new UUID(0, id), position,
            new NavigationNodeRef(NavigationPageId.containing(position), id));
    }

    private static PathCatalogue.Connection arc(int id, CompiledPathNetwork.Point from, CompiledPathNetwork.Point to, double cost) {
        return new PathCatalogue.Connection(new UUID(1, id), from.id(), to.id(), cost, 1, 1);
    }
}
