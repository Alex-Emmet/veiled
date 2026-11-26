package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.lobby.LobbyReleaseCodec;
import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;
import net.methanium.veiled.server.lobby.LobbyReleaseStore;

final class LobbyBundleCollection {
    enum Phase { PREPARE, QUARANTINE, DELETE, COMPLETE }

    record Intent(String treeDigest, LobbyCopyPlan inventory, Phase phase, UUID owner, UUID operation,
            LobbyReleaseIdentity identity, LobbyQuarantineInventory.Seal seal) {
        Intent {
            PackagePaths.requireHash(treeDigest);
            Objects.requireNonNull(phase);
            if (inventory != null) {
                if (owner != null || operation != null || identity != null || seal != null || phase == Phase.PREPARE) {
                    throw new IllegalArgumentException("Ambiguous legacy lobby bundle collection intent");
                }
            } else {
                Objects.requireNonNull(owner);
                Objects.requireNonNull(operation);
                Objects.requireNonNull(identity);
                if ((phase == Phase.PREPARE) != (seal == null)) {
                    throw new IllegalArgumentException("Missing or unexpected lobby bundle collection seal");
                }
            }
        }

        UUID saveOwner() { return inventory == null ? owner : inventory.saveOwnerId(); }
        UUID operationId() { return inventory == null ? operation : inventory.operationId(); }
        LobbyReleaseIdentity release() { return inventory == null ? identity : inventory.identity(); }

        Intent advance(Phase next, LobbyQuarantineInventory.Seal nextSeal) {
            return new Intent(treeDigest, null, next, saveOwner(), operationId(), release(), nextSeal);
        }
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

        try (var entries = Files.newDirectoryStream(bundles)) {
            for (Path bundle : entries) {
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
        var intent = new Intent(tree, null, Phase.PREPARE, owner, id, document.identity(), null);
        Path operation = LobbyDeploymentOperations.begin(operations, id, Intent.class, intent);
        checkpoint.reached("bundle-collection-intent");
        resume(operation, bundle, intent, cancellation);
    }

    private void recover(UUID owner, Set<String> reachable, IoCancellation cancellation) throws IOException {
        LobbyDeploymentOperations.recover(operations, Intent.class, cancellation, (operation, intent) -> {
            LobbyDeploymentOperations.requireOwner(operation, owner, intent.saveOwner(), intent.operationId());
            if (intent.phase() == Phase.COMPLETE) {
                retireInventory(operation, intent, cancellation);
                return;
            }

            var digest = intent.release().releaseManifestSha256();
            if (reachable.contains(digest)) throw conflict(operation);

            if (!leases.tryMaintenance(owner, digest, () -> resume(operation, bundles.resolve(digest), intent, cancellation))) {
                throw new IOException("Retained bundle collection is blocked by a reader: " + operation);
            }
        });
    }

    private void resume(Path operation, Path source, Intent intent, IoCancellation cancellation) throws IOException {
        Path archive = operation.resolve("bundle");
        Path inventory = operation.resolve(LobbyQuarantineInventory.FILE);
        if (intent.phase() == Phase.PREPARE) {
            if (PrimaryLobbyFiles.exists(archive) || !intent.treeDigest().equals(PrimaryLobbyFiles.treeDigest(source, cancellation))) {
                throw conflict(operation);
            }
            var seal = LobbyQuarantineInventory.capture(inventory, source, List.of(source), cancellation);
            intent = intent.advance(Phase.QUARANTINE, seal);
            write(operation, intent);
        } else if (intent.inventory() != null) {
            if (intent.phase() == Phase.QUARANTINE) {
                Path tree = PrimaryLobbyFiles.exists(source) ? source : archive;
                if (!intent.treeDigest().equals(PrimaryLobbyFiles.treeDigest(tree, cancellation))) throw conflict(operation);
            }

            var legacy = intent.inventory();
            var entries = Stream.concat(
                legacy.directories().stream().map(path -> new LobbyQuarantineInventory.Entry(path, true, 0, null)),
                legacy.files().stream().map(file -> new LobbyQuarantineInventory.Entry(file.path(), false, file.length(), file.sha256())))
                .toList();
            var seal = LobbyQuarantineInventory.migrate(inventory, entries, cancellation);
            intent = intent.advance(intent.phase(), seal);
            write(operation, intent);
        }

        if (intent.phase() == Phase.QUARANTINE) {
            boolean sourcePresent = PrimaryLobbyFiles.exists(source);
            if (sourcePresent == PrimaryLobbyFiles.exists(archive)) throw conflict(operation);

            LobbyQuarantineInventory.verify(inventory, intent.seal(), sourcePresent ? source : archive, null, true, cancellation);
            if (sourcePresent) {
                PrimaryLobbyFiles.move(source, archive);
                checkpoint.reached("bundle-collection-quarantined");
                LobbyQuarantineInventory.verify(inventory, intent.seal(), archive, null, true, cancellation);
            }

            intent = intent.advance(Phase.DELETE, intent.seal());
            write(operation, intent);
        } else {
            if (PrimaryLobbyFiles.exists(source)) throw conflict(operation);
            LobbyQuarantineInventory.verify(inventory, intent.seal(), archive, null, false, cancellation);
        }
        if (PrimaryLobbyFiles.exists(archive)) {
            LobbyQuarantineInventory.deleteVerifiedTree(archive, cancellation, checkpoint, "bundle-collection-after-delete");
        }

        write(operation, intent.advance(Phase.COMPLETE, intent.seal()));
        LobbyQuarantineInventory.retire(inventory);
    }

    private static void retireInventory(Path operation, Intent intent, IoCancellation cancellation) throws IOException {
        Path inventory = operation.resolve(LobbyQuarantineInventory.FILE);
        if (!PrimaryLobbyFiles.exists(inventory)) return;

        Path archive = operation.resolve("bundle");
        if (intent.seal() == null || PrimaryLobbyFiles.exists(archive)) throw conflict(operation);
        LobbyQuarantineInventory.verify(inventory, intent.seal(), archive, null, false, cancellation);
        LobbyQuarantineInventory.retire(inventory);
    }

    private static void write(Path operation, Intent intent) throws IOException {
        PrimaryLobbyJournalStore.write(operation.resolve("intent.json"), Intent.class, intent);
    }

    private static IOException conflict(Path operation) {
        return new PrimaryLobbyInstaller.IdentityException("Retained lobby bundle collection requires review: " + operation);
    }
}
