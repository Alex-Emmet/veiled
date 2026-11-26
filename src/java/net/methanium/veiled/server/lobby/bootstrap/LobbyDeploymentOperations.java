package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.SortedPathInventory;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

final class LobbyDeploymentOperations {
    @FunctionalInterface
    interface Recovery<T> {
        void reconcile(Path operation, T intent) throws IOException;
    }

    private LobbyDeploymentOperations() {}

    static <T> Path begin(Path root, UUID operationId, Class<T> type, T intent) throws IOException {
        Path operation = root.resolve(operationId.toString());
        PrimaryLobbyFiles.mkdir(operation);
        write(operation, type, intent);
        return operation;
    }

    static <T> void write(Path operation, Class<T> type, T intent) throws IOException {
        PrimaryLobbyJournalStore.write(operation.resolve("intent.json"), type, intent);
    }

    static void requireOwner(Path operation, UUID owner, UUID expectedOwner, UUID operationId) throws IOException {
        if (!owner.equals(expectedOwner) || !operation.getFileName().toString().equals(operationId.toString())) {
            throw new PrimaryLobbyInstaller.IdentityException("Foreign lobby deployment operation " + operation);
        }
    }

    static <T> void recover(Path root, Class<T> type, IoCancellation cancellation, Recovery<T> recovery) throws IOException {
        PrimaryLobbyFiles.checkDirectories(root);
        if (Files.notExists(root, LinkOption.NOFOLLOW_LINKS)) return;

        try (var inventory = new SortedPathInventory(Comparator.naturalOrder(), cancellation::check)) {
            try (var entries = Files.newDirectoryStream(root)) {
                for (Path entry : entries) inventory.add(entry.getFileName().toString());
            }
            try (var names = inventory.finish()) {
                for (String name; (name = names.next()) != null;) {
                    Path operation = root.resolve(name);
                    cancellation.check();
                    PrimaryLobbyFiles.checkDirectories(operation);
                    Path intent = operation.resolve("intent.json");
                    PrimaryLobbyJournalStore.reconcileSlot(intent, type, true);
                    if (Files.notExists(intent, LinkOption.NOFOLLOW_LINKS)) {
                        try (var children = Files.list(operation)) {
                            if (children.findAny().isEmpty()) continue;
                        }
                        throw new PrimaryLobbyInstaller.IdentityException("Unclassified lobby deployment operation " + operation);
                    }
                    recovery.reconcile(operation, PrimaryLobbyJournalStore.read(intent, type));
                }
            }
        }
    }
}
