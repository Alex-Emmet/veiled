package net.methanium.veiled.relay;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

final class CatalogueGenerationLease implements AutoCloseable {
    private static final String BUSY = "Catalogue generation is leased";
    private static final Map<Path, Owner> OWNERS = new HashMap<>();

    private static final class Owner {
        final Path path;
        final CatalogueFileLock file;
        int readers;

        Owner(Path path, CatalogueFileLock file) {
            this.path = path;
            this.file = file;
        }
    }

    private final Owner owner;
    private boolean closed;

    private CatalogueGenerationLease(Owner owner) {
        this.owner = owner;
        owner.readers++;
    }

    static CatalogueGenerationLease read(Path path) throws IOException {
        Path canonical = CatalogueFileLock.canonical(path);
        synchronized (OWNERS) {
            var owner = OWNERS.get(canonical);
            if (owner == null) {
                owner = new Owner(canonical, CatalogueFileLock.acquire(canonical, false, true, BUSY));
                OWNERS.put(canonical, owner);
            }
            return new CatalogueGenerationLease(owner);
        }
    }

    static CatalogueFileLock collect(Path path) throws IOException {
        return CatalogueFileLock.acquire(path, false, BUSY);
    }

    CatalogueGenerationLease retain() {
        synchronized (OWNERS) {
            if (closed) throw new IllegalStateException("Catalogue generation lease is retired");
            return new CatalogueGenerationLease(owner);
        }
    }

    @Override public void close() throws IOException {
        synchronized (OWNERS) {
            if (closed) return;
            closed = true;
            if (--owner.readers == 0) {
                try { owner.file.close(); }
                finally { OWNERS.remove(owner.path); }
            }
        }
    }
}
