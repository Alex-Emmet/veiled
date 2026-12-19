package net.methanium.veiled.infrastructure.navigation.path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLease;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class LocalConnectorSearchTest {
    private static final Vec3 ORIGIN = new Vec3(.25, 1, .5);
    private static final NavigationPageId PAGE = NavigationPageId.containing(ORIGIN);
    private static final NavigationObstacles FLOOR = new NavigationObstacles(List.of(new AABB(-4, 0, -4, 8, 1, 4)));

    @Test
    void settlesEachAttachmentAfterPageArrivalAndReconstructsOnlyTheRequestedRoute() throws IOException {
        var start = point(0, ORIGIN);
        var other = point(1, ORIGIN.add(1, 0, 0));
        var graph = new Pages(start, other);
        try (var search = search(graph, Set.of())) {
            var candidates = List.of(start, other);
            var pending = assertInstanceOf(LocalConnectorSearch.Step.AwaitingPage.class, untilSettled(search, candidates));
            assertEquals(PAGE, pending.page().coordinate());

            graph.available = true;
            var complete = assertInstanceOf(LocalConnectorSearch.Step.Complete.class, untilSettled(search, candidates));
            assertEquals(List.of(new LocalConnectorSearch.Attachment(start, 0),
                new LocalConnectorSearch.Attachment(other, 1)), complete.attachments());
            var found = assertInstanceOf(LocalConnectorSearch.Step.Found.class, search.extract(complete.attachments().getLast(), new PathWork(4)));
            assertEquals(List.of(ORIGIN, other.position()), found.route().waypoints());
            assertEquals(0, graph.accounting.usage().graphUnits());
        }
    }

    @Test
    void preservesExpansionOfTheFirstGroupsFinalNodeForALaterAttachment() throws IOException {
        var first = point(0, ORIGIN);
        var later = point(1, ORIGIN.add(2, 0, 0));
        var graph = new Pages(first, later);
        graph.available = true;
        try (var search = search(graph, Set.of())) {
            var current = assertInstanceOf(LocalConnectorSearch.Step.Complete.class, untilSettled(search, List.of(first)));
            assertEquals(List.of(new LocalConnectorSearch.Attachment(first, 0)), current.attachments());
            var widened = assertInstanceOf(LocalConnectorSearch.Step.Complete.class, untilSettled(search, List.of(later)));
            assertEquals(List.of(new LocalConnectorSearch.Attachment(later, 2)), widened.attachments());
        }
    }

    @Test
    void canRejectDistantConnectorsWithinTheWorkBoundOfAKnownJourney() throws IOException {
        var first = point(0, ORIGIN);
        var distant = point(1, ORIGIN.add(2, 0, 0));
        var graph = new Pages(first, distant);
        graph.available = true;
        try (var search = search(graph, Set.of())) {
            var candidates = List.of(first, distant);
            var available = assertInstanceOf(LocalConnectorSearch.Step.Complete.class,
                search.advance(List.of(first), new PathWork(40), false, Double.POSITIVE_INFINITY));
            assertEquals(List.of(new LocalConnectorSearch.Attachment(first, 0)), available.attachments());

            assertInstanceOf(LocalConnectorSearch.Step.Incomplete.class, search.advance(candidates, new PathWork(2), false, 1));
            var bounded = assertInstanceOf(LocalConnectorSearch.Step.Complete.class,
                search.advance(candidates, new PathWork(12), false, 1));
            assertEquals(available.attachments(), bounded.attachments());
            assertFalse(bounded.exhausted());

            var widened = assertInstanceOf(LocalConnectorSearch.Step.Complete.class,
                search.advance(candidates, new PathWork(12), false, 2));
            assertEquals(List.of(new LocalConnectorSearch.Attachment(first, 0),
                new LocalConnectorSearch.Attachment(distant, 2)), widened.attachments());
            assertTrue(widened.exhausted());
        }
    }

    @Test
    void attachesANearbyMarkerByWalkingWithoutAGraphSearch() throws IOException {
        for (double distance : new double[] {3, 6}) {
            var start = point(0, ORIGIN);
            var marker = remote(1, ORIGIN.add(distance, 0, 0));
            var graph = new Pages(start, marker, false);
            graph.available = true;
            try (var search = search(graph, Set.of())) {
                var complete = assertInstanceOf(LocalConnectorSearch.Step.Complete.class,
                    search.advance(List.of(marker), new PathWork(128), true, Double.POSITIVE_INFINITY));
                assertEquals(List.of(new LocalConnectorSearch.Attachment(marker, distance)), complete.attachments());
                assertEquals(1, graph.acquisitions);

                var found = assertInstanceOf(LocalConnectorSearch.Step.Found.class, search.extract(complete.attachments().getFirst(), new PathWork(4)));
                assertEquals(List.of(ORIGIN, marker.position()), found.route().waypoints());
            }
        }
    }

    @Test
    void rejectsNearbyMarkersBehindAWallOrOnAnotherFloor() throws IOException {
        var wall = new AABB(2, 1, -4, 2.5, 4, 4);
        var floor = new AABB(2, 3, -4, 8, 3.5, 4);
        var blocked = List.of(remote(1, ORIGIN.add(4, 0, 0)), remote(1, ORIGIN.add(4, 2.5, 0)));
        var obstacles = List.of(wall, floor);
        for (int i = 0; i < blocked.size(); i++) {
            var marker = blocked.get(i);
            var graph = new Pages(point(0, ORIGIN), marker, false);
            graph.available = true;
            var boxes = new ArrayList<>(FLOOR.boxes());
            boxes.add(obstacles.get(i));
            try (var search = search(graph, Set.of(), new NavigationObstacles(boxes), PathAttachmentPolicy.DEFAULT)) {
                var complete = assertInstanceOf(LocalConnectorSearch.Step.Complete.class,
                    untilSettled(search, List.of(marker), true));
                assertEquals(List.of(), complete.attachments());
            }
        }
    }

    @Test
    void spillsAnOverflowingSearchWithoutChangingItsAttachments() throws IOException {
        var start = point(0, ORIGIN);
        var other = point(1, ORIGIN.add(2, 0, 0));
        var candidates = List.of(start, other);
        var tight = new PathAttachmentPolicy(24, 5, 40, 1, 1, 5, 400_000);
        List<LocalConnectorSearch.Attachment> expected = null;
        for (var policy : List.of(PathAttachmentPolicy.DEFAULT, tight)) {
            var graph = new Pages(start, other);
            graph.available = true;
            try (var search = search(graph, Set.of(), FLOOR, policy)) {
                var complete = assertInstanceOf(LocalConnectorSearch.Step.Complete.class, untilSettled(search, candidates));
                if (expected == null) expected = complete.attachments();
                assertEquals(expected, complete.attachments());
                var found = assertInstanceOf(LocalConnectorSearch.Step.Found.class, search.extract(complete.attachments().getLast(), new PathWork(4)));
                assertEquals(List.of(ORIGIN, other.position()), found.route().waypoints());
            }
        }
        assertEquals(List.of(new LocalConnectorSearch.Attachment(start, 0), new LocalConnectorSearch.Attachment(other, 2)), expected);
    }

    @Test
    void keepsSmallConnectorStoresResidentAndSpillsInTheSameOrder() throws IOException {
        try (var resident = new LocalConnectorStore(20_000, 40_000);
                var spilling = new LocalConnectorStore(20_000, 40_000, 3 * LocalConnectorStore.LABEL_BYTES)) {
            var probe = new NavigationNodeRef(PAGE, 99);
            assertFalse(resident.settled(probe));
            assertFalse(resident.spilled());
            for (var store : List.of(resident, spilling)) {
                for (int i = 0; i < 16; i++) {
                    var label = new LocalConnectorSearch.Label(i % 5, ORIGIN.add(i, 0, 0),
                        new LocalConnectorSearch.Parent(null, List.of(ORIGIN.add(i, 0, 0)), List.of(), TraversalType.WALK));
                    store.offer(new NavigationNodeRef(PAGE, i), label, i % 5 + (15 - i) * .1);
                    if (store.maintenancePending()) {
                        assertFalse(store.advanceMaintenance(new PathWork(1)));
                        assertFalse(store.spilled());
                        assertEquals(label, store.get(new NavigationNodeRef(PAGE, i)));
                        while (!store.advanceMaintenance(new PathWork(1))) {}
                    }
                }
                store.settle(new NavigationNodeRef(PAGE, 3));
            }
            assertFalse(resident.spilled());
            assertTrue(spilling.spilled());
            assertTrue(spilling.settled(new NavigationNodeRef(PAGE, 3)));
            assertEquals(resident.leadingEntries(16), spilling.leadingEntries(16));

            for (var store : List.of(resident, spilling)) {
                var previous = store.leadingEntries(16);
                store.beginReprioritize(position -> position.x);
                assertFalse(store.advanceMaintenance(new PathWork(1)));
                assertEquals(previous, store.leadingEntries(16));
                while (!store.advanceMaintenance(new PathWork(1))) {}
            }
            while (resident.peek() != null) {
                assertEquals(resident.peek(), spilling.peek());
                assertEquals(resident.get(resident.peek().node()), spilling.get(spilling.peek().node()));
                resident.remove();
                spilling.remove();
            }
            assertNull(spilling.peek());
        }
    }

    @Test
    void rejectsASeedAcrossAForbiddenDoor() throws IOException {
        var first = point(0, ORIGIN);
        var other = point(1, ORIGIN.add(1, 0, 0));
        var graph = new Pages(first, other);
        graph.available = true;
        try (var search = search(graph, Set.of(new BlockPos(1, 1, 0)))) {
            var complete = assertInstanceOf(LocalConnectorSearch.Step.Complete.class,
                search.advance(List.of(other), new PathWork(128), true, Double.POSITIVE_INFINITY));
            assertEquals(List.of(), complete.attachments());
        }
    }

    private static LocalConnectorSearch search(Pages graph, Set<BlockPos> blocked) {
        return search(graph, blocked, FLOOR, PathAttachmentPolicy.DEFAULT);
    }

    private static LocalConnectorSearch search(Pages graph, Set<BlockPos> blocked, NavigationObstacles obstacles,
            PathAttachmentPolicy policy) {
        var geometry = new NavigationSeedGeometry(obstacles, Set.of(), Set.of(), Set.of(),
            Set.of(ChunkPos.pack(-1, 0), ChunkPos.pack(0, 0)));
        var context = new PathSearchContext(ORIGIN, false, blocked, geometry, null);
        return new LocalConnectorSearch(graph, context, policy);
    }

    private static LocalConnectorSearch.Step untilSettled(LocalConnectorSearch search,
            List<CompiledPathNetwork.Point> candidates) throws IOException {
        return untilSettled(search, candidates, false);
    }

    private static LocalConnectorSearch.Step untilSettled(LocalConnectorSearch search,
            List<CompiledPathNetwork.Point> candidates, boolean first) throws IOException {
        for (int slice = 0; slice < 50; slice++) {
            var step = search.advance(candidates, new PathWork(1), first, Double.POSITIVE_INFINITY);
            if (!(step instanceof LocalConnectorSearch.Step.Incomplete)) return step;
        }
        throw new AssertionError("Local connector did not complete");
    }

    private static CompiledPathNetwork.Point point(int index, Vec3 position) {
        return new CompiledPathNetwork.Point(new UUID(0, index), position, new NavigationNodeRef(PAGE, index));
    }

    private static CompiledPathNetwork.Point remote(int index, Vec3 position) {
        var page = NavigationPageId.containing(position);
        return new CompiledPathNetwork.Point(new UUID(0, index), position, new NavigationNodeRef(page, PAGE.equals(page) ? index : 0));
    }

    private static final class Pages implements NavigationGraphAccess {
        final NavigationAccounting accounting = new NavigationAccounting();
        final Map<NavigationPageId, NavigationPage> pages;
        boolean available;
        int acquisitions;

        Pages(CompiledPathNetwork.Point first, CompiledPathNetwork.Point second) {
            this(first, second, true);
        }

        Pages(CompiledPathNetwork.Point first, CompiledPathNetwork.Point second, boolean linked) {
            List<NavigationPage.Arc> arcs = linked && second.position().distanceTo(first.position()) > 1
                ? List.of(new NavigationPage.Arc(second.binding(), TraversalType.WALK,
                    first.position().distanceTo(second.position()), List.of(second.position()), List.of()))
                : List.of();
            var firstPage = first.binding().page();
            var secondPage = second.binding().page();
            pages = firstPage.equals(secondPage)
                ? Map.of(firstPage, new NavigationPage(firstPage, List.of(node(first, arcs), node(second, List.of()))))
                : Map.of(firstPage, new NavigationPage(firstPage, List.of(node(first, arcs))),
                    secondPage, new NavigationPage(secondPage, List.of(node(second, List.of()))));
        }

        private static NavigationPage.Node node(CompiledPathNetwork.Point point, List<NavigationPage.Arc> outgoing) {
            return new NavigationPage.Node(new NavigationNode(point.binding().localId(), point.position()), outgoing, List.of());
        }

        @Override public NavigationArtifactIdentity identity() { throw new UnsupportedOperationException(); }

        @Override public NavigationPageLookup acquire(NavigationPageId id) {
            acquisitions++;
            var page = pages.get(id);
            if (page == null) return new NavigationPageLookup.Absent(null);
            return available ? new NavigationPageLookup.Available(new NavigationPageLease(page, accounting))
                : new NavigationPageLookup.Missing(id);
        }
    }
}
