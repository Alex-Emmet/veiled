package net.methanium.veiled.infrastructure.navigation.page;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork;
import net.methanium.veiled.infrastructure.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.infrastructure.navigation.path.RoutedCostChecks;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class RoadArtifactValidation {
    private record Direction(UUID link, UUID from, UUID to) {}

    private final RoadAssetDirectory.Reader reader;
    private final ShardedNavigationFile physical;
    private final Path scratch;
    private final Runnable checkpoint;
    private final Map<UUID, PathPoint> expectedPoints = new HashMap<>();
    private final Map<UUID, CompiledPathNetwork.Point> points = new HashMap<>();
    private final Set<UUID> indexedSpatially = new HashSet<>();
    private final Set<Direction> directions = new HashSet<>();
    private final Set<DestinationKey> destinations = new HashSet<>();
    private final Set<DestinationKey> unclaimed = new HashSet<>();
    private final Set<DestinationKey> automatic = new HashSet<>();
    private final Map<DestinationKey, Set<UUID>> explicit = new HashMap<>();
    private UUID outgoingOwner;
    private NavigationPageId spatialOwner;
    private long outgoingOrdinal, spatialOrdinal;
    private boolean outgoingMore, spatialMore;
    private long expectedPayloads, payloads;

    RoadArtifactValidation(RoadAssetDirectory.Reader reader, ShardedNavigationFile physical, Path scratch, Runnable checkpoint) {
        this.reader = reader;
        this.physical = physical;
        this.scratch = scratch;
        this.checkpoint = checkpoint;
    }

    void verify(NavigationValidationInput input) throws IOException {
        for (var point : input.paths().points()) expectedPoints.put(point.id(), point);
        for (var link : input.paths().links()) {
            directions.add(new Direction(link.id(), link.fromId(), link.toId()));
            if (link.direction() == PathLink.Direction.BOTH) directions.add(new Direction(link.id(), link.toId(), link.fromId()));
        }
        for (var target : input.destinations()) destinations.add(DestinationKey.of(target));
        for (var binding : input.paths().destinationBindings()) explicit.put(binding.destination(), new HashSet<>(binding.pointIds()));
        if (!destinations.containsAll(explicit.keySet())) throw invalid("Unrecognized explicit road destination");

        try (var ids = new SortedRoadRecords(scratch, Long.BYTES, Arrays::compareUnsigned, checkpoint)) {
            reader.visit(scratch, (key, payload) -> verifyPage(key, payload, ids));
            var next = ByteBuffer.allocate(Long.BYTES);
            ids.visit(bytes -> {
                long id = next.getLong(0);
                if (ByteBuffer.wrap(bytes).getLong() != id) throw invalid("Repeated or missing road passage ID");
                next.putLong(0, Math.incrementExact(id));
            });
        }
        if (!expectedPoints.isEmpty() || indexedSpatially.size() != points.size() || !directions.isEmpty()
                || !unclaimed.isEmpty() || explicit.values().stream().anyMatch(set -> !set.isEmpty())
                || spatialMore || outgoingMore || expectedPayloads != payloads)
            throw invalid("Incomplete or unreferenced road index records");
    }

    private void verifyPage(RoadAssetKey key, byte[] payload, SortedRoadRecords ids) throws IOException {
        if (key instanceof RoadAssetKey.Geometry || key instanceof RoadAssetKey.Dependencies) {
            payloads = Math.incrementExact(payloads);
            return;
        }
        switch (RoadPageCodec.decode(key, payload, checkpoint)) {
            case RoadIndex.Point(var point) -> verifyPoint(point);
            case RoadIndex.Spatial spatial -> verifySpatial((RoadAssetKey.Spatial) key, spatial);
            case RoadIndex.Outgoing outgoing -> verifyOutgoing((RoadAssetKey.Outgoing) key, outgoing, ids);
            case RoadIndex.Destination ignored -> {
                var destination = ((RoadAssetKey.Destination) key).destination();
                if (!destinations.contains(destination)) throw invalid("Unexpected indexed road destination");
                unclaimed.add(destination);
            }
            case RoadIndex.Approach(var route) -> {
                var approved = explicit.get(route.destination());
                if (!destinations.contains(route.destination())
                        || route.cost() > NavigationValidationInput.MAX_FINAL_APPROACH_COST
                        || approved != null && !approved.remove(route.fromId())
                        || approved == null && !automatic.add(route.destination())
                        || reader.read(new RoadAssetKey.Destination(route.destination())) == null)
                    throw invalid("Unexpected road destination approach");
                unclaimed.remove(route.destination());
                verifyPassage(route, ids);
            }
            default -> throw invalid("Unexpected road index page kind");
        }
    }

    private void verifyPoint(CompiledPathNetwork.Point point) throws IOException {
        var source = expectedPoints.remove(point.id());
        var node = physical.node(point.binding(), checkpoint).geometry();
        if (source == null || !point.position().equals(new Vec3(source.x(), source.y(), source.z()))
                || !node.position().equals(point.position()) || node.kind() != NavigationNodeKind.GROUND)
            throw invalid("Road point differs from source or physical binding");
        points.put(point.id(), point);
    }

    private void verifySpatial(RoadAssetKey.Spatial key, RoadIndex.Spatial spatial) throws IOException {
        if (!key.coordinate().equals(spatialOwner)) {
            if (spatialMore) throw invalid("Missing road spatial continuation");
            spatialOwner = key.coordinate();
            spatialOrdinal = 0;
        } else if (!spatialMore) throw invalid("Unexpected road spatial continuation");
        if (key.ordinal() != spatialOrdinal++) throw invalid("Out-of-order road spatial continuation");
        for (var point : spatial.points()) {
            if (!point.equals(points.get(point.id())) || !indexedSpatially.add(point.id()))
                throw invalid("Incorrect road spatial point");
        }
        spatialMore = spatial.more();
    }

    private void verifyOutgoing(RoadAssetKey.Outgoing key, RoadIndex.Outgoing outgoing, SortedRoadRecords ids) throws IOException {
        if (!key.point().equals(outgoingOwner)) {
            if (outgoingMore) throw invalid("Missing road adjacency continuation");
            outgoingOwner = key.point();
            outgoingOrdinal = 0;
        } else if (!outgoingMore) throw invalid("Unexpected road adjacency continuation");
        if (key.ordinal() != outgoingOrdinal++) throw invalid("Out-of-order road adjacency continuation");
        for (var route : outgoing.routes()) {
            if (!directions.remove(new Direction(route.linkId(), route.fromId(), route.toId())))
                throw invalid("Unexpected directed road connection");
            verifyPassage(route, ids);
        }
        outgoingMore = outgoing.more();
    }

    private void verifyPassage(RoadIndex.Descriptor route, SortedRoadRecords ids) throws IOException {
        ids.add(ByteBuffer.allocate(Long.BYTES).putLong(route.id()).array());
        var start = points.get(route.fromId());
        var end = points.get(route.toId());
        if (start == null || !start.position().equals(route.from()) || route.destination() == null
                && (end == null || !end.position().equals(route.to())))
            throw invalid("Road passage endpoints disagree with marker bindings");
        var ref = start.binding();
        var position = route.from();
        double cost = 0;
        long remaining = route.pieces();
        try (var portals = new SortedRoadRecords(scratch, Long.BYTES, RoadArtifactValidation::comparePortalRecords, checkpoint)) {
            for (long ordinal = 0; ordinal < route.chunks(); ordinal++) {
                var chunk = PathAssetCodec.decodeChunk(required(new RoadAssetKey.Geometry(route.id(), ordinal)), true, true, checkpoint);
                if (chunk.pieces().size() != Math.min(remaining, RoadIndex.PIECES_PER_PAGE))
                    throw invalid("Wrong road geometry continuation extent");
                for (int i = 0; i < chunk.pieces().size(); i++) {
                    var piece = chunk.pieces().get(i);
                    var witness = chunk.witnesses().get(i);
                    if (!ref.equals(witness.from())) throw invalid("Road route leaves witnessed physical chain");
                    var resolved = physical.arc(witness, checkpoint);
                    var arc = resolved.geometry();
                    if (!position.equals(piece.from()) || !resolved.source().position().equals(piece.from())
                            || arc.traversal() != piece.traversal() || arc.cost() != piece.cost()
                            || !arc.passage().equals(piece.passage())
                            || !arc.portals().stream().distinct().sorted().toList().equals(piece.portals()))
                        throw invalid("Road geometry differs from witnessed physical arc");
                    for (var portal : piece.portals()) portals.add(ByteBuffer.allocate(Long.BYTES).putLong(portal.asLong()).array());

                    ref = arc.target();
                    position = piece.to();
                    cost += piece.cost();
                }
                remaining -= chunk.pieces().size();
            }
            var dependencies = new DependencyCheck(route);
            portals.visitUnique(dependencies::accept);
            dependencies.finish();
        }
        if (remaining != 0 || !position.equals(route.to()) || (end != null && !ref.equals(end.binding()))
                || !RoutedCostChecks.matches(cost, route.cost(), route.pieces()))
            throw invalid("Road passage disagrees with descriptor");
    }

    private final class DependencyCheck {
        private final RoadIndex.Descriptor route;
        private final java.security.MessageDigest digest = PackageHashes.sha256Digest();
        private RoadIndex.Dependencies page;
        private long count, ordinal;
        private int offset;

        DependencyCheck(RoadIndex.Descriptor route) { this.route = route; }

        void accept(byte[] bytes) throws IOException {
            var position = BlockPos.of(ByteBuffer.wrap(bytes).getLong());
            if (count == route.dependencies()) throw invalid("Road is missing witnessed portal dependencies");
            if (offset == 0) {
                var key = new RoadAssetKey.Dependencies(route.id(), ordinal++);
                page = (RoadIndex.Dependencies) RoadPageCodec.decode(key, required(key), checkpoint);
                long left = route.dependencies() - count;
                if (page.positions().size() != Math.min(left, RoadIndex.PORTALS_PER_PAGE)
                        || page.more() != (left > RoadIndex.PORTALS_PER_PAGE))
                    throw invalid("Wrong road dependency continuation extent");
            }
            if (!position.equals(page.positions().get(offset++))) throw invalid("Road dependency differs from physical witness");
            if (offset == page.positions().size()) offset = 0;
            count++;
            digest.update(bytes);
        }

        void finish() throws IOException {
            if (count != route.dependencies() || !java.util.HexFormat.of().formatHex(digest.digest()).equals(route.portalDigest()))
                throw invalid("Incorrect road dependency count or digest");
        }
    }

    private byte[] required(RoadAssetKey key) throws IOException {
        var bytes = reader.read(key);
        if (bytes == null) throw invalid("Missing road passage payload");
        expectedPayloads = Math.incrementExact(expectedPayloads);
        return bytes;
    }

    static int comparePortalRecords(byte[] first, byte[] second) {
        return BlockPos.of(ByteBuffer.wrap(first).getLong()).compareTo(BlockPos.of(ByteBuffer.wrap(second).getLong()));
    }

    private static InvalidNavigationArtifactException invalid(String message) { return new InvalidNavigationArtifactException(message); }
}
