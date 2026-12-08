package net.methanium.veiled.map.packageio;

import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.json.VersionedCatalogueJson;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.hosting.catalogue.release.MapFamily;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.*;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.infrastructure.world.compilation.RuntimePreparationCompiler;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.navigation.storage.PublishedNavigationInput;

/** Receipts are outside immutable package roots. Every lease revalidates its pinned source. */
public final class InstalledPackageRegistry {
    @FunctionalInterface
    interface TreeDeletion {
        void delete(Path path) throws IOException;
    }

    private final Path packages;
    private final Path receipts;
    private final PackageCartographyRead.Opener cartography;
    private final TreeDeletion repairTreeDeletion;
    private final Map<String, Integer> leases = new HashMap<>();

    public InstalledPackageRegistry(Path packages) {
        this(packages, MapStore::openSource);
    }

    InstalledPackageRegistry(Path packages, PackageCartographyRead.Opener cartography) {
        this(packages, cartography, FileTreeOps::deleteTree);
    }

    InstalledPackageRegistry(Path packages, PackageCartographyRead.Opener cartography, TreeDeletion repairTreeDeletion) {
        this.packages = packages.toAbsolutePath().normalize();
        receipts = this.packages.resolveSibling(this.packages.getFileName() + "-receipts");
        this.cartography = cartography;
        this.repairTreeDeletion = repairTreeDeletion;
    }

    public Lease acquire(InstalledMapSelection selection, MapCompatibility expected) throws IOException {
        var release = installed(selection);
        if (release == null) throw new IOException("Installed receipt unavailable");
        Path root = packages.resolve(selection.archiveSha256());
        try (var lock = new PackageSourceLocks.Ownership(PackageSourceLocks.acquire(lockPath(selection.archiveSha256())))) {
            var read = new PackageCartographyRead(cartography);
            try {
                var source = MapPackageValidator.validateSource(root, release, expected, PackageLimits.deployment(), new IoCancellation(), read);
                synchronized (this) { leases.merge(selection.archiveSha256(), 1, Integer::sum); }
                return new Lease(release, source, root, new RetainedPin(lock.take()));
            } catch (IOException | RuntimeException | Error failure) {
                read.releaseAfterFailure(lock::retainCleanup, failure);
                throw failure;
            }
        }
    }

    public MapRelease installed(InstalledMapSelection selection) throws IOException {
        reconcileRepair(selection.archiveSha256());
        Path receipt = receipts.resolve(selection.archiveSha256() + ".json");
        try {
            var release = VersionedCatalogueJson.decodeRelease(StrictJson.read(receipt, 128 * 1024));
            return release.selection().equals(selection) ? release : null;
        } catch (NoSuchFileException missing) {
            return null;
        }
    }

    public void commit(Path staging, MapRelease release, MapCompatibility expected) throws IOException {
        commit(staging, release, expected, null);
    }

    void commit(PreparedPackage prepared, MapRelease release, MapCompatibility expected) throws IOException {
        commit(prepared.root(), release, expected, prepared);
    }

    void validateStaging(PreparedPackage prepared, MapCompatibility expected, PackageLimits limits,
            IoCancellation cancellation) throws IOException {
        MapPackageValidator.validate(prepared.root(), prepared.release(), expected, limits, cancellation,
            new PackageCartographyRead(cartography), prepared::retainCleanup);
    }

    private void validate(Path source, MapRelease release, MapCompatibility expected,
            Consumer<CompletableFuture<Void>> retainCleanup) throws IOException {
        MapPackageValidator.validate(source, release, expected, PackageLimits.deployment(), new IoCancellation(),
            new PackageCartographyRead(cartography), retainCleanup);
    }

    private void commit(Path staging, MapRelease release, MapCompatibility expected, PreparedPackage prepared) throws IOException {
        try (var pin = new PackageSourceLocks.Ownership(PackageSourceLocks.acquire(lockPath(release.selection().archiveSha256())))) {
            Consumer<CompletableFuture<Void>> retainValidation = backing -> {
                if (prepared != null) pin.retainCleanup(backing, prepared.takeCleanup());
                else pin.retainCleanup(backing).join();
            };
            Runnable retainDeletion = () -> {
                var ready = CompletableFuture.<Void>completedFuture(null);
                if (prepared != null) pin.retainCleanup(ready, prepared.takeCleanup());
                else pin.retainCleanup(ready, () -> FileTreeOps.deleteTree(staging)).join();
            };
            commitPinned(staging, release, expected, retainValidation, retainDeletion);
        }
    }

