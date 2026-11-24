package net.methanium.veiled.infrastructure.navigation.page;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.navigation.compilation.PathNetworkCompiler;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.infrastructure.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathDefinitionDigest;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class RoadArtifactWriter implements PathNetworkCompiler.Output, AutoCloseable {
    private final RoadAssetDirectory.Writer directory;
    private final Path scratch;
    private final Runnable checkpoint;
    private final Map<UUID, List<RoadIndex.Descriptor>> outgoing = new HashMap<>();
    private long passage;
    private DestinationKey lastDestination;

    RoadArtifactWriter(FileChannel file, Path scratch, Runnable checkpoint) throws IOException {
        directory = new RoadAssetDirectory.Writer(file, scratch, checkpoint);
        this.scratch = scratch;
        this.checkpoint = checkpoint;
    }

    @Override public void points(List<CompiledPathNetwork.Point> points) throws IOException {
        var spatial = new HashMap<NavigationPageId, List<CompiledPathNetwork.Point>>();
        for (var point : points) {
            add(new RoadAssetKey.Point(point.id()), new RoadIndex.Point(point));
            spatial.computeIfAbsent(point.binding().page(), ignored -> new ArrayList<>()).add(point);
        }
        for (var entry : spatial.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            var pointsInBucket = entry.getValue();
            for (int start = 0; start < pointsInBucket.size(); start += RoadIndex.RECORDS_PER_PAGE) {
                int end = Math.min(start + RoadIndex.RECORDS_PER_PAGE, pointsInBucket.size());
                add(new RoadAssetKey.Spatial(entry.getKey(), start / RoadIndex.RECORDS_PER_PAGE),
                    new RoadIndex.Spatial(pointsInBucket.subList(start, end), end < pointsInBucket.size()));
            }
        }
    }

    @Override public void connection(CompiledPathNetwork.Connection route) throws IOException {
        throw new IOException("Sharded road connection requires physical witnesses");
    }

    @Override public void terminal(CompiledPathNetwork.Terminal route) throws IOException {
        throw new IOException("Sharded road approach requires physical witnesses");
    }

    @Override public void routedConnection(UUID link, CompiledPathNetwork.Point from, CompiledPathNetwork.Point to,
            PathNetworkCompiler.RouteSteps steps) throws IOException {
        var descriptor = writePassage(link, from, to.id(), null, null, steps);
        if (!to.position().equals(descriptor.to())) throw new IOException("Wrong road connection endpoint");
        outgoing.computeIfAbsent(from.id(), ignored -> new ArrayList<>()).add(descriptor);
    }

    @Override public void routedTerminal(CompiledPathNetwork.Point point, DestinationKey destination, PositionRegion target,
            PathNetworkCompiler.RouteSteps steps) throws IOException {
        var descriptor = writePassage(null, point, null, destination, target, steps);
        if (!destination.equals(lastDestination)) {
            add(new RoadAssetKey.Destination(destination), new RoadIndex.Destination());
            lastDestination = destination;
        }
        add(new RoadAssetKey.Approach(point.id(), destination), new RoadIndex.Approach(descriptor));
    }

    private RoadIndex.Descriptor writePassage(UUID link, CompiledPathNetwork.Point from, UUID to, DestinationKey destination,
            PositionRegion target, PathNetworkCompiler.RouteSteps steps) throws IOException {
        long id = passage;
        passage = Math.incrementExact(passage);
        try (var portals = new SortedRoadRecords(scratch, Long.BYTES, RoadArtifactValidation::comparePortalRecords, checkpoint)) {
            var route = new Route(id, from.position(), portals);
            steps.writeTo(route::accept);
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
            directory.add(new RoadAssetKey.Geometry(id, ordinal), PathAssetCodec.encodeChunk(pieces, witnesses, true, checkpoint));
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
            add(new RoadAssetKey.Dependencies(id, ordinal), new RoadIndex.Dependencies(positions, more));
            ordinal = Math.incrementExact(ordinal);
            positions.clear();
        }
    }

    void finish(PathNetworkDefinition paths) throws IOException {
        for (var entry : outgoing.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            var routes = entry.getValue();
            for (int start = 0; start < routes.size(); start += RoadIndex.RECORDS_PER_PAGE) {
                int end = Math.min(start + RoadIndex.RECORDS_PER_PAGE, routes.size());
                add(new RoadAssetKey.Outgoing(entry.getKey(), start / RoadIndex.RECORDS_PER_PAGE),
                    new RoadIndex.Outgoing(routes.subList(start, end), end < routes.size()));
            }
        }
        directory.finish(PathDefinitionDigest.of(paths));
    }

    private void add(RoadAssetKey key, RoadIndex.Page page) throws IOException {
        directory.add(key, RoadPageCodec.encode(page));
    }

    @Override public void close() throws IOException { directory.close(); }
}
