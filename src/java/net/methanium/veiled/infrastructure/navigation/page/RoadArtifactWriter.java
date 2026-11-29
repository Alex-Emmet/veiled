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
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.navigation.compilation.PathNetworkCompiler;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.infrastructure.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadAssetKeyCodec;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex;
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
    private long passage;
    private final boolean stableDestinations;
    private DestinationKey lastDestination;

    static List<ValidationIssue> seal(Path artifact, String physicalIdentity, long revision, String pathDigest,
            String compilationFingerprint, int format, PagedNavigationFile.PathProducer producer, Runnable checkpoint) throws IOException {
        if (revision < 0 || !PagedNavigationFile.shardedPaths(format)) throw new IllegalArgumentException("Invalid navigation revision or format");
        try (var file = FileChannel.open(artifact, StandardOpenOption.READ, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
            ShardedNavigationFile.verifyStaged(file, physicalIdentity, checkpoint);
            var hierarchy = PagedNavigationFile.routingHierarchyFormat(format)
                ? ShardedNavigationFile.routingHierarchy(file, format, checkpoint) : null;
            file.position(file.size());
            var context = ByteBuffer.allocate(PagedNavigationFile.contextBytes(format)).putLong(revision)
                .put(HexFormat.of().parseHex(compilationFingerprint));
            if (hierarchy != null) context.put(hierarchy.encode());
            PagedNavigationFile.writeFully(file, context.flip());
            List<ValidationIssue> issues;
            try (var writer = new RoadArtifactWriter(file, artifact.toAbsolutePath().getParent(), format, checkpoint)) {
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

    RoadArtifactWriter(FileChannel file, Path scratch, int format, Runnable checkpoint) throws IOException {
        this.file = file;
        stableDestinations = PagedNavigationFile.stableDestinations(format);
        destinationHints = format >= PagedNavigationFile.DESTINATION_HINTS_FORMAT ? new RoadDestinationHints() : null;
        directory = new RoadAssetDirectory.Writer(file, scratch, checkpoint);
        var cleanup = new ArrayList<AutoCloseable>();
        cleanup.add(directory);
        try {
            entries = new RoadEntryPages(scratch, checkpoint);
            cleanup.add(entries);
            spatial = new SortedRoadRecords(scratch, SPATIAL_BYTES, RoadArtifactWriter::compareSpatial, checkpoint);
            cleanup.add(spatial);
            outgoing = new SortedRoadRecords(scratch, OUTGOING_BYTES, RoadArtifactWriter::compareOutgoing, checkpoint);
            cleanup.add(outgoing);
            routeCounts = new NavigationScratchIndex(scratch);
            cleanup.add(routeCounts);
            counts = routeCounts.map("counts");
            destinationMarkers = destinationHints == null ? null : routeCounts.map("destination-markers");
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
            directory.add(new RoadAssetKey.Point(point.id()), record);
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
        var descriptor = writePassage(link, from, to.id(), null, null, index, steps);
        if (!to.position().equals(descriptor.to())) throw new IOException("Wrong road connection endpoint");
        var bytes = new ByteArrayOutputStream(OUTGOING_BYTES);
        RoadPageCodec.writeDescriptor(new DataOutputStream(bytes), descriptor);
        outgoing.add(bytes.toByteArray());
        if (destinationHints != null) destinationHints.road(descriptor, index / RoadIndex.RECORDS_PER_PAGE);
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
            if (destinationHints == null) {
                add(new RoadAssetKey.Destination(destination), marker);
            } else {
                if (destinationMarkers.putIfAbsent(destination.digest(), RoadPageCodec.encode(marker)) != null)
                    throw new IOException("Repeated destination marker");
                routeCounts.changed();
            }
            lastDestination = destination;
        }
        if (destinationHints != null) destinationHints.approach(descriptor);
        addBundled(new RoadAssetKey.Approach(point.id(), destination), new RoadIndex.Approach(descriptor), List.of(descriptor));
    }

    private RoadIndex.Descriptor writePassage(UUID link, CompiledPathNetwork.Point from, UUID to, DestinationKey destination,
            PositionRegion target, long outgoingIndex, PathNetworkCompiler.RouteSteps steps) throws IOException {
        long id = passage;
        passage = Math.incrementExact(passage);
        try (var portals = new SortedRoadRecords(scratch, Long.BYTES, RoadArtifactValidation::comparePortalRecords, checkpoint)) {
            var route = new Route(id, from.position(), portals);
            steps.writeTo((witness, piece) -> {
                if (outgoingIndex >= 0 && route.count > 0) {
                    entries.add(new RoadIndex.Entry(witness.from(), piece.from(), from.id(),
                        outgoingIndex / RoadIndex.RECORDS_PER_PAGE, (int) (outgoingIndex % RoadIndex.RECORDS_PER_PAGE), route.count));
                }
                route.accept(witness, piece);
            });
            route.flush();
            var dependencies = new Dependencies(id);
            portals.visitUnique(dependencies::accept);
            dependencies.flush(false);
            return new RoadIndex.Descriptor(id, link, from.id(), to, destination, target, from.position(), route.endpoint,
                route.cost, route.count, route.ordinal, dependencies.count, HexFormat.of().formatHex(dependencies.digest.digest()));
        }
    }

    private final class Route {
        final long id;
        final SortedRoadRecords portals;
        final ArrayList<CompiledPathPiece> pieces = new ArrayList<>(RoadIndex.PIECES_PER_PAGE);
        final ArrayList<PhysicalArcRef> witnesses = new ArrayList<>(RoadIndex.PIECES_PER_PAGE);
        Vec3 endpoint;
        double cost;
        long count, ordinal;

        Route(long id, Vec3 first, SortedRoadRecords portals) {
            this.id = id;
            endpoint = first;
            this.portals = portals;
        }

        void accept(PhysicalArcRef witness, CompiledPathPiece piece) throws IOException {
            checkpoint.run();
            if (!endpoint.equals(piece.from())) throw new IOException("Discontinuous compiled road passage");
            for (var portal : piece.portals()) {
                portals.add(ByteBuffer.allocate(Long.BYTES).putLong(portal.asLong()).array());
            }
            endpoint = piece.to();
            count = Math.incrementExact(count);
            cost += piece.cost();
            witnesses.add(witness);
            pieces.add(piece);
            if (pieces.size() == RoadIndex.PIECES_PER_PAGE) flush();
        }

        void flush() throws IOException {
            if (pieces.isEmpty()) return;
            var key = new RoadAssetKey.Geometry(id, ordinal);
            addPassageAsset(key, ordinal, PathAssetCodec.encodeChunk(pieces, witnesses, true, checkpoint));
            ordinal = Math.incrementExact(ordinal);
            pieces.clear();
            witnesses.clear();
        }
    }

    private final class Dependencies {
        final long id;
        final java.security.MessageDigest digest = PackageHashes.sha256Digest();
        final ArrayList<BlockPos> positions = new ArrayList<>(RoadIndex.PORTALS_PER_PAGE);
        long count, ordinal;

        Dependencies(long id) { this.id = id; }

        void accept(byte[] bytes) throws IOException {
            var position = BlockPos.of(ByteBuffer.wrap(bytes).getLong());
            if (positions.size() == RoadIndex.PORTALS_PER_PAGE) flush(true);
            count = Math.incrementExact(count);
            positions.add(position);
            digest.update(bytes);
        }

        void flush(boolean more) throws IOException {
            if (positions.isEmpty()) return;
            var key = new RoadAssetKey.Dependencies(id, ordinal);
            addPassageAsset(key, ordinal, RoadPageCodec.encode(new RoadIndex.Dependencies(positions, more)));
            ordinal = Math.incrementExact(ordinal);
            positions.clear();
        }
    }

    void finish(String pathDigest) throws IOException {
        var spatialPages = new PartitionPages<NavigationPageId, CompiledPathNetwork.Point>() {
            @Override void write(NavigationPageId owner, long ordinal, List<CompiledPathNetwork.Point> points,
                    boolean more) throws IOException {
                add(new RoadAssetKey.Spatial(owner, ordinal), new RoadIndex.Spatial(points, more));
            }
        };
        spatial.visit(bytes -> {
            var point = RoadPageCodec.readPoint(new DataInputStream(new ByteArrayInputStream(bytes)));
            spatialPages.accept(point.binding().page(), point);
        });
        spatialPages.flush(false);

        var outgoingPages = new PartitionPages<UUID, RoadIndex.Descriptor>() {
            @Override void write(UUID owner, long ordinal, List<RoadIndex.Descriptor> routes, boolean more)
                    throws IOException {
                addBundled(new RoadAssetKey.Outgoing(owner, ordinal), new RoadIndex.Outgoing(routes, more), routes);
            }
        };
        outgoing.visit(bytes -> {
            var route = RoadPageCodec.readDescriptor(new DataInputStream(new ByteArrayInputStream(bytes)));
            outgoingPages.accept(route.fromId(), route);
        });
        outgoingPages.flush(false);
        entries.visit(this::add);
        if (destinationHints != null) {
            var markers = destinationMarkers.keyIterator(null);
            while (markers.hasNext()) {
                checkpoint.run();
                var digest = markers.next();
                var destination = new DestinationKey(digest);
                var key = new RoadAssetKey.Destination(destination);
                var marker = (RoadIndex.Destination) RoadPageCodec.decode(key, destinationMarkers.get(digest), true, checkpoint);
                add(key, new RoadIndex.Destination(marker.target(), destinationHints.forDestination(destination, checkpoint)));
            }
        }
        directory.finish(pathDigest);
    }

    private abstract static class PartitionPages<K, V> {
        private final List<V> pending = new ArrayList<>(RoadIndex.RECORDS_PER_PAGE);
        private K owner;
        private long ordinal;

        void accept(K key, V value) throws IOException {
            if (!key.equals(owner)) {
                flush(false);
                owner = key;
                ordinal = 0;
            } else if (pending.size() == RoadIndex.RECORDS_PER_PAGE) {
                flush(true);
            }
            pending.add(value);
        }

        void flush(boolean more) throws IOException {
            if (pending.isEmpty()) return;
            write(owner, ordinal, pending, more);
            ordinal = Math.incrementExact(ordinal);
            pending.clear();
        }

        abstract void write(K owner, long ordinal, List<V> values, boolean more) throws IOException;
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
        try (directory; entries; spatial; outgoing; routeCounts) {}
    }
}
