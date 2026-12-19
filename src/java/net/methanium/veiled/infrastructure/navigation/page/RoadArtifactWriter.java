package net.methanium.veiled.infrastructure.navigation.page;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.navigation.compilation.AuthoredCorridorInputs;
import net.methanium.veiled.infrastructure.navigation.compilation.CorridorProofValidation;
import net.methanium.veiled.infrastructure.navigation.compilation.PathNetworkCompiler;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKeyCodec;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex;
import net.methanium.veiled.infrastructure.navigation.storage.PinnedNavigationIdentity;
import net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.h2.mvstore.MVMap;

final class RoadArtifactWriter implements PathNetworkCompiler.Output, AutoCloseable {
    private final FileChannel file;
    private final RoadAssetDirectory.Writer directory;
    private final RoadEntryPages entries;
    private final RoadEntryOriginPages entryOrigins;
    private final Path scratch;
    private final Runnable checkpoint;
    private static final int SPATIAL_BYTES = 60;
    private static final int OUTGOING_BYTES = 169;
    private final SortedRoadRecords spatial;
    private final SortedRoadRecords outgoing;
    private final NavigationScratchIndex routeCounts;
    private final MVMap<String, byte[]> counts;
    private final MVMap<String, byte[]> destinationMarkers;
    private final MVMap<String, byte[]> bundleReferences;
    private final RoadDestinationHints destinationHints;
    private final RoadPolicyCompiler destinationPolicies;
    private long passage;
    private final boolean stableDestinations;
    private final boolean corridorProofs;
    private final boolean corridorEnvelopes;
    private final NavigationMovementProfile movement;
    private final View gateSource;
    private final ShardedNavigationFile physical;
    private DestinationKey lastDestination;

    static List<ValidationIssue> seal(Path artifact, String physicalIdentity, long revision, String pathDigest,
            String compilationFingerprint, int format, PagedNavigationFile.PathProducer producer, Runnable checkpoint) throws IOException {
        return seal(artifact, physicalIdentity, revision, pathDigest, compilationFingerprint, format, null, producer, checkpoint);
    }

