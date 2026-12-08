package net.methanium.veiled.infrastructure.navigation.path;

import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;

import java.io.IOException;
import java.util.List;
import net.minecraft.world.phys.Vec3;

record PathPassage(boolean terminal, long index, Vec3 from, Vec3 to, double cost, long pieces, long chunks,
        boolean paged, long firstPiece, PassageOrigin origin) {
    record Id(boolean terminal, long index, long firstPiece) {
        Id(boolean terminal, long index) { this(terminal, index, 0); }
    }
    enum Availability { ALLOWED, BLOCKED, MISSING, INCOMPLETE }

    PathPassage(boolean terminal, long index, Vec3 from, Vec3 to, double cost, long pieces, long chunks,
            boolean paged, long firstPiece) {
        this(terminal, index, from, to, cost, pieces, chunks, paged, firstPiece, null);
    }

    PathPassage(boolean terminal, int index, Vec3 from, Vec3 to, double cost, int pieces, int chunks) {
        this(terminal, index, from, to, cost, pieces, chunks, false, 0);
    }

    static PathPassage paged(RoadIndex.Descriptor road) {
        return new PathPassage(road.destination() != null, road.id(), road.from(), road.to(), road.cost(), road.pieces(),
            road.chunks(), true, 0, new PassageOrigin(road));
    }

    static PathPassage suffix(RoadIndex.Descriptor road, RoadIndex.Entry entry) {
        return new PathPassage(false, road.id(), entry.position(), road.to(), 0, road.pieces(), road.chunks(),
            true, entry.firstPiece(), new PassageOrigin(road));
    }

    PathPassage withCost(double traversalCost) {
        return new PathPassage(terminal, index, from, to, traversalCost, pieces, chunks, paged, firstPiece, origin);
    }

    long firstChunk() { return firstPiece / RoadIndex.PIECES_PER_PAGE; }
    int firstOffset() { return (int) (firstPiece % RoadIndex.PIECES_PER_PAGE); }

    Id id() { return new Id(terminal, index, firstPiece); }
    static PathPassage connection(PathCatalogue catalogue, int index) {
        var connection = catalogue.connections().get(index);
        return new PathPassage(false, index, catalogue.point(connection.fromId()).position(),
            catalogue.point(connection.toId()).position(), connection.cost(), connection.pieceCount(), connection.chunkCount());
    }

    static PathPassage terminal(PathCatalogue catalogue, int index) {
        var terminal = catalogue.terminals().get(index);
        return new PathPassage(true, index, catalogue.point(terminal.pointId()).position(),
            terminal.endpoint(), terminal.cost(), terminal.pieceCount(), terminal.chunkCount());
    }

    PathAssetKey key(long chunk) {
        if (paged) return new RoadAssetKey.Geometry(index, chunk);
        return terminal ? new PathAssetKey.TerminalChunk(Math.toIntExact(index), Math.toIntExact(chunk))
            : new PathAssetKey.ConnectionChunk(Math.toIntExact(index), Math.toIntExact(chunk));
    }

    PathGraphAccess.Asset.Available<List<CompiledPathPiece>> acquire(PathGraphAccess assets, long chunk, Runnable checkpoint) throws IOException {
        var key = key(chunk);
        if (key instanceof RoadAssetKey) {
            var lease = acquireRoadPage(assets, chunk, checkpoint);
            if (lease == null) return null;
            return new PathGraphAccess.Asset.Available<>(((RoadIndex.Geometry) lease.value()).pieces(), lease::close);
        }
        return switch (assets.chunk(key, checkpoint)) {
            case PathGraphAccess.Asset.Available<List<CompiledPathPiece>> lease -> {
                if (!lease.value().isEmpty()) yield lease;
                lease.close();
                throw new IOException("Empty path passage chunk");
            }
            case PathGraphAccess.Asset.Missing ignored -> null;
            case PathGraphAccess.Asset.Failed(var failure) -> throw new IOException("Path passage chunk failed: " + key, failure);
        };
    }

    PathGraphAccess.Asset.Available<RoadIndex.Geometry> acquireRoad(PathGraphAccess assets, long chunk, Runnable checkpoint)
            throws IOException {
        var lease = acquireRoadPage(assets, chunk, checkpoint);
        return lease == null ? null : new PathGraphAccess.Asset.Available<>((RoadIndex.Geometry) lease.value(), lease::close);
    }

    private PathGraphAccess.Asset.Available<RoadIndex.Page> acquireRoadPage(PathGraphAccess assets, long chunk, Runnable checkpoint)
            throws IOException {
        var key = new RoadAssetKey.Geometry(index, chunk);
        var lease = RoadPages.acquire(assets, key, checkpoint);
        if (lease == null) return null;
        if (lease.value() instanceof RoadIndex.Geometry geometry
                && geometry.pieces().size() == Math.min(RoadIndex.PIECES_PER_PAGE, pieces - chunk * RoadIndex.PIECES_PER_PAGE))
            return lease;
        lease.close();
        throw new IOException("Invalid road geometry: " + key);
    }

    static final class Gate {
        private final PathGraphAccess assets;
        private final PathSearchContext context;
        private PathPassage passage;
        private Vec3 position;
        private double cost;
        private long chunk, pieces, segments;
        private int offset;
        private PathAssetKey awaiting;

        Gate(PathGraphAccess assets, PathSearchContext context) {
            this.assets = assets;
            this.context = context;
        }

        PathAssetKey awaiting() { return awaiting; }
        long chunk() { return chunk; }
        double cost() { return cost; }
        long segments() { return segments; }

        Availability check(PathPassage request, PathWork work) throws IOException {
            return check(request, work, Long.MAX_VALUE);
        }

        Availability check(PathPassage request, PathWork work, long requiredSegments) throws IOException {
            awaiting = null;
            if (!request.equals(passage)) {
                passage = request;
                position = request.from();
                chunk = request.firstChunk();
                pieces = request.firstPiece();
                offset = request.firstOffset();
                cost = 0;
                segments = 0;
                if (!context.allows(position, List.of(), List.of())) return finish(false);
            }
            while (chunk < request.chunks()) {
                if (segments >= requiredSegments || !work.available()) return Availability.INCOMPLETE;
                try (var lease = request.acquire(assets, chunk, work.checkpoint())) {
                    if (lease == null) {
                        awaiting = request.key(chunk);
                        return Availability.MISSING;
                    }
                    var loaded = lease.value();
                    while (offset < loaded.size() && segments < requiredSegments && work.take()) {
                        var piece = loaded.get(offset++);
                        if (++pieces > request.pieces() || !position.equals(piece.from()))
                            throw new IOException("Discontinuous path passage");
                        if (!context.allows(position, piece.passage(), piece.portals())) return finish(false);
                        position = piece.to();
                        cost += piece.cost();
                        segments = Math.addExact(segments, piece.passage().size());
                    }
                    if (offset < loaded.size()) return Availability.INCOMPLETE;
                }
                chunk++;
                offset = 0;
            }

            if (pieces != request.pieces() || !position.equals(request.to())
                    || (request.firstPiece() == 0 || request.cost() != 0)
                        && !RoutedCostChecks.matches(cost, request.cost(), pieces - request.firstPiece()))
                throw new IOException("Path passage does not match its catalogue");
            return finish(true);
        }

        private Availability finish(boolean allowed) {
            passage = null;
            return allowed ? Availability.ALLOWED : Availability.BLOCKED;
        }
    }
}
