package net.methanium.veiled.infrastructure.navigation.page;

import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.UUID;
import java.util.function.IntFunction;
import java.util.stream.Collectors;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeKind;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Point;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.PathPortalDigest;
import net.methanium.veiled.infrastructure.navigation.path.RoutedCostChecks;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class PathArtifactValidation {
    private record Direction(UUID link, UUID from, UUID to) {}
    private record Approach(UUID point, DestinationKey destination) {}

    private final PagedNavigationFile physical;
    private final PathAssetDirectory.Reader data;
    private final Runnable checkpoint;
    private final boolean routed;
    private final LinkedHashMap<NavigationPageId, NavigationPage> pages = new LinkedHashMap<>(16, .75f, true);

    PathArtifactValidation(PagedNavigationFile physical, PathAssetDirectory.Reader data, Runnable checkpoint) {
        this.physical = physical;
        this.data = data;
        this.checkpoint = checkpoint;
        this.routed = PagedNavigationFile.routedPaths(physical.identity().formatVersion());
    }

    void verify(NavigationValidationInput input) throws IOException {
        var catalogue = PathAssetCodec.decodeCatalogue(data.read(new PathAssetKey.Catalogue()), physical.sharded() != null, checkpoint);
        if (catalogue.points().size() != input.paths().points().size()) throw invalid("Unexpected authored point count");
        var sourcePoints = input.paths().points().stream().collect(Collectors.toMap(
            net.methanium.veiled.map.navigation.PathPoint::id, java.util.function.Function.identity()));
        for (var point : catalogue.points()) {
            checkpoint.run();
            var source = sourcePoints.get(point.id());
            if (source == null) throw invalid("Unexpected authored point");
            var position = new Vec3(source.x(), source.y(), source.z());
            var ref = point.binding();
            if (!position.equals(point.position())) throw invalid("Authored point position differs from its source");
            var node = geometry(ref);
            if (node.kind() != NavigationNodeKind.GROUND || !position.equals(node.position()))
                throw invalid("Authored point binding differs from its physical node");
        }

        var expected = new HashSet<Direction>();
        for (var link : input.paths().links()) {
            expected.add(new Direction(link.id(), link.fromId(), link.toId()));
            if (link.direction() == PathLink.Direction.BOTH) expected.add(new Direction(link.id(), link.toId(), link.fromId()));
        }
        for (int i = 0; i < catalogue.connections().size(); i++) {
            int owner = i;
            var route = catalogue.connections().get(i);
            if (!expected.remove(new Direction(route.linkId(), route.fromId(), route.toId())))
                throw invalid("Unexpected authored connection direction");
            var to = catalogue.point(route.toId());
            verifyPassage(catalogue.point(route.fromId()), to.position(), to.binding(), route.cost(), route.pieceCount(),
                route.chunkCount(), route.portalDigest(), index -> new PathAssetKey.ConnectionChunk(owner, index));
        }
        if (!expected.isEmpty()) throw invalid("Missing authored connection directions");

        var targets = input.destinations().stream().map(DestinationKey::of).collect(Collectors.toSet());
        var explicit = new java.util.HashMap<DestinationKey, HashSet<java.util.UUID>>();
        try {
            input.approvedApproaches().forEach((key, points) -> explicit.put(key, new HashSet<>(points)));
        } catch (IllegalArgumentException rejected) {
            throw invalid(rejected.getMessage());
        }
        if (!routed && !explicit.isEmpty() || !targets.containsAll(explicit.keySet()))
            throw invalid("Unexpected authored destination bindings");
        var seen = new HashSet<Approach>();
        for (int i = 0; i < catalogue.terminals().size(); i++) {
            int owner = i;
            var route = catalogue.terminals().get(i);
            var approved = explicit.get(route.destination());
            if (!targets.contains(route.destination())
                    || approved != null && !approved.remove(route.pointId())
                    || approved == null && !seen.add(new Approach(routed ? null : route.pointId(), route.destination())))
                throw invalid("Unexpected authored destination approach");
            verifyPassage(catalogue.point(route.pointId()), route.endpoint(), null, route.cost(),
                route.pieceCount(), route.chunkCount(), route.portalDigest(), index -> new PathAssetKey.TerminalChunk(owner, index));
        }
        if (explicit.values().stream().anyMatch(points -> !points.isEmpty()))
            throw invalid("Missing explicitly approved destination approaches");
        data.finish();
    }

    private void verifyPassage(Point from, Vec3 end, NavigationNodeRef to, double expectedCost, int pieceCount,
            int chunkCount, String expectedPortals, IntFunction<PathAssetKey> key) throws IOException {
        boolean walking = !routed && to != null;
        var start = from.position();
        var ref = from.binding();
        int remaining = pieceCount;
        var portals = new HashSet<BlockPos>();
        double cost = 0;
        double progress = 0;
        var position = start;
        for (int i = 0; i < chunkCount; i++) {
            checkpoint.run();
            var chunk = PathAssetCodec.decodeChunk(data.read(key.apply(i)), routed, physical.sharded() != null, checkpoint);
            var pieces = chunk.pieces();
            if (pieces.size() != Math.min(remaining, PathAssetCodec.PIECES_PER_CHUNK))
                throw invalid("Invalid authored passage chunk sequence");
            for (int step = 0; step < pieces.size(); step++) {
                var piece = pieces.get(step);
                if (!position.equals(piece.from()) || walking && piece.traversal() != TraversalType.WALK)
                    throw invalid("Discontinuous or invalid authored passage");
                if (routed) ref = verifyArc(ref, chunk.witnesses().get(step), piece);
                if (walking) {
                    for (var point : piece.passage()) progress = verifyCentreline(start, end, point, progress);
                }
                position = piece.to();
                cost += piece.cost();
                portals.addAll(piece.portals());
            }
            remaining -= pieces.size();
        }
        boolean matchingCost = routed ? RoutedCostChecks.matches(cost, expectedCost, pieceCount)
            : Math.abs(cost - expectedCost) <= 1e-8 * Math.max(1, expectedCost);
        if (remaining != 0 || !position.equals(end) || !matchingCost
                || routed && to != null && !ref.equals(to)
                || !PathPortalDigest.ofPositions(portals).equals(expectedPortals))
            throw invalid("Authored passage endpoint, cost or portal dependency mismatch");
    }

    private NavigationNodeRef verifyArc(NavigationNodeRef ref, PhysicalArcRef witness, CompiledPathPiece piece)
            throws IOException {
        if (!ref.equals(witness.from())) throw invalid("Authored passage leaves its physical arc chain");
        var resolved = physical.sharded() == null ? historicalArc(witness) : physical.sharded().arc(witness, checkpoint);
        var arc = resolved.geometry();
        if (!resolved.source().position().equals(piece.from()) || arc.traversal() != piece.traversal()
                || arc.cost() != piece.cost() || !arc.passage().equals(piece.passage())
                || !arc.portals().stream().distinct().sorted().toList().equals(piece.portals())
                || !geometry(arc.target()).position().equals(piece.to()))
            throw invalid("Authored passage differs from its witnessed physical arc");
        return arc.target();
    }

    private NavigationNode geometry(NavigationNodeRef ref) throws IOException {
        var sharded = physical.sharded();
        return sharded == null ? node(ref).geometry() : sharded.node(ref, checkpoint).geometry();
    }

    private ShardedNavigationFile.Arc historicalArc(PhysicalArcRef witness) throws IOException {
        var source = node(witness.from());
        if (witness.outgoingOrdinal() >= source.outgoing().size()) throw invalid("Missing witnessed physical arc");
        return new ShardedNavigationFile.Arc(source.geometry(), source.outgoing().get(Math.toIntExact(witness.outgoingOrdinal())));
    }

    private NavigationPage.Node node(NavigationNodeRef ref) throws IOException {
        if (ref.shard() != 0) throw invalid("Historical navigation does not support sharded node references");
        var page = pages.get(ref.page());
        if (page == null) {
            page = physical.page(ref.page(), checkpoint);
            if (page == null) throw invalid("Missing authored physical page");
            if (pages.size() == 16) pages.pollFirstEntry();
            pages.put(ref.page(), page);
        }
        if (ref.localId() >= page.nodes().size()) throw invalid("Missing authored physical node");
        return page.nodes().get(ref.localId());
    }

    private static double verifyCentreline(Vec3 start, Vec3 end, Vec3 point, double previous) throws IOException {
        double dx = end.x - start.x;
        double dz = end.z - start.z;
        double length = Math.hypot(dx, dz);
        double x = point.x - start.x;
        double z = point.z - start.z;
        if (length == 0) {
            if (x != 0 || z != 0) throw invalid("Walking passage leaves its authored connection");
            return 0;
        }

        double offset = Math.abs(x * dz - z * dx) / length;
        double advance = (x * dx + z * dz) / length;
        double tolerance = 1e-6;
        if (offset > tolerance || advance < previous - tolerance || advance > length + tolerance)
            throw invalid("Walking passage leaves its authored connection");
        return Math.max(previous, advance);
    }

    private static InvalidNavigationArtifactException invalid(String message) {
        return new InvalidNavigationArtifactException(message);
    }
}
