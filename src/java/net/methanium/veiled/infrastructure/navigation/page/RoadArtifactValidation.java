package net.methanium.veiled.infrastructure.navigation.page;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork;
import net.methanium.veiled.infrastructure.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.infrastructure.navigation.path.RoutedCostChecks;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex;
import net.methanium.veiled.map.persistence.PathSourceRepository.Allowance;
import net.methanium.veiled.map.persistence.PathSourceRepository.Configuration;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.methanium.veiled.map.persistence.PathSourceScan;
import org.h2.mvstore.MVMap;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class RoadArtifactValidation {
    private static final byte[] PRESENT = new byte[0];
    private static final Allowance PAGE = new Allowance(64, 64 * 1024, 128);

    @FunctionalInterface
    private interface Expectations {
        void read() throws IOException;
    }

    private final RoadAssetDirectory.Reader reader;
    private final ShardedNavigationFile physical;
    private final Path scratch;
    private final Runnable checkpoint;
    private final int format;
    private final boolean stableDestinations;
    private final RoadDestinationHints destinationHints;
    private NavigationScratchIndex index;
    private MVMap<String, byte[]> expectedPoints;
    private MVMap<String, byte[]> indexedSpatially;
    private MVMap<String, byte[]> directions;
    private MVMap<String, byte[]> destinations;
    private MVMap<String, byte[]> unclaimed;
    private MVMap<String, byte[]> automatic;
    private MVMap<String, byte[]> explicit;
    private MVMap<String, byte[]> approvals;
    private long pointCount;
    private UUID outgoingOwner;
    private NavigationPageId spatialOwner;
    private long outgoingOrdinal, spatialOrdinal;
    private boolean outgoingMore, spatialMore;
    private long expectedPayloads, payloads, interiorPages;
    private int hintedDestinations;

    RoadArtifactValidation(RoadAssetDirectory.Reader reader, ShardedNavigationFile physical, Path scratch,
            int format, Runnable checkpoint) {
        this.reader = reader;
        this.physical = physical;
        this.scratch = scratch;
        this.format = format;
        stableDestinations = PagedNavigationFile.stableDestinations(format);
        destinationHints = format >= PagedNavigationFile.DESTINATION_HINTS_FORMAT ? new RoadDestinationHints() : null;
        this.checkpoint = checkpoint;
    }

    void verify(NavigationValidationInput input) throws IOException {
        if (stableDestinations) throw invalid("Stable road destinations require their pinned source");
        verify(() -> {
            for (var point : input.paths().points()) expect(point);
            for (var link : input.paths().links()) expect(link);
            for (var target : input.destinations()) add(destinations, DestinationKey.of(target).digest());
            try {
                for (var entry : input.approvedApproaches().entrySet()) {
                    String key = entry.getKey().digest();
                    if (!destinations.containsKey(key)) throw invalid("Unrecognized explicit road destination");
                    add(explicit, key);
                    for (var point : entry.getValue()) add(approvals, approvalKey(entry.getKey(), point));
                }
            } catch (IllegalArgumentException rejected) {
                throw invalid(rejected.getMessage());
            }
        });
    }

    void verify(View source) throws IOException {
        verify(() -> {
            visit(source, source::points, this::expect);
            visit(source, source::links, this::expect);
            visit(source, source::destinations, destination -> {
                var target = stableDestinations
                    ? DestinationKey.authored(new PositionRegion(destination.target().target(), destination.id()))
                    : DestinationKey.of(destination.target());
                String key = target.digest();
                boolean unique = add(destinations, key);
                if (!unique && explicit.containsKey(key)) throw invalid("Ambiguous explicit road target");
                if (source.policy(destination.id()).map(policy -> policy.configuration() == Configuration.EXPLICIT).orElse(false)) {
                    if (!unique || !add(explicit, key)) throw invalid("Ambiguous explicit road target");
                    var scan = new PathSourceScan<>(source.revision(),
                        (after, allowance) -> source.approaches(destination.id(), after, allowance), PAGE);
                    boolean found = false;
                    while (!scan.exhausted()) {
                        checkpoint.run();
                        for (var approval : scan.nextPage()) {
                            if (!add(approvals, approvalKey(target, approval.pointId()))) {
                                throw invalid("Repeated explicit road approval");
                            }
                            found = true;
                        }
                    }
                    if (!found) throw invalid("Missing explicit road approvals");
                }
            });
        });
    }

    private <T> void visit(View source, PathSourceScan.Read<T> read, PathSourceScan.Row<T> expect) throws IOException {
        new PathSourceScan<>(source.revision(), read, PAGE).visitRows(checkpoint, expect);
    }

    private void expect(PathPoint point) throws IOException {
        var position = ByteBuffer.allocate(3 * Double.BYTES).putDouble(point.x()).putDouble(point.y()).putDouble(point.z());
        if (expectedPoints.putIfAbsent(NavigationScratchIndex.key(point.id()), position.array()) != null) {
            throw invalid("Repeated source road point");
        }
        index.changed();
    }

    private void expect(PathLink link) throws IOException {
        if (!add(directions, directionKey(link.id(), link.fromId(), link.toId()))
                || link.direction() == PathLink.Direction.BOTH
                    && !add(directions, directionKey(link.id(), link.toId(), link.fromId()))) {
            throw invalid("Repeated source road connection");
        }
    }

    private boolean add(MVMap<String, byte[]> map, String key) {
        if (map.putIfAbsent(key, PRESENT) != null) return false;
        index.changed();
        return true;
    }

    private byte[] remove(MVMap<String, byte[]> map, String key) {
        var result = map.remove(key);
        if (result != null) index.changed();
        return result;
    }

    private static String directionKey(UUID link, UUID from, UUID to) {
        return NavigationScratchIndex.key(link) + NavigationScratchIndex.key(from) + NavigationScratchIndex.key(to);
    }

    private boolean hasDestinationMarker(RoadIndex.Descriptor route) throws IOException {
        var marker = new RoadIndex.Destination(stableDestinations ? route.target() : null);
        return Arrays.equals(destinations.get(route.destination().digest()), RoadPageCodec.encode(marker));
    }

    private static String approvalKey(DestinationKey destination, UUID point) {
        return destination.digest() + NavigationScratchIndex.key(point);
    }

    private void verify(Expectations expectations) throws IOException {
        try (var scratchIndex = new NavigationScratchIndex(scratch)) {
            index = scratchIndex;
            expectedPoints = index.map("expected-points");
            indexedSpatially = index.map("spatial-points");
            directions = index.map("expected-directions");
            destinations = index.map("expected-destinations");
            unclaimed = index.map("unclaimed-markers");
            automatic = index.map("automatic-targets");
            explicit = index.map("explicit-targets");
            approvals = index.map("expected-approvals");
            expectations.read();
            verifyRecords();
        }
    }

    private void verifyRecords() throws IOException {
        try (var ids = new SortedRoadRecords(scratch, Long.BYTES, Arrays::compareUnsigned, checkpoint);
                var entries = new RoadEntryPages(scratch, checkpoint)) {
            reader.visit(scratch, (key, payload) -> verifyPage(key, payload, ids, entries));
            entries.visit((key, page) -> {
                if (!page.equals(RoadPageCodec.decode(key, reader.read(key), checkpoint)))
                    throw invalid("Road entry index differs from physical witnesses");
                interiorPages--;
            });
            var next = ByteBuffer.allocate(Long.BYTES);
            ids.visit(bytes -> {
                long id = next.getLong(0);
                if (ByteBuffer.wrap(bytes).getLong() != id) throw invalid("Repeated or missing road passage ID");
                next.putLong(0, Math.incrementExact(id));
            });
        }
        if (!expectedPoints.isEmpty() || indexedSpatially.sizeAsLong() != pointCount || !directions.isEmpty()
                || !unclaimed.isEmpty() || !approvals.isEmpty()
                || spatialMore || outgoingMore || expectedPayloads != payloads || interiorPages != 0)
            throw invalid("Incomplete or unreferenced road index records");

        if (destinationHints != null) {
            for (var destination : destinationHints.destinations()) {
                var key = new RoadAssetKey.Destination(destination);
                var expected = destinationHints.forDestination(destination, checkpoint);
                if (!(RoadPageCodec.decode(key, reader.read(key), format, checkpoint) instanceof RoadIndex.Destination marker)
                        || !expected.equals(marker.hints())) {
                    throw invalid("Road destination hints differ from directed passages");
                }
                if (!expected.isEmpty()) hintedDestinations--;
            }
            if (hintedDestinations != 0) throw invalid("Unexpected road destination hints");
        }
    }

    private void verifyPage(RoadAssetKey key, byte[] payload, SortedRoadRecords ids, RoadEntryPages entries)
            throws IOException {
        if (key instanceof RoadAssetKey.Geometry || key instanceof RoadAssetKey.Dependencies) {
            payloads = Math.incrementExact(payloads);
            return;
        }
        if (key instanceof RoadAssetKey.Interior) {
            interiorPages = Math.incrementExact(interiorPages);
            return;
        }
        var decoded = RoadPageCodec.decodeBundle(key, payload, format, checkpoint);
        switch (decoded.page()) {
            case RoadIndex.Point(var point) -> verifyPoint(point);
            case RoadIndex.Spatial spatial -> verifySpatial((RoadAssetKey.Spatial) key, spatial);
            case RoadIndex.Outgoing outgoing -> verifyOutgoing((RoadAssetKey.Outgoing) key, outgoing, ids, entries, decoded.assets());
            case RoadIndex.Destination marker -> {
                var destination = ((RoadAssetKey.Destination) key).destination();
                if (!destinations.containsKey(destination.digest())) throw invalid("Unexpected indexed road destination");
                if (!marker.hints().isEmpty()) hintedDestinations = Math.incrementExact(hintedDestinations);
                destinations.put(destination.digest(), RoadPageCodec.encode(new RoadIndex.Destination(marker.target())));
                index.changed();
                add(unclaimed, destination.digest());
            }
            case RoadIndex.Approach(var route) -> {
                String destination = route.destination().digest();
                boolean approved = explicit.containsKey(destination);
                if (!destinations.containsKey(destination)
                        || route.cost() > NavigationValidationInput.MAX_FINAL_APPROACH_COST
                        || approved && remove(approvals, approvalKey(route.destination(), route.fromId())) == null
                        || !approved && !add(automatic, destination)
                        || !hasDestinationMarker(route))
                    throw invalid("Unexpected road destination approach");
                remove(unclaimed, destination);
                verifyPassage(route, ids, null, 0, 0, decoded.assets());
                if (destinationHints != null) destinationHints.approach(route);
            }
            default -> throw invalid("Unexpected road index page kind");
        }
    }

    private void verifyPoint(CompiledPathNetwork.Point point) throws IOException {
        var source = remove(expectedPoints, NavigationScratchIndex.key(point.id()));
        var node = physical.node(point.binding(), checkpoint).geometry();
        var position = source == null ? null : ByteBuffer.wrap(source);
        if (position == null || !point.position().equals(new Vec3(position.getDouble(), position.getDouble(), position.getDouble()))
                || !node.position().equals(point.position()) || node.kind() != NavigationNodeKind.GROUND)
            throw invalid("Road point differs from source or physical binding");
        pointCount = Math.incrementExact(pointCount);
        if (destinationHints != null) destinationHints.point();
    }

    private void verifySpatial(RoadAssetKey.Spatial key, RoadIndex.Spatial spatial) throws IOException {
        if (!key.coordinate().equals(spatialOwner)) {
            if (spatialMore) throw invalid("Missing road spatial continuation");
            spatialOwner = key.coordinate();
            spatialOrdinal = 0;
        } else if (!spatialMore) throw invalid("Unexpected road spatial continuation");
        if (key.ordinal() != spatialOrdinal++) throw invalid("Out-of-order road spatial continuation");
        for (var point : spatial.points()) {
            if (!point.equals(point(point.id())) || !add(indexedSpatially, NavigationScratchIndex.key(point.id())))
                throw invalid("Incorrect road spatial point");
        }
        spatialMore = spatial.more();
    }

    private void verifyOutgoing(RoadAssetKey.Outgoing key, RoadIndex.Outgoing outgoing, SortedRoadRecords ids,
            RoadEntryPages entries, Map<RoadAssetKey, byte[]> bundled) throws IOException {
        if (!key.point().equals(outgoingOwner)) {
            if (outgoingMore) throw invalid("Missing road adjacency continuation");
            outgoingOwner = key.point();
            outgoingOrdinal = 0;
        } else if (!outgoingMore) throw invalid("Unexpected road adjacency continuation");
        if (key.ordinal() != outgoingOrdinal++) throw invalid("Out-of-order road adjacency continuation");
        for (int offset = 0; offset < outgoing.routes().size(); offset++) {
            var route = outgoing.routes().get(offset);
            if (remove(directions, directionKey(route.linkId(), route.fromId(), route.toId())) == null)
                throw invalid("Unexpected directed road connection");
            verifyPassage(route, ids, entries, key.ordinal(), offset, bundled);
            if (destinationHints != null) destinationHints.road(route, key.ordinal());
        }
        outgoingMore = outgoing.more();
    }

    private CompiledPathNetwork.Point point(UUID id) throws IOException {
        var key = new RoadAssetKey.Point(id);
        return RoadPageCodec.decode(key, reader.read(key), checkpoint) instanceof RoadIndex.Point(var point) ? point : null;
    }

    private void verifyPassage(RoadIndex.Descriptor route, SortedRoadRecords ids, RoadEntryPages entries,
            long outgoingPage, int outgoingOffset, Map<RoadAssetKey, byte[]> bundled) throws IOException {
        ids.add(ByteBuffer.allocate(Long.BYTES).putLong(route.id()).array());
        var start = point(route.fromId());
        var end = route.toId() == null ? null : point(route.toId());
        if (start == null || !start.position().equals(route.from()) || route.destination() == null
                && (end == null || !end.position().equals(route.to())))
            throw invalid("Road passage endpoints disagree with marker bindings");
        var ref = start.binding();
        var position = route.from();
        double cost = 0;
        long remaining = route.pieces();
        try (var portals = new SortedRoadRecords(scratch, Long.BYTES, RoadArtifactValidation::comparePortalRecords, checkpoint)) {
            for (long ordinal = 0; ordinal < route.chunks(); ordinal++) {
                var key = new RoadAssetKey.Geometry(route.id(), ordinal);
                var chunk = PathAssetCodec.decodeChunk(required(key, bundled), true, true, checkpoint);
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
                    long firstPiece = ordinal * RoadIndex.PIECES_PER_PAGE + i;
                    if (entries != null && firstPiece > 0) {
                        entries.add(new RoadIndex.Entry(ref, position, route.fromId(), outgoingPage, outgoingOffset, firstPiece));
                    }
                    for (var portal : piece.portals()) portals.add(ByteBuffer.allocate(Long.BYTES).putLong(portal.asLong()).array());

                    ref = arc.target();
                    position = piece.to();
                    cost += piece.cost();
                }
                remaining -= chunk.pieces().size();
            }
            var dependencies = new DependencyCheck(route, bundled);
            portals.visitUnique(dependencies::accept);
            dependencies.finish();
        }
        if (remaining != 0 || !position.equals(route.to()) || (end != null && !ref.equals(end.binding()))
                || !RoutedCostChecks.matches(cost, route.cost(), route.pieces()))
            throw invalid("Road passage disagrees with descriptor");
        if (route.destination() != null && physical.node(ref, checkpoint).geometry().kind() != NavigationNodeKind.GROUND)
            throw invalid("Road approach ends without a ground witness");
    }

    private final class DependencyCheck {
        private final RoadIndex.Descriptor route;
        private final Map<RoadAssetKey, byte[]> bundled;
        private final java.security.MessageDigest digest = PackageHashes.sha256Digest();
        private RoadIndex.Dependencies page;
        private long count, ordinal;
        private int offset;

        DependencyCheck(RoadIndex.Descriptor route, Map<RoadAssetKey, byte[]> bundled) {
            this.route = route;
            this.bundled = bundled;
        }

        void accept(byte[] bytes) throws IOException {
            var position = BlockPos.of(ByteBuffer.wrap(bytes).getLong());
            if (count == route.dependencies()) throw invalid("Road is missing witnessed portal dependencies");
            if (offset == 0) {
                var key = new RoadAssetKey.Dependencies(route.id(), ordinal++);
                page = (RoadIndex.Dependencies) RoadPageCodec.decode(key, required(key, bundled), checkpoint);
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

    private byte[] required(RoadAssetKey key, Map<RoadAssetKey, byte[]> bundled) throws IOException {
        var bytes = reader.read(key);
        if (bytes == null) throw invalid("Missing road passage payload");
        var copy = bundled.get(key);
        if (copy != null && !Arrays.equals(copy, bytes)) throw invalid("Bundled road asset differs from its indexed payload");
        expectedPayloads = Math.incrementExact(expectedPayloads);
        return bytes;
    }

    static int comparePortalRecords(byte[] first, byte[] second) {
        return BlockPos.of(ByteBuffer.wrap(first).getLong()).compareTo(BlockPos.of(ByteBuffer.wrap(second).getLong()));
    }

    private static InvalidNavigationArtifactException invalid(String message) { return new InvalidNavigationArtifactException(message); }
}
