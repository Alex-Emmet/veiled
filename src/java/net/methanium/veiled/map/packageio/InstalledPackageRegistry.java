package net.methanium.veiled.map.packageio;

import java.io.IOException;
import java.nio.file.*;
import java.util.HashMap;
import java.util.Map;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.world.DurableFiles;
import net.methanium.veiled.world.FileTreeOps;

/** Receipts are outside immutable package roots. Every lease revalidates its pinned source. */
public final class InstalledPackageRegistry {
    private final Path packages;
    private final Path receipts;
    private final Map<String, Integer> leases = new HashMap<>();

    public InstalledPackageRegistry(Path packages) {
        this.packages = packages.toAbsolutePath().normalize();
        receipts = this.packages.resolveSibling(this.packages.getFileName() + "-receipts");
    }

    public Lease acquire(InstalledMapSelection selection, MapCompatibility expected) throws IOException {
        Path receipt = receipts.resolve(selection.archiveSha256() + ".json");
        var release = VersionedCatalogueJson.decodeRelease(StrictJson.read(receipt, 128 * 1024));
        if (!release.selection().equals(selection)) throw new IOException("Installed receipt identity mismatch");
        Path root = packages.resolve(selection.archiveSha256());
        AutoCloseable pin=PackageSourceLocks.acquire(lockPath(selection.archiveSha256()));
        try {
            var definition = MapPackageValidator.validate(root, release, expected);
            synchronized(this) { leases.merge(selection.archiveSha256(), 1, Integer::sum); }
            return new Lease(release, definition, root, new RetainedPin(pin));
        } catch (IOException | RuntimeException failure) {
            try { pin.close(); } catch (Exception cleanup) { failure.addSuppressed(cleanup); } throw failure;
        }
    }

    public void commit(Path staging, MapRelease release, MapCompatibility expected) throws IOException {
        try (var pin=PackageSourceLocks.acquire(lockPath(release.selection().archiveSha256()))) { commitPinned(staging,release,expected); }
    }
    private void commitPinned(Path staging,MapRelease release,MapCompatibility expected) throws IOException {
        MapPackageValidator.validate(staging, release, expected);
        DurableFiles.createDirectories(packages);
        DurableFiles.createDirectories(receipts);
        String digest = release.selection().archiveSha256();
        Path target = packages.resolve(digest);
        if (Files.exists(target)) {
            MapPackageValidator.validate(target, release, expected);
            FileTreeOps.deleteTree(staging);
        } else {
            DurableFiles.forceTree(staging);
            // No copy fallback: an unsupported atomic promotion must not expose partial content.
            Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
            DurableFiles.forceDirectory(packages);
        }
        Path temporary = Files.createTempFile(receipts, digest + "-", ".part");
        try {
            Files.writeString(temporary, StrictJson.GSON.toJson(VersionedCatalogueJson.releaseJson(release)));
            DurableFiles.replace(temporary, receipts.resolve(digest + ".json"));
        } finally { Files.deleteIfExists(temporary); }
    }

    public java.util.List<MapRelease> installed() throws IOException {
        if (!Files.isDirectory(receipts)) return java.util.List.of();
        var result = new java.util.ArrayList<MapRelease>();
        try (var files = Files.list(receipts)) {
            for (Path file : files.filter(path -> path.getFileName().toString().matches("[a-f0-9]{64}\\.json")).sorted().toList()) {
                try {
                    var release = VersionedCatalogueJson.decodeRelease(StrictJson.read(file, 128 * 1024));
                    if (!file.getFileName().toString().equals(release.selection().archiveSha256() + ".json")) throw new IOException("Receipt filename mismatch");
                    result.add(release);
                } catch (IOException | RuntimeException invalid) {
                    try {
                        Path quarantine=receipts.resolve("quarantine"); DurableFiles.createDirectories(quarantine);
                        Files.move(file,quarantine.resolve(file.getFileName()+"-"+java.util.UUID.randomUUID()),StandardCopyOption.ATOMIC_MOVE);
                        DurableFiles.forceDirectory(receipts); DurableFiles.forceDirectory(quarantine);
                    } catch (IOException cleanup) { invalid.addSuppressed(cleanup); }
                    net.methanium.veiled.Veiled.LOGGER.error("An invalid installed-package receipt was excluded",invalid);
                }
            }
        }
        return java.util.List.copyOf(result);
    }

    public void remove(String digest) throws IOException {
        PackagePaths.requireHash(digest);
        synchronized(this) { if (leases.containsKey(digest)) throw new IOException("Package is in use"); }
        try (var guard=PackageSourceLocks.exclusive(lockPath(digest))) {
            Files.deleteIfExists(receipts.resolve(digest + ".json"));
            if (Files.isDirectory(receipts)) DurableFiles.forceDirectory(receipts);
            FileTreeOps.deleteTree(packages.resolve(digest));
        }
    }
    private Path lockPath(String digest) { return packages.resolveSibling(packages.getFileName()+"-locks").resolve(digest+".lock"); }

    private static final class RetainedPin {
        final AutoCloseable pin;
        int users = 1;
        RetainedPin(AutoCloseable pin) { this.pin = pin; }
    }

    public final class Lease implements AutoCloseable {
        private final MapRelease release;
        private final net.methanium.veiled.map.MapDefinition definition;
        private final Path root;
        private final RetainedPin pin;
        private boolean closed;
        private Lease(MapRelease release, net.methanium.veiled.map.MapDefinition definition, Path root, RetainedPin pin) {
            this.release = release; this.definition = definition; this.root = root; this.pin = pin;
        }
        public InstalledMapSelection selection() { return release.selection(); }
        public MapRelease release() { return release; }
        public net.methanium.veiled.map.MapDefinition definition() { return definition; }
        /** Retain an already validated immutable source without filesystem work. */
        public Lease retain() {
            synchronized (InstalledPackageRegistry.this) {
                if (closed) throw new IllegalStateException("Source lease is closed");
                pin.users++;
                leases.merge(selection().archiveSha256(), 1, Integer::sum);
                return new Lease(release, definition, root, pin);
            }
        }
        public Path root() {
            synchronized (InstalledPackageRegistry.this) {
                if (closed) throw new IllegalStateException("Source lease is closed");
                return root;
            }
        }
        @Override public void close() {
            synchronized (InstalledPackageRegistry.this) {
                if (closed) return;
                closed = true;
                leases.compute(selection().archiveSha256(), (key, count) -> count == 1 ? null : count - 1);
                if (--pin.users == 0) {
                    try { pin.pin.close(); } catch (Exception failure) { throw new IllegalStateException("Could not release the package source lock",failure); }
                }
            }
        }
    }
}
