package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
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
    private final LobbyReleaseStore releases;
    private final SpatialArtifactPins pins;
    private final PrimaryLobbyInstaller.Checkpoint checkpoint;

    RetainedLobbyBundleStore(Path root, Path source, SpatialArtifactPins pins, PrimaryLobbyInstaller.Checkpoint checkpoint) {
        this(root, source, pins, checkpoint, null);
    }

    RetainedLobbyBundleStore(Path root, Path source, SpatialArtifactPins pins, PrimaryLobbyInstaller.Checkpoint checkpoint,
            LobbyReleaseStore releases) {
        this.root = root;
        this.source = source;
        this.releases = releases;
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

    Acquired obtain(UUID owner, LobbyReleaseCodec.Document document, Path origin, IoCancellation cancellation) throws IOException {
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
            VerifiedLobbyBundle bundle;
            try (var plan = RetainedLobbyCopyInventory.open(intent, document, cancellation, releases == null ? source : releases.metadataRoot())) {
                PrimaryLobbyFiles.mkdir(bundles);
                plan.requireSpace(bundles);

                PrimaryLobbyFiles.mkdir(operation);
                write(operation, intent);
                checkpoint.reached("bundle-copy-intent");
                Path planPath = operation.resolve("copy-plan.json");
                LobbyCopyPlanStore.write(planPath, plan, cancellation);
                Path sourceManifest = operation.resolve("source-release.json");
                Files.write(sourceManifest, document.bytes(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                DurableFiles.forceFile(sourceManifest);
                DurableFiles.forceDirectory(operation);

                bundle = finishCopy(operation, intent, plan, origin, cancellation);
            }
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
        try (var plan = RetainedLobbyCopyInventory.open(intent, document, cancellation, releases == null ? source : releases.metadataRoot())) {
            if (document.release().publicationId() == null) {
                finishCopy(operation, intent, plan, source, cancellation);
            } else {
                if (releases == null) throw new IOException("H2 source is required to resume lobby bundle copy " + intent.operationId());
                try (var assets = releases.openAssets(document.release(), cancellation)) {
                    finishCopy(operation, intent, plan, assets.worldRoot(), cancellation);
                }
            }
        }
    }

    private VerifiedLobbyBundle finishCopy(Path operation, BundleRepairIntent intent, RetainedLobbyCopyInventory plan,
            Path origin, IoCancellation cancellation) throws IOException {
        Path candidate = operation.resolve("candidate");
        Path sourceManifest = operation.resolve("source-release.json");
        LobbyCopyPlanStore.copyRetained(operation.resolve("copy-plan.json"), plan, candidate,
            name -> name.equals(VerifiedLobbyBundle.MANIFEST) ? sourceManifest
                : name.startsWith("inventory/") ? releases.metadataRoot().resolve(name)
                : origin.resolve(name.substring("worlds/".length())),
            cancellation, checkpoint);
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

    private Path path(LobbyReleaseIdentity identity) {
        return bundles.resolve(identity.releaseManifestSha256());
    }

    private void write(Path operation, BundleRepairIntent intent) throws IOException {
        PrimaryLobbyJournalStore.write(operation.resolve("intent.json"), BundleRepairIntent.class, intent, checkpoint);
    }

    private static IOException conflict(Path operation) {
        return new PrimaryLobbyInstaller.IdentityException("Retained lobby bundle recovery is required: " + operation);
    }
}
