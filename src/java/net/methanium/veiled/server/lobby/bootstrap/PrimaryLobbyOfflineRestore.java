package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;

final class PrimaryLobbyOfflineRestore {
    record Change(String directory, String currentDigest, String originalDigest) {
        Change {
            if (!PrimaryLobbyJournalStore.DIRECTORIES.contains(directory)
                    || currentDigest != null && !PrimaryLobbyFiles.isDigest(currentDigest)
                    || originalDigest != null && !PrimaryLobbyFiles.isDigest(originalDigest)) {
                throw new IllegalArgumentException("Invalid original terrain restore directory");
            }
        }
    }

    record Intent(UUID ownerId, UUID operationId, String reviewedDigest, List<Change> changes) {
        Intent {
            Objects.requireNonNull(ownerId);
            Objects.requireNonNull(operationId);
            changes = List.copyOf(changes);
            if (!PrimaryLobbyFiles.isDigest(reviewedDigest)
                    || !changes.stream().map(Change::directory).toList().equals(PrimaryLobbyJournalStore.DIRECTORIES)) {
                throw new IllegalArgumentException("Invalid original terrain restore intent");
            }
        }
    }

    private PrimaryLobbyOfflineRestore() {}

    static Path marker(Path root) { return root.resolve("offline-restore.json"); }

    static void execute(Path primary, PrimaryLobbyOwnership owner, Intent intent) throws IOException {
        if (!intent.ownerId().equals(owner.ownerId())) throw new IOException("Original terrain restore has a different save owner");
        Path root = PrimaryLobbyOwnership.directory(primary);
        Path operation = root.resolve("offline-archives").resolve(intent.operationId().toString());
        Path archive = operation.resolve("previous");
        Path staging = operation.resolve("staging");
        PrimaryLobbyFiles.mkdir(archive);
        PrimaryLobbyFiles.mkdir(staging);
        for (var change : intent.changes()) {
            Path live = primary.resolve(change.directory());
            Path original = root.resolve("migration-original").resolve(change.directory());
            Path saved = archive.resolve(change.directory());
            Path staged = staging.resolve(change.directory());

            require(original, change.originalDigest());
            String archived = PrimaryLobbyFiles.treeDigest(saved);
            String current = PrimaryLobbyFiles.treeDigest(live);
            if (archived != null && !archived.equals(change.currentDigest())) {
                throw new IOException("Original terrain restore found changed archived terrain " + saved);
            }
            if (archived != null || change.currentDigest() == null) {
                if (Objects.equals(current, change.originalDigest()) && !PrimaryLobbyFiles.exists(staged)) {
                    DurableFiles.forceDirectory(primary);
                    DurableFiles.forceDirectory(archive);
                    DurableFiles.forceDirectory(staging);
                    continue;
                }
                if (current != null) throw new IOException("Original terrain restore found changed live terrain " + live);
            } else {
                require(live, change.currentDigest());
            }

            if (change.originalDigest() != null && !Objects.equals(change.originalDigest(), PrimaryLobbyFiles.treeDigest(staged))) {
                FileTreeOps.deleteTree(staged);
                FileTreeOps.copyTree(original, staged, () -> false);
                require(staged, change.originalDigest());
                DurableFiles.forceTree(staged);
            }
            if (archived == null && change.currentDigest() != null) PrimaryLobbyFiles.move(live, saved);
            if (change.originalDigest() != null) PrimaryLobbyFiles.move(staged, live);
            require(live, change.originalDigest());
            require(saved, change.currentDigest());
        }
        PrimaryLobbyJournalStore.write(root.resolve("owner.json"), PrimaryLobbyOwnership.class, owner.decommissioned());
    }

    static void require(Path directory, String expected) throws IOException {
        if (!Objects.equals(expected, PrimaryLobbyFiles.treeDigest(directory))) {
            throw new IOException("Unexpected original terrain restore contents " + directory);
        }
    }
}
