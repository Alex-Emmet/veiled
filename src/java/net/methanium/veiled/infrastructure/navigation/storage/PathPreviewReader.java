package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.UUID;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Manifest;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Piece;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.minecraft.world.phys.Vec3;

final class PathPreviewReader {
    private PathPreviewReader() {}

    static PathPreviewStore read(Path path, String sourceDigest, String compilationFingerprint,
            Runnable checkpoint) throws IOException {
        try (var file = PagedNavigationFile.open(path, checkpoint)) {
            if (!file.hasPathCatalogue() || !PagedNavigationFile.routedPaths(file.identity().formatVersion())) return null;

            var store = new PathPreviewStore(path.getParent(), new Manifest(UUID.randomUUID(), sourceDigest, compilationFingerprint));
            try {
                try (var writer = store.writer()) {
                    if (PagedNavigationFile.shardedPaths(file.identity().formatVersion())) {
                        file.visitRoutes(path.getParent(), checkpoint, route -> sharded(file, route, writer, checkpoint));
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

    private static void sharded(PagedNavigationFile file, RoadIndex.Descriptor route, PathPreviewStore.Writer writer,
            Runnable checkpoint) throws IOException {
        var target = route.target();
        var cursor = new Route(writer, route.linkId(), route.destination(), target == null ? null : target.objectId(),
            route.fromId(), route.pieces(), route.from());
        for (long chunk = 0; chunk < route.chunks(); chunk++) {
            checkpoint.run();
            if (!(file.road(new RoadAssetKey.Geometry(route.id(), chunk), checkpoint) instanceof RoadIndex.Geometry geometry))
                throw new InvalidNavigationArtifactException("Missing compiled road preview geometry");
            for (var piece : geometry.pieces()) cursor.append(piece);
        }
        cursor.finish(route.to());
    }

    private static void legacy(PagedNavigationFile file, PathPreviewStore.Writer writer, Runnable checkpoint) throws IOException {
        var header = file.header();
        var key = new PathAssetKey.Catalogue();
        var catalogue = PagedNavigationFile.receiveCatalogue(header, file.transferPath(key, checkpoint), checkpoint);
        for (int owner = 0; owner < catalogue.connections().size(); owner++) {
            var route = catalogue.connections().get(owner);
            var cursor = new Route(writer, route.linkId(), null, null, route.fromId(), route.pieceCount(),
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
        private final DestinationKey destination;
        private final UUID destinationId;
        private final UUID from;
        private final long total;
        private Vec3 previous;
        private long index;

        Route(PathPreviewStore.Writer writer, UUID link, DestinationKey destination, UUID destinationId, UUID from,
                long total, Vec3 start) {
            this.writer = writer;
            this.link = link;
            this.destination = destination;
            this.destinationId = destinationId;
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
            writer.append(new Piece(link, destination, destinationId, from, index++, total, piece.traversal().id(), vertices, piece.portals()));
            previous = piece.to();
        }

        void finish(Vec3 to) throws IOException {
            if (index != total || !previous.equals(to))
                throw new InvalidNavigationArtifactException("Invalid compiled road preview extent");
            if (index == 0 && destination != null)
                writer.append(new Piece(null, destination, destinationId, from, 0, 1, 1, java.util.List.of(to, to), java.util.List.of()));
        }
    }
}
