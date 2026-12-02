package net.methanium.veiled.spatial;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalArcRef;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.minecraft.world.phys.Vec3;

final class PagedNavigationWindowFixture {
    private static final int FIRST_LEG = 1088;
    private static final int PIECE_SEGMENTS = 4;
    private final List<Vec3> vertices = new ArrayList<>();
    private final List<NavigationNodeRef> refs = new ArrayList<>();
    private final List<CompiledPathPiece> pieces = new ArrayList<>();

    PagedNavigationWindowFixture(Vec3 start, Vec3 bend, Vec3 goal) {
        vertices.add(start);
        for (int i = 1; i <= FIRST_LEG; i++) vertices.add(start.lerp(bend, i / (double) FIRST_LEG));
        for (int i = 1; i <= 16; i++) vertices.add(bend.lerp(goal, i / 16.0));

        var pageSizes = new HashMap<NavigationPageId, Integer>();
        for (int i = 0; i < vertices.size(); i += PIECE_SEGMENTS) {
            var coordinate = NavigationPageId.containing(vertices.get(i));
            refs.add(new NavigationNodeRef(coordinate, pageSizes.merge(coordinate, 1, Integer::sum) - 1));
            if (i == vertices.size() - 1) break;
            var passage = vertices.subList(i + 1, i + PIECE_SEGMENTS + 1);
            double cost = TraversalType.WALK.passageCost(vertices.get(i), passage);
            pieces.add(new CompiledPathPiece(vertices.get(i), TraversalType.WALK, cost, passage, List.of()));
        }
    }

    List<Vec3> firstWindow() { return vertices.subList(0, 257); }

    List<Vec3> steps() { return List.of(vertices.get(64), vertices.get(128), vertices.get(192), vertices.get(255)); }

    List<NavigationPage> pages() {
        var pages = new TreeMap<NavigationPageId, List<NavigationPage.Node>>();
        for (int i = 0; i < refs.size(); i++) {
            var ref = refs.get(i);
            var node = new NavigationNode(ref.localId(), vertices.get(i * PIECE_SEGMENTS));
            var incoming = new ArrayList<NavigationNodeRef>(2);
            var outgoing = new ArrayList<NavigationPage.Arc>(2);
            if (i < pieces.size()) {
                var piece = pieces.get(i);
                incoming.add(refs.get(i + 1));
                outgoing.add(new NavigationPage.Arc(refs.get(i + 1), piece.traversal(), piece.cost(), piece.passage(), piece.portals()));
            }
            if (i > 0) {
                var previous = refs.get(i - 1);
                int offset = i * PIECE_SEGMENTS;
                var passage = vertices.subList(offset - PIECE_SEGMENTS, offset).reversed();
                double cost = TraversalType.WALK.passageCost(node.position(), passage);
                incoming.add(previous);
                outgoing.add(new NavigationPage.Arc(previous, TraversalType.WALK, cost, passage, List.of()));
            }
            incoming.sort(NavigationNodeRef::compareTo);
            pages.computeIfAbsent(ref.page(), ignored -> new ArrayList<>()).add(new NavigationPage.Node(node, outgoing, incoming));
        }
        return pages.entrySet().stream().map(entry -> new NavigationPage(entry.getKey(), entry.getValue())).toList();
    }

    PathNetworkDefinition seal(Path path, String identity, long revision, List<PositionRegion> destinations,
            Runnable checkpoint) throws IOException {
        var start = point(1, 0);
        var end = point(2, pieces.size());
        var link = new PathLink(new UUID(0, 3), start.id(), end.id(), PathLink.Direction.FORWARD);
        var source = new PathNetworkDefinition(List.of(sourcePoint(start), sourcePoint(end)), List.of(link));
        var target = destinations.getLast();
        PagedNavigationFile.sealShardedPaths(path, identity, revision, new NavigationValidationInput(destinations, source), writer -> {
            writer.points(List.of(start, end));
            writer.routedConnection(link.id(), start, end, sink -> {
                for (int i = 0; i < pieces.size(); i++) sink.accept(new PhysicalArcRef(refs.get(i), 0), pieces.get(i));
            });
            writer.routedTerminal(end, DestinationKey.of(target), target, ignored -> {});
            return List.of();
        }, checkpoint);
        return source;
    }

    private CompiledPathNetwork.Point point(int id, int piece) {
        return new CompiledPathNetwork.Point(new UUID(0, id), vertices.get(piece * PIECE_SEGMENTS), refs.get(piece));
    }

    private static PathPoint sourcePoint(CompiledPathNetwork.Point point) {
        var position = point.position();
        return new PathPoint(point.id(), position.x, position.y, position.z);
    }
}
