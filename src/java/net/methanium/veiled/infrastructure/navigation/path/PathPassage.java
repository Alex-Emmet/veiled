package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.List;
import net.minecraft.world.phys.Vec3;

record PathPassage(boolean terminal, int index, Vec3 from, Vec3 to, double cost, int pieces, int chunks) {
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

    PathAssetKey key(int chunk) {
        return terminal ? new PathAssetKey.TerminalChunk(index, chunk) : new PathAssetKey.ConnectionChunk(index, chunk);
    }

    List<CompiledPathPiece> acquire(PathGraphAccess assets, int chunk) throws IOException {
        var key = key(chunk);
        return switch (assets.chunk(key)) {
            case PathGraphAccess.Asset.Available(var pieces) -> {
                if (pieces.isEmpty()) throw new IOException("Empty path passage chunk");
                yield pieces;
            }
            case PathGraphAccess.Asset.Missing ignored -> null;
            case PathGraphAccess.Asset.Failed(var failure) -> throw new IOException("Path passage chunk failed: " + key, failure);
        };
    }

    static final class Gate {
        private final PathGraphAccess assets;
        private final PathSearchContext context;
        private PathPassage passage;
        private Vec3 position;
        private double cost;
        private int chunk, offset, pieces;
        private PathAssetKey awaiting;

        Gate(PathGraphAccess assets, PathSearchContext context) {
            this.assets = assets;
            this.context = context;
        }

        PathAssetKey awaiting() { return awaiting; }

        PathCostSearch.Availability check(PathPassage request, PathWork work) throws IOException {
            awaiting = null;
            if (!request.equals(passage)) {
                passage = request;
                position = request.from();
                chunk = offset = pieces = 0;
                cost = 0;
                if (!context.allows(position, List.of(), List.of())) return finish(false);
            }
            while (chunk < request.chunks()) {
                if (!work.available()) return PathCostSearch.Availability.INCOMPLETE;
                var loaded = request.acquire(assets, chunk);
                if (loaded == null) {
                    awaiting = request.key(chunk);
                    return PathCostSearch.Availability.MISSING;
                }
                while (offset < loaded.size() && work.take()) {
                    var piece = loaded.get(offset++);
                    if (++pieces > request.pieces() || !position.equals(piece.from()))
                        throw new IOException("Discontinuous path passage");
                    if (!context.allows(position, piece.passage(), piece.portals())) return finish(false);
                    position = piece.to();
                    cost += piece.cost();
                }
                if (offset < loaded.size()) return PathCostSearch.Availability.INCOMPLETE;
                chunk++;
                offset = 0;
            }

            double tolerance = Math.ulp(request.cost()) * Math.max(1, pieces);
            if (pieces != request.pieces() || !position.equals(request.to()) || !Double.isFinite(cost)
                    || Math.abs(cost - request.cost()) > tolerance)
                throw new IOException("Path passage does not match its catalogue");
            return finish(true);
        }

        private PathCostSearch.Availability finish(boolean allowed) {
            passage = null;
            return allowed ? PathCostSearch.Availability.ALLOWED : PathCostSearch.Availability.BLOCKED;
        }
    }
}
