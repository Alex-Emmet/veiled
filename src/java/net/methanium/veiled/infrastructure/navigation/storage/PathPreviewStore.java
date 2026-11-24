package net.methanium.veiled.infrastructure.navigation.storage;

import static net.methanium.veiled.map.navigation.CompiledPathPreview.MAX_PIECE_BYTES;
import static net.methanium.veiled.map.navigation.CompiledPathPreview.PIECES_PER_PAGE;

import io.netty.buffer.Unpooled;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Cell;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Manifest;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Page;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Piece;
import net.methanium.veiled.network.codec.cartography.PathPreviewPieces;
import net.minecraft.world.phys.Vec3;

public final class PathPreviewStore implements AutoCloseable {
    private final Path directory;
    private final Manifest manifest;

    PathPreviewStore(Path staging, Manifest manifest) throws IOException {
        directory = Files.createTempDirectory(staging, "path-preview-");
        this.manifest = manifest;
    }

    public Manifest manifest() { return manifest; }

    private Path file(Cell cell) {
        return directory.resolve(cell.x() + "_" + cell.y() + "_" + cell.z());
    }

    public Page read(Cell cell, long sequence) throws IOException {
        if (!Files.exists(file(cell))) return new Page(List.of(), false);
        try (var input = new RandomAccessFile(file(cell).toFile(), "r")) {
            long count = input.length() / MAX_PIECE_BYTES;
            if (input.length() % MAX_PIECE_BYTES != 0) throw new IOException("Incomplete path preview record");
            if (sequence < 0 || sequence >= Math.ceilDiv(count, PIECES_PER_PAGE)) return new Page(List.of(), false);

            long first = Math.multiplyExact(sequence, PIECES_PER_PAGE);
            int size = (int) Math.min(PIECES_PER_PAGE, count - first);
            input.seek(Math.multiplyExact(first, MAX_PIECE_BYTES));
            var pieces = new ArrayList<Piece>(size);
            var record = new byte[MAX_PIECE_BYTES];
            for (int i = 0; i < size; i++) {
                input.readFully(record);
                var buffer = Unpooled.wrappedBuffer(record);
                try { pieces.add(PathPreviewPieces.read(buffer)); }
                finally { buffer.release(); }
            }
            return new Page(pieces, first + size < count);
        }
    }

    Writer writer() { return new Writer(); }

    @Override public void close() throws IOException { FileTreeOps.deleteTree(directory); }

    final class Writer implements AutoCloseable {
        private static final int OPEN_CELLS = 16;

        private final LinkedHashMap<Cell, OutputStream> streams = new LinkedHashMap<>(16, .75f, true);
        private final io.netty.buffer.ByteBuf buffer = Unpooled.buffer(MAX_PIECE_BYTES, MAX_PIECE_BYTES);
        private final byte[] record = new byte[MAX_PIECE_BYTES];

        void append(Piece piece) throws IOException {
            buffer.clear();
            PathPreviewPieces.write(buffer, piece);
            buffer.writeZero(MAX_PIECE_BYTES - buffer.writerIndex());
            buffer.getBytes(0, record);

            var first = piece.vertices().getFirst();
            double minX = first.x, minY = first.y, minZ = first.z;
            double maxX = minX, maxY = minY, maxZ = minZ;
            for (var point : piece.vertices()) {
                minX = Math.min(minX, point.x);
                minY = Math.min(minY, point.y);
                minZ = Math.min(minZ, point.z);
                maxX = Math.max(maxX, point.x);
                maxY = Math.max(maxY, point.y);
                maxZ = Math.max(maxZ, point.z);
            }
            var start = Cell.containing(new Vec3(minX, minY, minZ));
            var end = Cell.containing(new Vec3(maxX, maxY, maxZ));
            for (int x = start.x(); x <= end.x(); x++) {
                for (int y = start.y(); y <= end.y(); y++) {
                    for (int z = start.z(); z <= end.z(); z++) stream(new Cell(x, y, z)).write(record);
                }
            }
        }

        private OutputStream stream(Cell cell) throws IOException {
            var current = streams.get(cell);
            if (current != null) return current;
            if (streams.size() == OPEN_CELLS) streams.pollFirstEntry().getValue().close();
            var opened = new BufferedOutputStream(Files.newOutputStream(file(cell), StandardOpenOption.CREATE, StandardOpenOption.APPEND));
            streams.put(cell, opened);
            return opened;
        }

        @Override public void close() throws IOException {
            IOException failure = null;
            try {
                for (var stream : streams.values()) {
                    try { stream.close(); }
                    catch (IOException rejected) {
                        if (failure == null) failure = rejected;
                        else failure.addSuppressed(rejected);
                    }
                }
            } finally {
                buffer.release();
            }
            if (failure != null) throw failure;
        }
    }
}
