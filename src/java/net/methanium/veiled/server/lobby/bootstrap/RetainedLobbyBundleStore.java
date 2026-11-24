package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.lobby.LobbyReleaseCodec;
import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;
import net.methanium.veiled.server.lobby.LobbyReleaseStore;

final class RetainedLobbyBundleStore {
    record Acquired(VerifiedLobbyBundle bundle, VerifiedLobbyBundle.BundleLease lease) implements AutoCloseable {
        @Override public void close() { lease.close(); }
    }

    private record BundleKey(Path save, UUID owner, String digest) {}

    static final class BundleBusyException extends IOException {
        BundleBusyException(String digest) { super("Retained lobby bundle is in use: " + digest); }
    }

    private static final Object LEASES = new Object();
    private static final HashMap<BundleKey, Integer> READERS = new HashMap<>();
    private static final Set<BundleKey> MAINTENANCE = new HashSet<>();

    private final Path root;
    private final Path bundles;
    private final Path operations;
    private final Path source;
    private final SpatialArtifactPins pins;
    private final PrimaryLobbyInstaller.Checkpoint checkpoint;

    RetainedLobbyBundleStore(Path root, Path source, SpatialArtifactPins pins, PrimaryLobbyInstaller.Checkpoint checkpoint) {
        this.root = root;
        this.source = source;
        this.pins = pins;
        this.checkpoint = checkpoint;
        bundles = root.resolve("bundles");
        operations = root.resolve("bundle-operations");
    }

    static VerifiedLobbyBundle.BundleLease readLease(Path directory, UUID owner, LobbyReleaseIdentity identity, SpatialArtifactPins pins)
            throws IOException {
        BundleKey key = new BundleKey(directory.getParent().getParent(), owner, identity.releaseManifestSha256());
        synchronized (LEASES) {
            if (MAINTENANCE.contains(key)) throw busy(key);
            return addReader(key, identity, pins);
        }
    }

    private static VerifiedLobbyBundle.BundleLease addReader(BundleKey key, LobbyReleaseIdentity identity, SpatialArtifactPins pins) {
        var artifact = pins.pin(identity.templateId(), identity.artifactRevision());
        READERS.merge(key, 1, Integer::sum);
        return new VerifiedLobbyBundle.BundleLease() {
            private boolean closed;

            @Override public VerifiedLobbyBundle.BundleKey key() {
                return new VerifiedLobbyBundle.BundleKey(key.owner(), key.digest());
            }

            @Override public void close() {
                synchronized (LEASES) {
                    if (closed) return;
                    closed = true;
                    READERS.compute(key, (ignored, count) -> count == 1 ? null : count - 1);
                    artifact.close();
                }
            }
        };
    }

    private BundleKey reserve(UUID owner, LobbyReleaseIdentity identity) throws IOException {
        var key = new BundleKey(root, owner, identity.releaseManifestSha256());
        synchronized (LEASES) {
            if (READERS.containsKey(key) || !MAINTENANCE.add(key)) throw busy(key);
        }
        return key;
    }

    @FunctionalInterface
    interface MaintenanceOperation {
        void run() throws IOException;
    }

    boolean tryMaintenance(UUID owner, String digest, MaintenanceOperation operation) throws IOException {
        var key = new BundleKey(root, owner, digest);
        synchronized (LEASES) {
            if (READERS.containsKey(key) || !MAINTENANCE.add(key)) return false;
        }
        try {
            operation.run();
            return true;
        } finally {
            releaseMaintenance(key);
        }
    }

    private static IOException busy(BundleKey key) {
        return new BundleBusyException(key.digest());
    }

    Acquired open(UUID owner, LobbyReleaseIdentity identity, IoCancellation cancellation) throws IOException {
        Path target = path(identity);
        var lease = readLease(target, owner, identity, pins);
        boolean acquired = false;
        try {
            var bundle = VerifiedLobbyBundle.open(target, owner, identity, pins, cancellation);
            acquired = true;
            return new Acquired(bundle, lease);
        } finally {
            if (!acquired) lease.close();
        }
    }

