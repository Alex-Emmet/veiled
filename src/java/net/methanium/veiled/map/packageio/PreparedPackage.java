package net.methanium.veiled.map.packageio;

import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import java.io.IOException;
import java.nio.file.Path;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;

/** Staging belongs to this object until a durable repair journal takes ownership. */
public final class PreparedPackage implements AutoCloseable {
    private final Path work;
    private final MapRelease release;
    private final java.io.Closeable ownership;
    private boolean transferred;
    PreparedPackage(Path work,MapRelease release,java.io.Closeable ownership){this.work=work;this.release=release;this.ownership=ownership;}
    static Path lockPath(Path work){return work.getParent().resolveSibling(work.getParent().getFileName()+"-staging-locks").resolve(work.getFileName()+".lock");}
    public Path root(){return work.resolve("payload");}
    Path work(){return work;}
    MapRelease release(){return release;}
    void transfer(){transferred=true;}
    @Override public void close() throws IOException {
        try {if(!transferred)FileTreeOps.deleteTree(work);}
        finally {ownership.close();java.nio.file.Files.deleteIfExists(lockPath(work));}
    }
}
