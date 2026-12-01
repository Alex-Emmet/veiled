package net.methanium.veiled.infrastructure.persistence;

import java.io.IOException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.map.model.MapIds;
import net.methanium.veiled.map.persistence.MapSaveTransaction.NativeCheckpoint;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;

public final class DraftCheckpointStaging {
    private static final String OWNER = "owner.json";
    private static final String CHECKPOINT = "checkpoint.json";

    public interface Reconcile {
        void run(String name, NativeCheckpoint checkpoint) throws IOException;
    }

    private record Owner(String name, Revision expected, UUID operation) {}
    private final Path root;
    private final Set<Path> active = new HashSet<>();

    public DraftCheckpointStaging(Path root) {
        this.root = root;
    }

    public synchronized Path begin(String name, Revision expected, UUID operation) throws IOException {
        requireDirectory(root);
        DurableFiles.createDirectories(root);
        var directory = Files.createTempDirectory(root, "checkpoint-");
        try {
            write(directory.resolve(OWNER), new Owner(name, expected, operation));
            active.add(directory);
            return directory;
        } catch (IOException | RuntimeException failure) {
            ResourceCleanup.closeAfterFailure(() -> remove(directory), failure);
            throw failure;
        }
    }

    public void seal(Path directory, NativeCheckpoint checkpoint) throws IOException {
        write(directory.resolve(CHECKPOINT), checkpoint);
    }

    public synchronized void finished(Path directory) {
        active.remove(directory);
    }

    public void requireOwner(String name, NativeCheckpoint expected) throws IOException {
        requireDirectory(root);
        var directory = root.resolve(expected.stagingDirectory());
        requireDirectory(directory);
        var marker = directory.resolve(OWNER);
        if (Files.notExists(marker, LinkOption.NOFOLLOW_LINKS)) return;
        var owner = read(marker, Owner.class);
        if (!new Owner(name, expected.expected(), expected.operation()).equals(owner)) {
            throw new IOException("Native checkpoint staging belongs to another operation: " + directory);
        }
        var checkpoint = directory.resolve(CHECKPOINT);
        if (Files.notExists(checkpoint, LinkOption.NOFOLLOW_LINKS)) {
            try (var entries = Files.newDirectoryStream(directory, entry -> !entry.equals(marker))) {
                if (!entries.iterator().hasNext()) return;
            }
        } else if (expected.equals(read(checkpoint, NativeCheckpoint.class))) return;
        throw new IOException("Native checkpoint staging does not match the journal: " + directory);
    }

    public void remove(Path directory) throws IOException {
        try (var entries = Files.newDirectoryStream(directory)) {
            for (var entry : entries) {
                var name = entry.getFileName().toString();
                if (name.equals(OWNER) || name.equals(CHECKPOINT)) continue;
                FileTreeOps.deleteTree(entry);
                if (!Files.notExists(entry, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("Could not remove native checkpoint staging payload " + entry);
                }
            }
        }
        DurableFiles.forceDirectory(directory);
        Files.deleteIfExists(directory.resolve(CHECKPOINT));
        Files.deleteIfExists(directory.resolve(OWNER));
        Files.delete(directory);
        DurableFiles.forceDirectory(root);
    }

    public void remove(NativeCheckpoint checkpoint) throws IOException {
        var directory = root.resolve(checkpoint.stagingDirectory());
        if (Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) remove(directory);
    }

    public synchronized void reconcileOrphans(Set<String> journalStages, BiPredicate<String, Revision> selected, Reconcile reconcile) {
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return;
        try (var directories = Files.newDirectoryStream(root, "checkpoint-*")) {
            for (var directory : directories) {
                String stage = directory.getFileName().toString();
                if (active.contains(directory) || journalStages.contains(stage) || !stage.matches("checkpoint-[0-9]+")
                        || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) continue;
                try {
                    var marker = directory.resolve(OWNER);
                    if (Files.notExists(marker, LinkOption.NOFOLLOW_LINKS)) {
                        removeEmptyDirectory(directory);
                        continue;
                    }
                    var owner = read(marker, Owner.class);
                    if (!MapIds.valid(owner.name()) || !selected.test(owner.name(), owner.expected()))
                        throw new IOException("Native checkpoint source is not selected");
                    var evidence = directory.resolve(CHECKPOINT);
                    if (Files.notExists(evidence, LinkOption.NOFOLLOW_LINKS)) {
                        remove(directory);
                    } else {
                        var checkpoint = read(evidence, NativeCheckpoint.class);
                        if (!stage.equals(checkpoint.stagingDirectory())
                                || !owner.expected().equals(checkpoint.expected()) || !owner.operation().equals(checkpoint.operation())) {
                            throw new IOException("Native checkpoint staging evidence belongs to another operation");
                        }
                        reconcile.run(owner.name(), checkpoint);
                    }
                } catch (IOException | RuntimeException failure) {
                    Veiled.LOGGER.warn("Could not reconcile native checkpoint staging {}", directory, failure);
                }
            }
        } catch (IOException failure) {
            Veiled.LOGGER.warn("Could not inspect native checkpoint staging {}", root, failure);
        }
    }

    private void removeEmptyDirectory(Path directory) throws IOException {
        try {
            if (Files.deleteIfExists(directory)) DurableFiles.forceDirectory(root);
        } catch (DirectoryNotEmptyException pendingEvidence) {
            // An unrecognized payload must stay available for inspection.
        }
    }

    private static void write(Path path, Object value) throws IOException {
        DurableFiles.writeUtf8(path, StrictJson.GSON.toJson(value));
    }

    private static <T> T read(Path path, Class<T> type) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing native checkpoint staging evidence");
        return StrictJson.decode(StrictJson.read(path, 4096), type);
    }

    private static void requireDirectory(Path path) throws IOException {
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Invalid native checkpoint staging directory: " + path);
    }
}
