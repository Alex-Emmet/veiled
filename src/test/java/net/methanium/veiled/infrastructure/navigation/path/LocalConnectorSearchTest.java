package net.methanium.veiled.infrastructure.navigation.path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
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
    private static final NavigationObstacles FLOOR = new NavigationObstacles(List.of(new AABB(-4, 0, -4, 4, 1, 4)));

    @Test
    void aZeroLengthEntryWinsOverAShorterRoadTailAndResumesAfterThePageArrives() throws IOException {
        var start = candidate(0, ORIGIN, 50);
        var other = candidate(1, ORIGIN.add(1, 0, 0), 1);
        var graph = new Pages(start, other);
        var search = search(graph, Set.of(), List.of(start, other));
        var pending = assertInstanceOf(LocalConnectorSearch.Step.AwaitingPage.class, untilSettled(search));
        assertEquals(PAGE, pending.page());

        graph.available = true;
        var found = assertInstanceOf(LocalConnectorSearch.Step.Found.class, untilSettled(search));
        assertEquals(start.point().id(), found.score().pointId());
        assertEquals(0, found.score().connectorCost());
        assertEquals(List.of(ORIGIN), found.route().waypoints());
        assertEquals(0, graph.accounting.usage().graphUnits());
    }

    @Test
    void widensAfterFivePointsHaveNoDirectedTailAndRejectsASeedAcrossAForbiddenDoor() throws IOException {
        var first = candidate(0, ORIGIN, Double.POSITIVE_INFINITY);
        var later = candidate(1, ORIGIN.add(1, 0, 0), 1);
        var candidates = List.of(first, first, first, first, first, later);
        var graph = new Pages(first, later);
        graph.available = true;
        var found = assertInstanceOf(LocalConnectorSearch.Step.Found.class, untilSettled(search(graph, Set.of(), candidates)));
        assertEquals(later.point().id(), found.score().pointId());
        assertInstanceOf(LocalConnectorSearch.Step.NoAttachment.class,
            untilSettled(search(graph, Set.of(new BlockPos(1, 1, 0)), candidates)));
    }

    private static LocalConnectorSearch search(Pages graph, Set<BlockPos> blocked, List<LocalConnectorSearch.Candidate> candidates) {
        var geometry = new NavigationSeedGeometry(FLOOR, Set.of(), Set.of(), Set.of(),
            Set.of(ChunkPos.pack(-1, 0), ChunkPos.pack(0, 0)));
        var context = new PathSearchContext(ORIGIN, false, blocked, geometry, null);
        return new LocalConnectorSearch(graph, context, PathAttachmentPolicy.DEFAULT, candidates);
    }

    private static LocalConnectorSearch.Step untilSettled(LocalConnectorSearch search) throws IOException {
        for (int slice = 0; slice < 50; slice++) {
            var step = search.advance(new PathWork(1));
            if (!(step instanceof LocalConnectorSearch.Step.Incomplete)) return step;
        }
        throw new AssertionError("Local connector did not complete");
    }

    private static LocalConnectorSearch.Candidate candidate(int index, Vec3 position, double tail) {
        return new LocalConnectorSearch.Candidate(
            new CompiledPathNetwork.Point(new UUID(0, index), position, new NavigationNodeRef(PAGE, index)), tail);
    }

    private static final class Pages implements NavigationGraphAccess {
        final NavigationAccounting accounting = new NavigationAccounting();
        final NavigationPage page;
        boolean available;

        Pages(LocalConnectorSearch.Candidate first, LocalConnectorSearch.Candidate second) {
            page = new NavigationPage(PAGE, List.of(node(first), node(second)));
        }

        private static NavigationPage.Node node(LocalConnectorSearch.Candidate candidate) {
            var point = candidate.point();
            return new NavigationPage.Node(new NavigationNode(point.binding().localId(), point.position()), List.of(), List.of());
        }

        @Override public NavigationArtifactIdentity identity() { throw new UnsupportedOperationException(); }

        @Override public NavigationPageLookup acquire(NavigationPageId id) {
            if (!PAGE.equals(id)) return new NavigationPageLookup.Absent(null);
            return available ? new NavigationPageLookup.Available(new NavigationPageLease(page, accounting))
                : new NavigationPageLookup.Missing(id);
        }
    }
}
