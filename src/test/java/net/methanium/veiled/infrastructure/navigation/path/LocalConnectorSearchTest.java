package net.methanium.veiled.infrastructure.navigation.path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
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
            var found = assertInstanceOf(LocalConnectorSearch.Step.Found.class, search.extract(other.binding(), new PathWork(4)));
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
                search.advance(candidates, new PathWork(40), true, Double.POSITIVE_INFINITY));
            assertEquals(List.of(new LocalConnectorSearch.Attachment(first, 0)), available.attachments());
            assertFalse(available.exhausted());

            var work = new PathWork(2);
            var bounded = assertInstanceOf(LocalConnectorSearch.Step.Complete.class, search.advance(candidates, work, false, 1));
            assertEquals(available.attachments(), bounded.attachments());
            assertFalse(bounded.exhausted());
            assertEquals(1, work.remaining());

            var widened = assertInstanceOf(LocalConnectorSearch.Step.Complete.class,
                search.advance(candidates, new PathWork(2), false, 2));
            assertEquals(List.of(new LocalConnectorSearch.Attachment(first, 0),
                new LocalConnectorSearch.Attachment(distant, 2)), widened.attachments());
            assertTrue(widened.exhausted());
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
        var geometry = new NavigationSeedGeometry(FLOOR, Set.of(), Set.of(), Set.of(),
            Set.of(ChunkPos.pack(-1, 0), ChunkPos.pack(0, 0)));
        var context = new PathSearchContext(ORIGIN, false, blocked, geometry, null);
        return new LocalConnectorSearch(graph, context, PathAttachmentPolicy.DEFAULT);
    }

    private static LocalConnectorSearch.Step untilSettled(LocalConnectorSearch search,
            List<CompiledPathNetwork.Point> candidates) throws IOException {
        for (int slice = 0; slice < 50; slice++) {
            var step = search.advance(candidates, new PathWork(1));
            if (!(step instanceof LocalConnectorSearch.Step.Incomplete)) return step;
        }
        throw new AssertionError("Local connector did not complete");
    }

    private static CompiledPathNetwork.Point point(int index, Vec3 position) {
        return new CompiledPathNetwork.Point(new UUID(0, index), position, new NavigationNodeRef(PAGE, index));
    }

    private static final class Pages implements NavigationGraphAccess {
        final NavigationAccounting accounting = new NavigationAccounting();
        final NavigationPage page;
        boolean available;

        Pages(CompiledPathNetwork.Point first, CompiledPathNetwork.Point second) {
            List<NavigationPage.Arc> arcs = second.position().distanceTo(first.position()) > 1
                ? List.of(new NavigationPage.Arc(second.binding(), TraversalType.WALK,
                    first.position().distanceTo(second.position()), List.of(second.position()), List.of()))
                : List.of();
            page = new NavigationPage(PAGE, List.of(node(first, arcs), node(second, List.of())));
        }

        private static NavigationPage.Node node(CompiledPathNetwork.Point point, List<NavigationPage.Arc> outgoing) {
            return new NavigationPage.Node(new NavigationNode(point.binding().localId(), point.position()), outgoing, List.of());
        }

        @Override public NavigationArtifactIdentity identity() { throw new UnsupportedOperationException(); }

        @Override public NavigationPageLookup acquire(NavigationPageId id) {
            if (!PAGE.equals(id)) return new NavigationPageLookup.Absent(null);
            return available ? new NavigationPageLookup.Available(new NavigationPageLease(page, accounting))
                : new NavigationPageLookup.Missing(id);
        }
    }
}
