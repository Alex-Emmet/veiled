package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

final class PrimaryLobbyCapacityException extends IOException {
    private PrimaryLobbyCapacityException(int occupied, String evidence) {
        super("Primary lobby deployment index is full (" + occupied + " transactions, " + evidence
            + "). Run the stopped-save inspect-abandoned command before attempting another installation.");
    }

    static PrimaryLobbyCapacityException report(Path root, PrimaryLobbyTransactionIndex index, IoCancellation cancellation) {
        int occupied = index.knownInstallationIds().size();
        try {
            long bytes = 0;
            for (String name : List.of("transactions", "bundles", "bundle-operations")) {
                Path directory = root.resolve(name);
                if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) continue;

                PrimaryLobbyFiles.checkDirectories(directory);
                try (var files = Files.walk(directory)) {
                    var paths = files.iterator();
                    while (paths.hasNext()) {
                        cancellation.check();
                        var attributes = Files.readAttributes(paths.next(), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                        if (attributes.isRegularFile()) bytes = Math.addExact(bytes, attributes.size());
                    }
                }
            }
            var operations = new ArrayList<String>();
            LobbyDeploymentOperations.recover(root.resolve("bundle-operations"), BundleRepairIntent.class, cancellation,
                (path, intent) -> {
                    if (intent.phase() != BundleRepairIntent.Phase.COMPLETE) operations.add(intent.operationId().toString());
                });
            return new PrimaryLobbyCapacityException(occupied, bytes + " retained bytes, pending bundle operations " + operations);
        } catch (IOException | UncheckedIOException | ArithmeticException failure) {
            var capacity = new PrimaryLobbyCapacityException(occupied, "retained storage evidence unavailable");
            capacity.addSuppressed(failure);
            return capacity;
        }
    }
}
