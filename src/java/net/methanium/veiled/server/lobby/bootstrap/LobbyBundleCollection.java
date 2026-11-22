package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.lobby.LobbyReleaseCodec;
import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;
import net.methanium.veiled.server.lobby.LobbyReleaseStore;

final class LobbyBundleCollection {
    enum Phase { QUARANTINE, DELETE, COMPLETE }

    record Intent(String treeDigest, LobbyCopyPlan inventory, Phase phase) {
        Intent {
            PackagePaths.requireHash(treeDigest);
            java.util.Objects.requireNonNull(inventory);
            java.util.Objects.requireNonNull(phase);
        }

        Intent phase(Phase next) { return new Intent(treeDigest, inventory, next); }
    }

    private final Path bundles, operations;
    private final RetainedLobbyBundleStore leases;
    private final SpatialArtifactPins pins;
    private final PrimaryLobbyInstaller.Checkpoint checkpoint;

    LobbyBundleCollection(Path root, RetainedLobbyBundleStore leases, SpatialArtifactPins pins,
            PrimaryLobbyInstaller.Checkpoint checkpoint) {
        bundles = root.resolve("bundles");
        operations = root.resolve("bundle-collection");
        this.leases = leases;
        this.pins = pins;
        this.checkpoint = checkpoint;
    }

    void reclaim(UUID owner, Set<LobbyReleaseIdentity> roots, IoCancellation cancellation) throws IOException {
        var reachable = roots.stream().map(LobbyReleaseIdentity::releaseManifestSha256).collect(Collectors.toUnmodifiableSet());
        recover(owner, reachable, cancellation);
        PrimaryLobbyFiles.checkDirectories(bundles);
        if (Files.notExists(bundles, LinkOption.NOFOLLOW_LINKS)) return;

        try (var entries = Files.list(bundles)) {
            for (Path bundle : entries.sorted().toList()) {
                cancellation.check();
                String digest = bundle.getFileName().toString();
                if (PrimaryLobbyFiles.isDigest(digest) && !reachable.contains(digest)) {
                    leases.tryMaintenance(owner, digest, () -> collect(owner, bundle, digest, cancellation));
                }
            }
        }
    }

    private void collect(UUID owner, Path bundle, String digest, IoCancellation cancellation) throws IOException {
        PrimaryLobbyFiles.checkDirectories(bundle);
        var manifest = bundle.resolve(VerifiedLobbyBundle.MANIFEST);
        LobbyReleaseCodec.Document document;
        try {
            var bytes = LobbyReleaseStore.readManifestFile(manifest, cancellation);
            if (!PrimaryLobbyFiles.digest(bytes).equals(digest)) return;

            var id = StrictJson.parse(bytes).get("releaseId");
            if (id == null || !id.isJsonPrimitive() || !id.getAsJsonPrimitive().isString()) return;

            document = LobbyReleaseCodec.decode(id.getAsString(), bytes);
            VerifiedLobbyBundle.open(bundle, owner, document.identity(), pins, cancellation);
        } catch (LobbyReleaseCodec.InvalidManifest | CandidateContentRejected | java.nio.file.NoSuchFileException invalid) {
            net.methanium.veiled.Veiled.LOGGER.warn("Preserving unverifiable retained lobby bundle {}", bundle, invalid);
            return;
        }
        String tree = PrimaryLobbyFiles.treeDigest(bundle, cancellation);
        UUID id = UUID.randomUUID();
        var directories = new ArrayList<String>();
        var files = new ArrayList<LobbyCopyPlan.File>();
        try (var walk = Files.walk(bundle)) {
            for (var entry : walk.sorted().toList()) {
                cancellation.check();
                if (entry.equals(bundle)) continue;

                String path = PackagePaths.relative(bundle, entry);
                if (Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) {
                    directories.add(path);
                } else {
                    PrimaryLobbyFiles.checkFile(entry);
                    files.add(new LobbyCopyPlan.File(path, Files.size(entry), LobbyCopyPlan.digest(entry, cancellation)));
                }
            }
        }
        var intent = new Intent(tree, new LobbyCopyPlan(owner, id, document.identity(), directories, files), Phase.QUARANTINE);
        Path operation = operations.resolve(id.toString());
        PrimaryLobbyFiles.mkdir(operation);
        write(operation, intent);
        checkpoint.reached("bundle-collection-intent");
        resume(operation, bundle, intent, cancellation);
    }

    private void recover(UUID owner, Set<String> reachable, IoCancellation cancellation) throws IOException {
        LobbyDeploymentOperations.recover(operations, Intent.class, cancellation, (operation, intent) -> {
            if (!owner.equals(intent.inventory().saveOwnerId())
                    || !operation.getFileName().toString().equals(intent.inventory().operationId().toString())) {
                throw conflict(operation);
            }
            if (intent.phase() == Phase.COMPLETE) return;

            var digest = intent.inventory().identity().releaseManifestSha256();
            if (reachable.contains(digest)) throw conflict(operation);

            if (!leases.tryMaintenance(owner, digest, () -> resume(operation, bundles.resolve(digest), intent, cancellation))) {
                throw new IOException("Retained bundle collection is blocked by a reader: " + operation);
            }
        });
    }

    private void resume(Path operation, Path source, Intent intent, IoCancellation cancellation) throws IOException {
        Path archive = operation.resolve("bundle");
        if (intent.phase() == Phase.QUARANTINE) {
            String original = PrimaryLobbyFiles.treeDigest(source, cancellation);
            String quarantined = PrimaryLobbyFiles.treeDigest(archive, cancellation);
            if (intent.treeDigest().equals(original) && quarantined == null) {
                PrimaryLobbyFiles.move(source, archive);
                checkpoint.reached("bundle-collection-quarantined");
            } else if (original != null || !intent.treeDigest().equals(quarantined)) {
                throw conflict(operation);
            }
            intent.inventory().requireComplete(archive, cancellation);
            intent = intent.phase(Phase.DELETE);
            write(operation, intent);
        }
        if (PrimaryLobbyFiles.exists(source)) throw conflict(operation);

        intent.inventory().requirePartial(archive, ignored -> null, cancellation, ignored -> false);
        if (PrimaryLobbyFiles.exists(archive)) RetainedLobbyBundleStore.deleteVerifiedTree(archive, cancellation);

        write(operation, intent.phase(Phase.COMPLETE));
    }

    private static void write(Path operation, Intent intent) throws IOException {
        PrimaryLobbyJournalStore.write(operation.resolve("intent.json"), Intent.class, intent);
    }

    private static IOException conflict(Path operation) {
        return new PrimaryLobbyInstaller.IdentityException("Retained lobby bundle collection requires review: " + operation);
    }
}