    private static List<ValidationIssue> seal(Path artifact, String physicalIdentity, long revision, String pathDigest,
            String compilationFingerprint, int format, View gateSource, PagedNavigationFile.PathProducer producer, Runnable checkpoint)
            throws IOException {
        if (revision < 0 || !PagedNavigationFile.shardedPaths(format)) throw new IllegalArgumentException("Invalid navigation revision or format");
        try (var physical = PagedNavigationFile.corridorEnvelopes(format) && gateSource != null
                ? ShardedNavigationFile.open(artifact, physicalIdentity, checkpoint) : null;
                var file = FileChannel.open(artifact, StandardOpenOption.READ, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
            ShardedNavigationFile.verifyStaged(file, physicalIdentity, checkpoint);
            var hierarchy = PagedNavigationFile.routingHierarchyFormat(format)
                ? ShardedNavigationFile.routingHierarchy(file, format, checkpoint) : null;
            file.position(file.size());
            var context = ByteBuffer.allocate(PagedNavigationFile.contextBytes(format)).putLong(revision)
                .put(HexFormat.of().parseHex(compilationFingerprint));
            if (hierarchy != null) context.put(hierarchy.encode());
            PagedNavigationFile.writeFully(file, context.flip());
            List<ValidationIssue> issues;
            try (var writer = new RoadArtifactWriter(file, artifact.toAbsolutePath().getParent(), format, gateSource, physical, checkpoint)) {
                issues = producer.compile(writer);
                writer.finish(pathDigest);
            }
            checkpoint.run();
            file.position(0);
            var version = ByteBuffer.allocate(Integer.BYTES * 2).putInt(PagedNavigationFile.MAGIC).putInt(format);
            PagedNavigationFile.writeFully(file, version.flip());
            file.force(true);
            return issues;
        }
    }

    static List<ValidationIssue> sealCorridorProofs(Path artifact, String physicalIdentity,
            MapDefinition definition, View source, int format, PagedNavigationFile.PathProducer producer, Runnable checkpoint)
            throws IOException {
        if (!MapCompatibility.authoredProofFormat(format) || source.routingPolicy().permitsPhysicalFallback())
            throw new InvalidNavigationArtifactException("Corridor proof format requires authored-required source");
        var identity = PinnedNavigationIdentity.capture(
            source, definition, format, checkpoint);
        var scratch = artifact.toAbsolutePath().getParent();
        try (var staging = FileChannel.open(artifact, StandardOpenOption.READ, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
            ShardedNavigationFile.verifyStaged(staging, physicalIdentity, checkpoint);
            long length = staging.size();
            var stagedMagic = PagedNavigationFile.readFully(staging, 0, Long.BYTES, checkpoint);
            try {
                var issues = seal(artifact, physicalIdentity, definition.artifactRevision(), identity.pathDigest(),
                    identity.compilationFingerprint(), format, PagedNavigationFile.nodeGateProofs(format) ? source : null,
                    producer, checkpoint);
                try (var sealed = PagedNavigationFile.open(artifact, checkpoint)) {
                    sealed.validate(source, scratch, checkpoint);
                    sealed.validatePaths(source, identity.pathDigest(), identity.compilationFingerprint(), scratch, checkpoint);
                }
                return issues;
            } catch (IOException | RuntimeException | Error failure) {
                ResourceCleanup.closeAfterFailure(() -> {
                    staging.position(0);
                    PagedNavigationFile.writeFully(staging, ByteBuffer.wrap(stagedMagic));
                    staging.truncate(length).force(true);
                }, failure);
                throw failure;
            }
        }
    }

    private RoadArtifactWriter(FileChannel file, Path scratch, int format, View gateSource, ShardedNavigationFile physical,
            Runnable checkpoint) throws IOException {
        this.file = file;
        stableDestinations = PagedNavigationFile.stableDestinations(format);
        corridorProofs = MapCompatibility.authoredProofFormat(format);
        corridorEnvelopes = PagedNavigationFile.corridorEnvelopes(format);
        movement = PagedNavigationFile.movement(format);
        this.gateSource = gateSource;
        this.physical = physical;
        boolean indexedPolicies = PagedNavigationFile.indexedDestinationPolicies(format);
        destinationHints = !indexedPolicies && format >= PagedNavigationFile.DESTINATION_HINTS_FORMAT
            ? new RoadDestinationHints(corridorEnvelopes) : null;
        directory = new RoadAssetDirectory.Writer(file, scratch, checkpoint);
        var cleanup = new ArrayList<AutoCloseable>();
        cleanup.add(directory);
        try {
            entries = new RoadEntryPages(scratch, indexedPolicies, checkpoint);
            cleanup.add(entries);
            entryOrigins = physical == null ? null : new RoadEntryOriginPages(scratch, checkpoint);
            if (entryOrigins != null) cleanup.add(entryOrigins);
            spatial = new SortedRoadRecords(scratch, SPATIAL_BYTES, RoadArtifactWriter::compareSpatial, checkpoint);
            cleanup.add(spatial);
            outgoing = new SortedRoadRecords(scratch, OUTGOING_BYTES, RoadArtifactWriter::compareOutgoing, checkpoint);
            cleanup.add(outgoing);
            routeCounts = new NavigationScratchIndex(scratch);
            cleanup.add(routeCounts);
            counts = routeCounts.map("counts");
            destinationPolicies = indexedPolicies ? new RoadPolicyCompiler(routeCounts, checkpoint) : null;
            destinationMarkers = destinationHints == null && destinationPolicies == null ? null : routeCounts.map("destination-markers");
            bundleReferences = format < PagedNavigationFile.CROSSING_HIERARCHY_FORMAT ? null : routeCounts.map("bundle-references");
        } catch (IOException | RuntimeException | Error failure) {
            for (var resource : cleanup.reversed()) {
                ResourceCleanup.closeAfterFailure(resource, failure);
            }
            throw failure;
        }
        this.scratch = scratch;
        this.checkpoint = checkpoint;
    }

    @Override public void points(List<CompiledPathNetwork.Point> points) throws IOException {
        for (var point : points) {
            checkpoint.run();
            var bytes = new ByteArrayOutputStream(SPATIAL_BYTES);
            RoadPageCodec.writePoint(new DataOutputStream(bytes), point);
            var record = bytes.toByteArray();
            if (gateSource == null) directory.add(new RoadAssetKey.Point(point.id()), record);
            else {
                var gate = AuthoredCorridorInputs.gate(gateSource, point.id());
                if (gate == null) throw new InvalidNavigationArtifactException("Missing pinned road node gate");
                add(new RoadAssetKey.Point(point.id()),
                    new RoadIndex.Point(point, new RoadIndex.NodeGate(gate.id(), gate.horizontal(), gate.vertical())));
            }
            spatial.add(record);
            if (destinationHints != null) destinationHints.point();
        }
    }

    private static int compareSpatial(byte[] first, byte[] second) {
        var a = ByteBuffer.wrap(first);
        var b = ByteBuffer.wrap(second);
        int order = Long.compare(a.getLong(40), b.getLong(40));
        return order == 0 ? compareId(a, b, 0) : order;
    }

    private static int compareOutgoing(byte[] first, byte[] second) {
        var a = ByteBuffer.wrap(first);
        var b = ByteBuffer.wrap(second);
        int order = compareId(a, b, Long.BYTES);
        return order == 0 ? Long.compare(a.getLong(0), b.getLong(0)) : order;
    }

    private static int compareId(ByteBuffer a, ByteBuffer b, int offset) {
        int order = Long.compare(a.getLong(offset), b.getLong(offset));
        return order == 0 ? Long.compare(a.getLong(offset + Long.BYTES), b.getLong(offset + Long.BYTES)) : order;
    }

    @Override public void connection(CompiledPathNetwork.Connection route) throws IOException {
        throw new IOException("Sharded road connection requires physical witnesses");
    }

    @Override public void terminal(CompiledPathNetwork.Terminal route) throws IOException {
        throw new IOException("Sharded road approach requires physical witnesses");
    }

    @Override public void routedConnection(UUID link, CompiledPathNetwork.Point from, CompiledPathNetwork.Point to,
            PathNetworkCompiler.RouteSteps steps) throws IOException {
        var key = NavigationScratchIndex.key(from.id());
        var previous = counts.get(key);
        long index = previous == null ? 0 : ByteBuffer.wrap(previous).getLong();
        var descriptor = writePassage(link, from, to, null, null, index, steps);
        if (!to.position().equals(descriptor.to())) throw new IOException("Wrong road connection endpoint");
        var bytes = new ByteArrayOutputStream(OUTGOING_BYTES);
        RoadPageCodec.writeDescriptor(new DataOutputStream(bytes), descriptor);
        outgoing.add(bytes.toByteArray());
        if (destinationHints != null) destinationHints.road(descriptor, index / RoadIndex.RECORDS_PER_PAGE);
        if (destinationPolicies != null) destinationPolicies.road(descriptor, index / RoadIndex.RECORDS_PER_PAGE);
        counts.put(key, ByteBuffer.allocate(Long.BYTES).putLong(Math.incrementExact(index)).array());
        if (passage % 256 == 0) routeCounts.flush();
    }

    @Override public void routedTerminal(CompiledPathNetwork.Point point, DestinationKey destination, PositionRegion target,
            PathNetworkCompiler.RouteSteps steps) throws IOException {
        if (stableDestinations && target.objectId() == null) throw new IOException("Road destination has no object identity");
        var storedTarget = stableDestinations ? target : new PositionRegion(target.target());
        var descriptor = writePassage(null, point, null, destination, storedTarget, -1, steps);
        if (!destination.equals(lastDestination)) {
            var marker = new RoadIndex.Destination(stableDestinations ? storedTarget : null);
            if (destinationMarkers == null) {
                add(new RoadAssetKey.Destination(destination), marker);
            } else {
                if (destinationMarkers.putIfAbsent(destination.digest(), RoadPageCodec.encode(marker)) != null)
                    throw new IOException("Repeated destination marker");
                routeCounts.changed();
            }
            lastDestination = destination;
        }
        if (destinationHints != null) destinationHints.approach(descriptor);
        if (destinationPolicies != null) destinationPolicies.approach(descriptor);
        addBundled(new RoadAssetKey.Approach(point.id(), destination), new RoadIndex.Approach(descriptor), List.of(descriptor));
    }

    private RoadIndex.Descriptor writePassage(UUID link, CompiledPathNetwork.Point from, CompiledPathNetwork.Point to,
            DestinationKey destination, PositionRegion target, long outgoingIndex, PathNetworkCompiler.RouteSteps steps) throws IOException {
        long id = passage;
        passage = Math.incrementExact(passage);
        try (var portals = new SortedRoadRecords(scratch, RoadArtifactValidation.portalRecordBytes(corridorEnvelopes),
                    RoadArtifactValidation::comparePortalRecords, checkpoint);
                var costs = corridorEnvelopes ? new SortedRoadRecords(scratch, 2 * Long.BYTES,
                    (first, second) -> Long.compare(ByteBuffer.wrap(second).getLong(), ByteBuffer.wrap(first).getLong()), checkpoint) : null) {
            var route = new Route(id, from.position(), portals, costs);
            PathNetworkCompiler.ProvenRouteSink sink = (witness, piece, proof) -> {
                if (corridorEnvelopes && route.count == 0 && proof != null) {
                    route.envelope = link == null
                        ? CorridorProofValidation.approachEnvelope(gateSource, proof.corridor(), target.objectId(), from, movement)
                        : CorridorProofValidation.connection(gateSource, link, proof.direction(), from, to, movement).envelope();
                }
                if (outgoingIndex >= 0 && route.count > 0) {
                    entries.add(new RoadIndex.Entry(witness.from(), piece.from(), from.id(),
                        outgoingIndex / RoadIndex.RECORDS_PER_PAGE, (int) (outgoingIndex % RoadIndex.RECORDS_PER_PAGE), route.count));
                }
                route.accept(witness, piece, proof);
            };
            if (corridorProofs) {
                if (!(steps instanceof PathNetworkCompiler.ProvenRouteSteps proven))
                    throw new IOException("Missing road corridor proofs");
                proven.writeProofs(sink);
            } else {
                if (steps instanceof PathNetworkCompiler.ProvenRouteSteps)
                    throw new IOException("Corridor proofs require the proof-bearing road format");
                steps.writeTo((witness, piece) -> sink.accept(witness, piece, null));
            }
            route.flush();
            double cost = route.cost;
            if (costs != null) {
                var suffixes = new Suffixes(id, route.count);
                costs.visit(suffixes::accept);
                suffixes.flush();
                cost = suffixes.remaining;
            }
            var dependencies = new Dependencies(id);
            portals.visitUnique(RoadArtifactValidation::comparePortalPositions, dependencies::accept);
            dependencies.flush(false);
            var descriptor = new RoadIndex.Descriptor(id, link, from.id(), to == null ? null : to.id(), destination, target, from.position(), route.endpoint,
                cost, route.count, route.ordinal, dependencies.count, HexFormat.of().formatHex(dependencies.digest.digest()));
            if (physical != null && link != null && route.envelope != null)
                RoadEntryJoins.compile(gateSource, physical, route.envelope, descriptor, outgoingIndex / RoadIndex.RECORDS_PER_PAGE,
                    from.binding(), checkpoint, (key, proof) -> {
                        add(key, proof);
                        entryOrigins.add(proof.origin(), key.binding());
                    });
            return descriptor;
        }
    }

    private final class Route {
        final long id;
        final SortedRoadRecords portals;
        final SortedRoadRecords costs;
        final ArrayList<CompiledPathPiece> pieces = new ArrayList<>(RoadIndex.PIECES_PER_PAGE);
        final ArrayList<PhysicalArcRef> witnesses = new ArrayList<>(RoadIndex.PIECES_PER_PAGE);
        final ArrayList<RoadIndex.CorridorTransition> proofs = new ArrayList<>(RoadIndex.PIECES_PER_PAGE);
        RoadIndex.CorridorTransition previousProof;
        RoadIndex.DirectedCorridor envelope;
        Vec3 endpoint;
        double cost;
        long count, ordinal;

        Route(long id, Vec3 first, SortedRoadRecords portals, SortedRoadRecords costs) {
            this.id = id;
            endpoint = first;
            this.portals = portals;
            this.costs = costs;
        }

        void accept(PhysicalArcRef witness, CompiledPathPiece piece, RoadIndex.CorridorTransition proof) throws IOException {
            checkpoint.run();
            if (!endpoint.equals(piece.from())) throw new IOException("Discontinuous compiled road passage");
            if (corridorProofs) {
                if (proof == null || previousProof == null && proof.fromSection() != 0)
                    throw new IOException("Missing road corridor proof at entry");
                if (previousProof != null) RoadCorridorProofCodec.verifyContinuation(previousProof, proof);
                proofs.add(proof);
                previousProof = proof;
            }
            for (var portal : piece.portals()) {
                portals.add(RoadArtifactValidation.portalRecord(portal, count, corridorEnvelopes));
            }
            endpoint = piece.to();
            if (costs != null) costs.add(ByteBuffer.allocate(2 * Long.BYTES).putLong(count).putDouble(piece.cost()).array());
            count = Math.incrementExact(count);
            cost += piece.cost();
            witnesses.add(witness);
            pieces.add(piece);
            if (pieces.size() == RoadIndex.PIECES_PER_PAGE) flush();
        }

        void flush() throws IOException {
            if (pieces.isEmpty()) return;
            var key = new RoadAssetKey.Geometry(id, ordinal);
            var geometry = PathAssetCodec.encodeChunk(pieces, witnesses, true, checkpoint);
            addPassageAsset(key, ordinal, corridorProofs
                ? RoadCorridorProofCodec.encode(geometry, proofs, corridorEnvelopes && ordinal == 0, envelope) : geometry);
            ordinal = Math.incrementExact(ordinal);
            pieces.clear();
            witnesses.clear();
            proofs.clear();
        }
    }

    private final class Suffixes {
        private final long passage;
        private final ArrayList<Double> values = new ArrayList<>(RoadIndex.PIECES_PER_PAGE);
        private long ordinal;
        private double remaining;

        Suffixes(long passage, long pieces) {
            this.passage = passage;
            ordinal = pieces / RoadIndex.PIECES_PER_PAGE;
            values.add(0.0);
        }

        void accept(byte[] bytes) throws IOException {
            var record = ByteBuffer.wrap(bytes);
            long page = record.getLong() / RoadIndex.PIECES_PER_PAGE;
            if (page != ordinal) {
                flush();
                ordinal = page;
            }
            remaining += record.getDouble();
            if (!Double.isFinite(remaining)) throw new IOException("Non-finite road suffix cost");
            values.add(remaining);
        }

        void flush() throws IOException {
            add(new RoadAssetKey.Suffix(passage, ordinal), new RoadIndex.Suffix(values.reversed()));
            values.clear();
        }
    }

    private final class Dependencies {
        final long id;
        final java.security.MessageDigest digest = PackageHashes.sha256Digest();
        final ArrayList<BlockPos> positions = new ArrayList<>(RoadIndex.PORTALS_PER_PAGE);
        final ArrayList<Long> lastPieces = new ArrayList<>();
        long count, ordinal;

        Dependencies(long id) { this.id = id; }

        void accept(byte[] bytes) throws IOException {
            var record = ByteBuffer.wrap(bytes);
            if (positions.size() == RoadIndex.PORTALS_PER_PAGE) flush(true);
            count = Math.incrementExact(count);
            positions.add(BlockPos.of(record.getLong()));
            if (corridorEnvelopes) lastPieces.add(record.getLong());
            digest.update(bytes, 0, Long.BYTES);
        }

        void flush(boolean more) throws IOException {
            if (positions.isEmpty()) return;
            var key = new RoadAssetKey.Dependencies(id, ordinal);
            addPassageAsset(key, ordinal, RoadPageCodec.encode(new RoadIndex.Dependencies(positions, more, lastPieces)));
            ordinal = Math.incrementExact(ordinal);
            positions.clear();
            lastPieces.clear();
        }
    }

    void finish(String pathDigest) throws IOException {
        var spatialPages = new RoadEntryPages.Bucket<NavigationPageId, CompiledPathNetwork.Point>((owner, ordinal, points, more) ->
            add(new RoadAssetKey.Spatial(owner, ordinal), new RoadIndex.Spatial(points, more)));
        spatial.visit(bytes -> {
            var point = RoadPageCodec.readPoint(new DataInputStream(new ByteArrayInputStream(bytes)));
            spatialPages.accept(point.binding().page(), point);
        });
        spatialPages.flush(false);

        var outgoingPages = new RoadEntryPages.Bucket<UUID, RoadIndex.Descriptor>((owner, ordinal, routes, more) ->
            addBundled(new RoadAssetKey.Outgoing(owner, ordinal), new RoadIndex.Outgoing(routes, more), routes));
        outgoing.visit(bytes -> {
            var route = RoadPageCodec.readDescriptor(new DataInputStream(new ByteArrayInputStream(bytes)));
            outgoingPages.accept(route.fromId(), route);
        });
        outgoingPages.flush(false);
        entries.visit(this::add);
        if (entryOrigins != null) entryOrigins.visit(this::add);
        if (destinationMarkers != null) {
            var markers = destinationMarkers.keyIterator(null);
            while (markers.hasNext()) {
                checkpoint.run();
                var digest = markers.next();
                var destination = new DestinationKey(digest);
                var key = new RoadAssetKey.Destination(destination);
                var marker = (RoadIndex.Destination) RoadPageCodec.decode(key, destinationMarkers.get(digest), true, checkpoint);
                if (destinationPolicies != null) {
                    long pages = destinationPolicies.compile(destination,
                        (page, policy) -> add(new RoadAssetKey.Policy(destination, page), policy));
                    add(key, new RoadIndex.Destination(marker.target(), List.of(), pages, pages > 0));
                } else if (corridorEnvelopes) {
                    var pages = destinationHints.policy(destination, checkpoint);
                    add(key, new RoadIndex.Destination(marker.target(), List.of(), pages.size()));
                    for (int page = 0; page < pages.size(); page++) {
                        checkpoint.run();
                        add(new RoadAssetKey.Policy(destination, page), pages.get(page));
                    }
                } else {
                    add(key, new RoadIndex.Destination(marker.target(), destinationHints.forDestination(destination, checkpoint)));
                }
            }
        }
        directory.finish(pathDigest);
    }

    private void add(RoadAssetKey key, RoadIndex.Page page) throws IOException {
        directory.add(key, RoadPageCodec.encode(page));
    }

    private void addPassageAsset(RoadAssetKey key, long ordinal, byte[] payload) throws IOException {
        var reference = directory.add(key, payload);
        if (bundleReferences == null || ordinal != 0 || payload.length >= RoadPageCodec.BUNDLE_BYTES) return;

        var encoded = ByteBuffer.allocate(ShardedNavigationDirectory.REF_BYTES);
        ShardedNavigationDirectory.writeRef(encoded, reference);
        bundleReferences.put(HexFormat.of().formatHex(RoadAssetKeyCodec.encode(key)), encoded.array());
        routeCounts.changed();
    }

    private void addBundled(RoadAssetKey key, RoadIndex.Page page, List<RoadIndex.Descriptor> routes) throws IOException {
        if (bundleReferences == null) {
            add(key, page);
            return;
        }

        var bundled = new LinkedHashMap<RoadAssetKey, byte[]>();
        int remaining = RoadPageCodec.BUNDLE_BYTES - Byte.BYTES;
        for (var route : routes) {
            for (RoadAssetKey child : List.of(new RoadAssetKey.Dependencies(route.id(), 0), new RoadAssetKey.Geometry(route.id(), 0))) {
                if (bundled.size() == RoadPageCodec.BUNDLE_PAGES) break;
                var encoded = bundleReferences.remove(HexFormat.of().formatHex(RoadAssetKeyCodec.encode(child)));
                if (encoded == null) continue;
                routeCounts.changed();
                var ref = ShardedNavigationDirectory.readRef(ByteBuffer.wrap(encoded), file.position());
                int bytes = Byte.BYTES + Long.BYTES + Short.BYTES + ref.length();
                if (bytes > remaining) continue;
                bundled.put(child, ShardedNavigationDirectory.authenticated(file, ref, checkpoint));
                remaining -= bytes;
            }
        }
        directory.add(key, RoadPageCodec.encode(page, bundled));
    }

    @Override public void close() throws IOException {
        try (directory; entries; entryOrigins; spatial; outgoing; routeCounts) {}
    }
}