    private void commitPinned(Path staging, MapRelease release, MapCompatibility expected,
            Consumer<CompletableFuture<Void>> retainCleanup, Runnable retainDeletion) throws IOException {
        validate(staging, release, expected, retainCleanup);
        DurableFiles.createDirectories(packages);
        DurableFiles.createDirectories(receipts);
        String digest = release.selection().archiveSha256();
        Path target = packages.resolve(digest);
        if (Files.exists(target)) {
            validate(target, release, expected, retainCleanup);
            try {
                FileTreeOps.deleteTree(staging);
            } catch (IOException | RuntimeException failure) {
                retainDeletion.run();
                throw failure;
            }
        } else {
            DurableFiles.forceTree(staging);
            // No copy fallback: an unsupported atomic promotion must not expose partial content.
            Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
            DurableFiles.forceDirectory(packages);
        }
        writeReceipt(release);
    }
    private void writeReceipt(MapRelease release) throws IOException {
        DurableFiles.createDirectories(receipts);
        String digest=release.selection().archiveSha256();
        Path temporary = Files.createTempFile(receipts, digest + "-", ".part");
        try {
            Files.writeString(temporary, StrictJson.GSON.toJson(VersionedCatalogueJson.releaseJson(release)));
            DurableFiles.replace(temporary, receipts.resolve(digest + ".json"));
        } finally { Files.deleteIfExists(temporary); }
    }