    Acquired obtain(UUID owner, LobbyReleaseCodec.Document document, IoCancellation cancellation) throws IOException {
        var identity = document.identity();
        var target = path(identity);
        try {
            return open(owner, identity, cancellation);
        } catch (CandidateContentRejected invalid) {
            checkpoint.reached("retained-bundle-needs-copy");
        }

        var key = reserve(owner, identity);
        try {
            var id = UUID.randomUUID();
            Path operation = operations.resolve(id.toString());
            var intent = new BundleRepairIntent(owner, id, identity, PrimaryLobbyFiles.treeDigest(target, cancellation),
                BundleRepairIntent.Phase.COPYING);
            var plan = plan(intent, document);
            PrimaryLobbyFiles.mkdir(bundles);
            plan.requireSpace(bundles);

            PrimaryLobbyFiles.mkdir(operation);
            write(operation, intent);
            checkpoint.reached("bundle-copy-intent");
            Path planPath = operation.resolve("copy-plan.json");
            LobbyCopyPlanStore.write(planPath, plan, cancellation);
            byte[] manifest = document.bytes();
            Path sourceManifest = operation.resolve("source-release.json");
            Files.write(sourceManifest, manifest, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            DurableFiles.forceFile(sourceManifest);
            DurableFiles.forceDirectory(operation);

            var bundle = finishCopy(operation, intent, plan, cancellation);
            synchronized (LEASES) {
                return new Acquired(bundle, addReader(key, identity, pins));
            }
        } finally {
            releaseMaintenance(key);
        }
    }

    void recover(UUID owner, IoCancellation cancellation) throws IOException {
        LobbyDeploymentOperations.recover(operations, BundleRepairIntent.class, cancellation, (operation, intent) -> {
            if (!owner.equals(intent.saveOwnerId()) || !operation.getFileName().toString().equals(intent.operationId().toString())) {
                throw conflict(operation);
            }
            Path copyPlan = operation.resolve("copy-plan.json");
            LobbyCopyPlanStore.reconcile(copyPlan,
                Files.notExists(operation.resolve("candidate"), LinkOption.NOFOLLOW_LINKS));
            if (intent.phase() == BundleRepairIntent.Phase.COMPLETE) return;

            var key = reserve(owner, intent.identity());
            try {
                if (intent.phase() == BundleRepairIntent.Phase.COPYING) recoverCopy(operation, intent, cancellation);
                else publish(operation, intent, true, cancellation);
            } finally {
                releaseMaintenance(key);
            }
        });
    }

    private static void releaseMaintenance(BundleKey key) {
        synchronized (LEASES) {
            MAINTENANCE.remove(key);
        }
    }

    private void recoverCopy(Path operation, BundleRepairIntent intent, IoCancellation cancellation) throws IOException {
        Path candidate = operation.resolve("candidate");
        Path prior = operation.resolve("prior");
        if (!Objects.equals(intent.priorTreeDigest(), PrimaryLobbyFiles.treeDigest(path(intent.identity()), cancellation))
                || PrimaryLobbyFiles.treeDigest(prior, cancellation) != null) {
            throw conflict(operation);
        }
        PrimaryLobbyFiles.checkDirectories(candidate);
        Path sourceManifest = operation.resolve("source-release.json");
        if (Files.notExists(sourceManifest, LinkOption.NOFOLLOW_LINKS)
                && Files.notExists(candidate, LinkOption.NOFOLLOW_LINKS)
                && Files.notExists(operation.resolve(LobbyCopyProgress.FILE), LinkOption.NOFOLLOW_LINKS)) {
            write(operation, intent.phase(BundleRepairIntent.Phase.COMPLETE));
            return;
        }
        var manifest = LobbyReleaseStore.readManifestFile(sourceManifest, cancellation);
        var document = LobbyReleaseCodec.decode(intent.identity().releaseId(), manifest);
        if (!document.identity().equals(intent.identity())) throw conflict(operation);
        finishCopy(operation, intent, plan(intent, document), cancellation);
    }

    private VerifiedLobbyBundle finishCopy(Path operation, BundleRepairIntent intent, LobbyCopyPlan plan,
            IoCancellation cancellation) throws IOException {
        Path candidate = operation.resolve("candidate");
        Path sourceManifest = operation.resolve("source-release.json");
        LobbyCopyPlanStore.copyRetained(operation.resolve("copy-plan.json"), plan, candidate,
            name -> sourcePath(sourceManifest, name), cancellation, checkpoint);
        VerifiedLobbyBundle.open(candidate, intent.saveOwnerId(), intent.identity(), pins, cancellation)
            .verifyForInstallation(cancellation);
        var verified = intent.phase(BundleRepairIntent.Phase.VERIFIED);
        write(operation, verified);
        checkpoint.reached("bundle-verified");
        return publish(operation, verified, false, cancellation);
    }

    private VerifiedLobbyBundle publish(Path operation, BundleRepairIntent intent, boolean revalidate,
            IoCancellation cancellation) throws IOException {
        Path target = path(intent.identity());
        Path candidate = operation.resolve("candidate");
        Path prior = operation.resolve("prior");
        String finalDigest = PrimaryLobbyFiles.treeDigest(target, cancellation);
        String priorDigest = PrimaryLobbyFiles.treeDigest(prior, cancellation);
        PrimaryLobbyFiles.checkDirectories(candidate);
        boolean candidatePresent = Files.exists(candidate, LinkOption.NOFOLLOW_LINKS);

        if (intent.phase() == BundleRepairIntent.Phase.VERIFIED) {
            if (!Objects.equals(finalDigest, intent.priorTreeDigest()) || priorDigest != null || !candidatePresent) {
                throw conflict(operation);
            }
            intent = intent.phase(BundleRepairIntent.Phase.REPLACE_INTENT);
            write(operation, intent);
            checkpoint.reached("bundle-replace-intent");
        }
        if (intent.phase() == BundleRepairIntent.Phase.REPLACE_INTENT && candidatePresent) {
            if (revalidate) VerifiedLobbyBundle.open(candidate, intent.saveOwnerId(), intent.identity(), pins, cancellation)
                .verifyForInstallation(cancellation);
            if (intent.priorTreeDigest() != null && intent.priorTreeDigest().equals(finalDigest) && priorDigest == null) {
                PrimaryLobbyFiles.move(target, prior);
                checkpoint.reached("bundle-prior-moved");
                priorDigest = PrimaryLobbyFiles.treeDigest(prior, cancellation);
                finalDigest = null;
            }
            if (finalDigest != null || !Objects.equals(intent.priorTreeDigest(), priorDigest)) throw conflict(operation);
            PrimaryLobbyFiles.move(candidate, target);
            checkpoint.reached("bundle-candidate-moved");
        } else if (candidatePresent || finalDigest == null || !Objects.equals(intent.priorTreeDigest(), priorDigest)) {
            throw conflict(operation);
        }

        var bundle = VerifiedLobbyBundle.open(target, intent.saveOwnerId(), intent.identity(), pins, cancellation);
        DurableFiles.forceDirectory(operation);
        DurableFiles.forceDirectory(bundles);
        write(operation, intent.phase(BundleRepairIntent.Phase.PUBLISHED));
        checkpoint.reached("bundle-published");
        write(operation, intent.phase(BundleRepairIntent.Phase.COMPLETE));
        checkpoint.reached("bundle-complete");
        return bundle;
    }

    private LobbyCopyPlan plan(BundleRepairIntent intent, LobbyReleaseCodec.Document document) {
        var directories = new HashSet<String>();
        var files = new ArrayList<LobbyCopyPlan.File>();
        files.add(new LobbyCopyPlan.File(VerifiedLobbyBundle.MANIFEST, document.bytes().length,
            intent.identity().releaseManifestSha256()));
        for (var artifact : document.release().artifacts()) {
            String path = "worlds/" + artifact.path();
            files.add(new LobbyCopyPlan.File(path, artifact.length(), artifact.sha256()));
            while (path.contains("/")) {
                path = path.substring(0, path.lastIndexOf('/'));
                directories.add(path);
            }
        }
        return new LobbyCopyPlan(intent.saveOwnerId(), intent.operationId(), intent.identity(),
            directories.stream().sorted().toList(), files);
    }

    private Path sourcePath(Path sourceManifest, String name) {
        return name.equals(VerifiedLobbyBundle.MANIFEST) ? sourceManifest : source.resolve(name.substring("worlds/".length()));
    }

    private Path path(LobbyReleaseIdentity identity) {
        return bundles.resolve(identity.releaseManifestSha256());
    }

    private void write(Path operation, BundleRepairIntent intent) throws IOException {
        PrimaryLobbyJournalStore.write(operation.resolve("intent.json"), BundleRepairIntent.class, intent, checkpoint);
    }

    private static IOException conflict(Path operation) {
        return new PrimaryLobbyInstaller.IdentityException("Retained lobby bundle recovery is required: " + operation);
    }

    static void deleteVerifiedTree(Path root, IoCancellation cancellation) throws IOException {
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult visitFile(Path path, BasicFileAttributes attributes) throws IOException {
                return remove(path);
            }

            @Override public FileVisitResult postVisitDirectory(Path path, IOException failure) throws IOException {
                if (failure != null) throw failure;
                return remove(path);
            }

            private FileVisitResult remove(Path path) throws IOException {
                cancellation.check();
                Files.delete(path);
                DurableFiles.forceDirectory(path.getParent());
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
