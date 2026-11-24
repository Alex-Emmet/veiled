package net.methanium.veiled.hosting.catalogue.archive;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.stream.Stream;

final class PackageFileWalker implements AutoCloseable {
    private final Stream<Path> paths;
    private final Iterator<Path> cursor;
    private final long limit;
    private final PackageHashes.Checkpoint checkpoint;
    private long count;

    PackageFileWalker(Path root, long limit, PackageHashes.Checkpoint checkpoint) throws IOException {
        this.limit = limit;
        this.checkpoint = checkpoint;
        paths = Files.walk(root);
        cursor = paths.iterator();
    }

    Path next() throws IOException {
        while (cursor.hasNext()) {
            checkpoint.check();
            Path path = cursor.next();
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) continue;
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Nonregular package entry");
            if (count == limit) throw new IOException("Package file count limit");
            count++;
            return path;
        }
        return null;
    }

    @Override public void close() { paths.close(); }
}
