package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Manifest;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Piece;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.minecraft.world.phys.Vec3;

final class PathPreviewReader {
    private PathPreviewReader() {}

    static PathPreviewStore read(Path path, PathNetworkDefinition paths, String sourceDigest, String compilationFingerprint,
            Runnable checkpoint) throws IOException {
        try (var file = PagedNavigationFile.open(path, checkpoint)) {
            if (!file.hasPathCatalogue() || !PagedNavigationFile.routedPaths(file.identity().formatVersion())) return null;

            var store = new PathPreviewStore(path.getParent(), new Manifest(UUID.randomUUID(), sourceDigest, compilationFingerprint));
            try {
                try (var writer = store.writer()) {
                    if (file.identity().formatVersion() == PagedNavigationFile.SHARDED_ROUTED_FORMAT) {
                        for (var point : paths.points()) roads(file, point.id(), writer, checkpoint);
                    } else {
                        legacy(file, writer, checkpoint);
                    }
                }
                return store;
            } catch (IOException | RuntimeException | Error failure) {
                try { store.close(); }
                catch (IOException cleanup) { failure.addSuppressed(cleanup); }
                throw failure;
            }
        }
    }

    private static void roads(PagedNavigationFile file, UUID from, PathPreviewStore.Writer writer, Runnable checkpoint) throws IOException {
        for (long ordinal = 0;; ordinal++) {
            checkpoint.run();
            var page = file.road(new RoadAssetKey.Outgoing(from, ordinal), checkpoint);
            if (page instanceof RoadIndex.Absent && ordinal == 0) return;
            if (!(page instanceof RoadIndex.Outgoing outgoing))
                throw new InvalidNavigationArtifactException("Missing compiled road preview adjacency");

            for (var route : outgoing.routes()) {
                if (route.linkId() == null || !route.fromId().equals(from))
                    throw new InvalidNavigationArtifactException("Invalid compiled road preview direction");

                var cursor = new Route(writer, route.linkId(), from, route.pieces(), route.from());
                for (long chunk = 0; chunk < route.chunks(); chunk++) {
                    checkpoint.run();
                    if (!(file.road(new RoadAssetKey.Geometry(route.id(), chunk), checkpoint) instanceof RoadIndex.Geometry geometry))
                        throw new InvalidNavigationArtifactException("Missing compiled road preview geometry");
                    for (var piece : geometry.pieces()) cursor.append(piece);
                }
                cursor.finish(route.to());
            }
            if (!outgoing.more()) return;
        }
    }

    private static void legacy(PagedNavigationFile file, PathPreviewStore.Writer writer, Runnable checkpoint) throws IOException {
        var header = file.header();
        var key = new PathAssetKey.Catalogue();
        var catalogue = PagedNavigationFile.receiveCatalogue(header, file.transferPath(key, checkpoint), checkpoint);
        for (int owner = 0; owner < catalogue.connections().size(); owner++) {
            var route = catalogue.connections().get(owner);
            var cursor = new Route(writer, route.linkId(), route.fromId(), route.pieceCount(),
                catalogue.point(route.fromId()).position());
            for (int ordinal = 0; ordinal < route.chunkCount(); ordinal++) {
                checkpoint.run();
                var chunk = new PathAssetKey.ConnectionChunk(owner, ordinal);
                for (var piece : PagedNavigationFile.receiveChunk(header, chunk, file.transferPath(chunk, checkpoint), checkpoint))
                    cursor.append(piece);
            }
            cursor.finish(catalogue.point(route.toId()).position());
        }
    }

    private static final class Route {
        private final PathPreviewStore.Writer writer;
        private final UUID link;
        private final UUID from;
        private final long total;
        private Vec3 previous;
        private long index;

        Route(PathPreviewStore.Writer writer, UUID link, UUID from, long total, Vec3 start) {
            this.writer = writer;
            this.link = link;
            this.from = from;
            this.total = total;
            previous = start;
        }

        void append(CompiledPathPiece piece) throws IOException {
            if (!piece.from().equals(previous) || index >= total)
                throw new InvalidNavigationArtifactException("Discontinuous compiled road preview");

            var vertices = new ArrayList<Vec3>(1 + piece.passage().size());
            vertices.add(piece.from());
            vertices.addAll(piece.passage());
            writer.append(new Piece(link, from, index++, total, piece.traversal().id(), vertices, piece.portals()));
            previous = piece.to();
        }

        void finish(Vec3 to) throws IOException {
            if (index != total || !previous.equals(to))
                throw new InvalidNavigationArtifactException("Invalid compiled road preview extent");
        }
    }
}