    public java.util.List<MapRelease> installed() throws IOException {
        reconcileRepairs();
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
            if (Files.exists(journal(digest))) throw new IOException("Repair requires reconciliation");
            Files.deleteIfExists(receipts.resolve(digest + ".json"));
            if (Files.isDirectory(receipts)) DurableFiles.forceDirectory(receipts);
            FileTreeOps.deleteTree(packages.resolve(digest));
        }
    }
    private Path lockPath(String digest) { return packages.resolveSibling(packages.getFileName()+"-locks").resolve(digest+".lock"); }

    public PackageProvenance provenance(MapRelease release) throws IOException {
        Path path=provenancePath(release);
        if(!Files.exists(path))return null;
        var provenance=StrictJson.decode(StrictJson.read(path,4096),PackageProvenance.class);
        if(!provenance.selection().equals(release.selection()) || !provenance.releaseId().equals(release.releaseId()))throw new IOException("Provenance identity mismatch");
        return provenance;
    }
    public void rememberProvenance(MapFamily family,MapRelease release) throws IOException {
        if(family.releases().stream().noneMatch(v -> v.release().equals(release)))throw new IOException("Release is not in the asserted family");
        var next=new PackageProvenance(1,family.key(),release.selection(),release.releaseId());
        Path path=provenancePath(release);DurableFiles.createDirectories(path.getParent());
        try(var lock=PackageSourceLocks.exclusive(path.resolveSibling(path.getFileName()+".lock"))) {
            var previous=provenance(release);
            if(previous!=null){if(!previous.equals(next))throw new IOException("Conflicting installed provenance");return;}
            Path temporary=Files.createTempFile(path.getParent(),".provenance-",".part");
            try{Files.writeString(temporary,StrictJson.GSON.toJson(next));DurableFiles.replace(temporary,path);}
            finally{Files.deleteIfExists(temporary);}
        }
    }
    private Path provenancePath(MapRelease release){return packages.resolveSibling(packages.getFileName()+"-provenance").resolve(release.selection().archiveSha256()+".json");}

    private record RepairJournal(int schema,MapRelease release,String staging,String quarantine) {}
    private Path journal(String digest){return receipts.resolve(digest+".repair.json");}

    public void repairValidated(PreparedPackage prepared,MapRelease release,MapCompatibility expected) throws IOException {
        if(!prepared.release().equals(release))throw new IOException("Repair descriptor mismatch");
        String digest=release.selection().archiveSha256();
        try(var lock = new PackageSourceLocks.Ownership(PackageSourceLocks.exclusive(lockPath(digest)))) {
            if(Files.exists(journal(digest)))throw new IOException("Repair requires reconciliation");
            Consumer<CompletableFuture<Void>> retainCleanup = backing -> lock.retainCleanup(backing, prepared.takeCleanup());
            validate(prepared.root(), release, expected, retainCleanup);
            Path staging=prepared.root().toAbsolutePath().normalize();
            if (!staging.startsWith(packages) || staging.getNameCount() != packages.getNameCount() + 2)
                throw new IOException("Foreign repair staging");
            String stagingName = RepairJournalPaths.canonicalStaging(PackagePaths.relative(packages, staging));
            var record=new RepairJournal(RepairJournalPaths.CURRENT_SCHEMA,release,stagingName,
                ".repair-"+digest+"-"+java.util.UUID.randomUUID());
            DurableFiles.createDirectories(receipts);
            Path temporary=Files.createTempFile(receipts,".repair-",".part");
            try {
                Files.writeString(temporary,StrictJson.GSON.toJson(record));DurableFiles.forceTree(prepared.work());
                // Transfer before the atomic replace, whose durability can be uncertain.
                prepared.transfer();DurableFiles.replace(temporary,journal(digest));
            } finally {Files.deleteIfExists(temporary);}
            completeRepair(record, expected, lock, prepared::takeCleanup);
        }
    }
    public void reconcileRepairs() throws IOException {
        if(!Files.isDirectory(receipts))return;
        try(var files=Files.list(receipts)){
            var pending=files.filter(p -> p.getFileName().toString().matches("[a-f0-9]{64}\\.repair\\.json")).limit(65).toList();
            if(pending.size()>64)throw new IOException("Repair journal count limit");
            for(var file:pending)reconcileRepair(file.getFileName().toString().substring(0,64));
        }
    }
    private void reconcileRepair(String digest) throws IOException {
        Path journal=journal(digest);if(!Files.exists(journal))return;
        try(var lock = new PackageSourceLocks.Ownership(PackageSourceLocks.exclusive(lockPath(digest)))) {
            if(!Files.exists(journal))return;
            var object=StrictJson.read(journal,256*1024);
            if(!object.keySet().equals(java.util.Set.of("schema","release","staging","quarantine")))throw new IOException("Invalid repair journal fields");
            long schema=StrictJson.integer(object,"schema");
            if(schema!=1 && schema!=RepairJournalPaths.CURRENT_SCHEMA)throw new IOException("Unsupported repair journal");
            var original=StrictJson.GSON.fromJson(object,RepairJournal.class);
            if(original==null || original.release()==null || !original.release().selection().archiveSha256().equals(digest))
                throw new IOException("Invalid repair journal identity");
            // Only the accepted legacy staging separator changes; release and quarantine identity are retained.
            var canonical=new RepairJournal(RepairJournalPaths.CURRENT_SCHEMA,original.release(),
                RepairJournalPaths.readStaging((int)schema,original.staging()),
                RepairJournalPaths.quarantine(original.quarantine(),digest));
            MapCompatibility expected=net.methanium.veiled.hosting.HostCompatibility.current(canonical.release().compatibility().requiredStemIds());
            if(!canonical.equals(original)) {
                validateRecoverable(canonical, expected, lock::retainCleanup);
                Path temporary=Files.createTempFile(receipts,".repair-",".part");
                try {
                    Files.writeString(temporary,StrictJson.GSON.toJson(canonical));
                    DurableFiles.replace(temporary,journal);
                } finally {Files.deleteIfExists(temporary);}
            }
            completeRepair(canonical, expected, lock, () -> null);
        } catch(IllegalArgumentException invalid){throw new IOException("Invalid repair journal",invalid);}
    }

    // Validates whichever content root recovery would promote, before journal metadata is rewritten.
    private void validateRecoverable(RepairJournal record, MapCompatibility expected,
            Consumer<CompletableFuture<Void>> retainCleanup) throws IOException {
        Path realRoot=ownedPackageRoot();
        Path staged=resolveOwnedRepairPath(realRoot,record.staging());
        Path quarantined=resolveOwnedRepairPath(realRoot,record.quarantine());
        Path target=resolveOwnedRepairPath(realRoot,record.release().selection().archiveSha256());
        if(Files.exists(staged,LinkOption.NOFOLLOW_LINKS)) {
            validate(staged, record.release(), expected, retainCleanup);
            if(Files.exists(target,LinkOption.NOFOLLOW_LINKS) && Files.exists(quarantined,LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Ambiguous repair quarantine");
        } else {
            validate(target, record.release(), expected, retainCleanup);
        }
    }

    private Path ownedPackageRoot() throws IOException {
        if(Files.isSymbolicLink(packages))throw new IOException("Symlink in package root");
        return packages.toRealPath();
    }

    // Caller holds the digest's exclusive source lock and passes only validated repair names.
    private static Path resolveOwnedRepairPath(Path realRoot,String portable) throws IOException {
        Path result=PackagePaths.resolve(realRoot,portable);
        if(!result.startsWith(realRoot) || result.equals(realRoot))throw new IOException("Repair path escaped owned storage");
        Path cursor=realRoot;
        for(String segment:portable.split("/")) {
            cursor=cursor.resolve(segment);
            if(Files.isSymbolicLink(cursor))throw new IOException("Symlink in repair path");
        }
        return result;
    }

    // Caller holds the digest's exclusive source lock.
    private void completeRepair(RepairJournal record, MapCompatibility expected, PackageSourceLocks.Ownership lock,
            Supplier<Closeable> stagingCleanup) throws IOException {
        Consumer<CompletableFuture<Void>> retainCleanup = backing -> lock.retainCleanup(backing, stagingCleanup.get());
        String digest=record.release().selection().archiveSha256();
        Path realRoot=ownedPackageRoot();
        Path staging=resolveOwnedRepairPath(realRoot,record.staging());
        Path quarantine=resolveOwnedRepairPath(realRoot,record.quarantine());
        Path target=resolveOwnedRepairPath(realRoot,digest);
        if(Files.exists(staging,LinkOption.NOFOLLOW_LINKS)) {
            validate(staging, record.release(), expected, retainCleanup);
            if(Files.exists(target,LinkOption.NOFOLLOW_LINKS)) {
                if(Files.exists(quarantine,LinkOption.NOFOLLOW_LINKS))throw new IOException("Ambiguous repair quarantine");
                Files.move(target,quarantine,StandardCopyOption.ATOMIC_MOVE);DurableFiles.forceDirectory(realRoot);
            }
            // No copy fallback: an unsupported atomic promotion must not expose partial content.
            Files.move(staging,target,StandardCopyOption.ATOMIC_MOVE);DurableFiles.forceDirectory(realRoot);
        }
        validate(target, record.release(), expected, retainCleanup);
        writeReceipt(record.release());

        var cleanup = new RepairCleanup(quarantine, staging.getParent(), journal(digest), realRoot);
        try {
            cleanup.close();
        } catch (IOException | RuntimeException failure) {
            lock.retainCleanup(CompletableFuture.completedFuture(null), cleanup, stagingCleanup.get());
            throw failure;
        }
    }

    private final class RepairCleanup implements Closeable {
        private final Path quarantine;
        private final Path staging;
        private final Path journal;
        private final Path packageRoot;
        private boolean quarantineDeleted;
        private boolean stagingDeleted;

        RepairCleanup(Path quarantine, Path staging, Path journal, Path packageRoot) {
            this.quarantine = quarantine;
            this.staging = staging;
            this.journal = journal;
            this.packageRoot = packageRoot;
        }

        @Override public void close() throws IOException {
            if (!quarantineDeleted) {
                repairTreeDeletion.delete(quarantine);
                quarantineDeleted = true;
            }
            if (!stagingDeleted) {
                repairTreeDeletion.delete(staging);
                stagingDeleted = true;
            }
            Files.deleteIfExists(journal);
            DurableFiles.forceDirectory(receipts);
            DurableFiles.forceDirectory(packageRoot);
        }
    }

    private static final class RetainedPin {
        final PackageSourceLocks.Lease pin;
        int users = 1;
        RetainedPin(PackageSourceLocks.Lease pin) { this.pin = pin; }
    }

    public final class Lease implements AutoCloseable {
        private final MapRelease release;
        private final MapPackageValidator.ValidatedSource source;
        private final Path root;
        private final RetainedPin pin;
        private CompletableFuture<Void> releaseReceipt;
        private Lease(MapRelease release, MapPackageValidator.ValidatedSource source, Path root, RetainedPin pin) {
            this.release = release; this.source = source; this.root = root; this.pin = pin;
        }
        public InstalledMapSelection selection() { return release.selection(); }
        public MapRelease release() { return release; }
        public net.methanium.veiled.map.model.MapDefinition definition() { return source.definition(); }
        public PublishedNavigationInput navigation() { return source.navigation(); }
        public long navigationRevision() { return source.navigationRevision(); }
        public RuntimePreparationCompiler.Plan runtimePreparation() { return source.runtimePreparation(); }
        /** Retain an already validated immutable source without filesystem work. */
        public Lease retain() {
            synchronized (InstalledPackageRegistry.this) {
                if (releaseReceipt != null) throw new IllegalStateException("Source lease is closed");
                pin.users++;
                leases.merge(selection().archiveSha256(), 1, Integer::sum);
                return new Lease(release, source, root, pin);
            }
        }
        public Path root() {
            synchronized (InstalledPackageRegistry.this) {
                if (releaseReceipt != null) throw new IllegalStateException("Source lease is closed");
                return root;
            }
        }

        public CompletableFuture<Void> requestRelease() {
            synchronized (InstalledPackageRegistry.this) {
                if (releaseReceipt == null) {
                    leases.compute(selection().archiveSha256(), (key, count) -> count == 1 ? null : count - 1);
                    releaseReceipt = --pin.users == 0
                        ? source.cartography().retireAndAwaitBackingRelease().thenCompose(ignored -> pin.pin.requestRelease())
                        : CompletableFuture.completedFuture(null);
                }
                return releaseReceipt.copy();
            }
        }

        @Override public void close() {
            try {
                ResourceCleanup.awaitIoRelease(requestRelease());
            } catch (IOException | RuntimeException failure) {
                throw new IllegalStateException("Could not release the package source lock", failure);
            }
        }
    }
}
