package net.methanium.veiled.infrastructure.navigation.page;

import java.io.IOException;
import java.util.HashSet;
import java.util.UUID;
import java.util.function.IntFunction;
import java.util.stream.Collectors;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.PathPortalDigest;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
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

    PathArtifactValidation(PagedNavigationFile physical, PathAssetDirectory.Reader data, Runnable checkpoint) {
        this.physical = physical;
        this.data = data;
        this.checkpoint = checkpoint;
    }

    void verify(NavigationValidationInput input) throws IOException {
        var catalogue = PathAssetCodec.decodeCatalogue(data.read(new PathAssetKey.Catalogue()), checkpoint);
        if (catalogue.points().size() != input.paths().points().size()) throw invalid("Unexpected authored point count");
        var sourcePoints = input.paths().points().stream().collect(Collectors.toMap(
            net.methanium.veiled.map.navigation.PathPoint::id, java.util.function.Function.identity()));
        for (var point : catalogue.points()) {
            checkpoint.run();
            var source = sourcePoints.get(point.id());
            if (source == null) throw invalid("Unexpected authored point");
            var position = new Vec3(source.x(), source.y(), source.z());
            var ref = point.binding();
            var page = physical.page(ref.page(), checkpoint);
            if (!position.equals(point.position()) || page == null || ref.localId() >= page.nodes().size())
                throw invalid("Missing authored point binding");
            var node = page.nodes().get(ref.localId()).geometry();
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
            verifyPassage(catalogue.point(route.fromId()).position(), catalogue.point(route.toId()).position(),
                route.cost(), route.pieceCount(), route.chunkCount(), route.portalDigest(), true, index -> new PathAssetKey.ConnectionChunk(owner, index));
        }
        if (!expected.isEmpty()) throw invalid("Missing authored connection directions");

        var targets = input.destinations().stream().map(DestinationKey::of).collect(Collectors.toSet());
        var seen = new HashSet<Approach>();
        for (int i = 0; i < catalogue.terminals().size(); i++) {
            int owner = i;
            var route = catalogue.terminals().get(i);
            if (!targets.contains(route.destination()) || !seen.add(new Approach(route.pointId(), route.destination())))
                throw invalid("Unexpected authored destination approach");
            verifyPassage(catalogue.point(route.pointId()).position(), route.endpoint(),
                route.cost(), route.pieceCount(), route.chunkCount(), route.portalDigest(), false, index -> new PathAssetKey.TerminalChunk(owner, index));
        }
        data.finish();
    }

    private void verifyPassage(Vec3 start, Vec3 end, double expectedCost, int pieceCount, int chunkCount,
            String expectedPortals, boolean walking, IntFunction<PathAssetKey> key) throws IOException {
        int remaining = pieceCount;
        var portals = new HashSet<BlockPos>();
        double cost = 0;
        double progress = 0;
        var position = start;
        for (int i = 0; i < chunkCount; i++) {
            checkpoint.run();
            var pieces = PathAssetCodec.decodeChunk(data.read(key.apply(i)), checkpoint);
            if (pieces.size() != Math.min(remaining, PathAssetCodec.PIECES_PER_CHUNK))
                throw invalid("Invalid authored passage chunk sequence");
            for (var piece : pieces) {
                if (!position.equals(piece.from()) || walking && piece.traversal() != TraversalType.WALK)
                    throw invalid("Discontinuous or invalid authored passage");
                if (walking) {
                    for (var point : piece.passage()) progress = verifyCentreline(start, end, point, progress);
                }
                position = piece.to();
                cost += piece.cost();
                portals.addAll(piece.portals());
            }
            remaining -= pieces.size();
        }
        if (remaining != 0 || !position.equals(end) || Math.abs(cost - expectedCost) > 1e-8 * Math.max(1, expectedCost)
                || !PathPortalDigest.ofPositions(portals).equals(expectedPortals))
            throw invalid("Authored passage endpoint, cost or portal dependency mismatch");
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
