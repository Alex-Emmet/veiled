package net.methanium.veiled.infrastructure.persistence.h2;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.sql.SQLException;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;

final class NativeGenerationMigration {
    static final int SELECTOR_VERSION = 3;
    private static final String RECEIPT = "native-migration-receipt.json";
    private static final String PREDECESSOR_SELECTOR = "predecessor-selector.json";
    private static final String BLOB_INVENTORY = "native-blobs.bin";
    private static final String SOURCE_DATA = "map-source.mv.db";
    private static final String OWNER_MARKER = ".veiled-h2-source";

    record Receipt(UUID operation, String generation, String intentSha256, String databaseSha256, String inventorySha256,
                   String implementationSha256, StagedPathSourceImport.Engine engine) {}
    record Committed(NativeMigrationPreparation.Intent intent, Receipt receipt, Path generation) {}

    static PathSourceStorage.Selection activate(Path directory, UUID operation) throws IOException, SQLException {
        Path root = directory.toRealPath();
        Path pending = root.resolve(NativeMigrationPreparation.INTENT);
        try (var owner = SourceGenerationActivation.lock(root.resolve(".owner-lock"))) {
            if (Files.notExists(pending, NOFOLLOW_LINKS)) {
                var selected = readSelector(root.resolve("selected.json"));
                if (!committed(root, selected).receipt().operation().equals(operation))
                    throw new IOException("No native migration intent matches this operation");
                return selected;
            }
            var intent = NativeMigrationPreparation.read(pending);
            if (!intent.operation().equals(operation)) throw new IOException("Native migration operation differs");
            String intentSha = PackageHashes.sha256(pending);
            Path generations = root.resolve("generations");
            DurableFiles.createDirectories(generations);
            if (!Files.isDirectory(generations, NOFOLLOW_LINKS)) throw new IOException("Invalid generations directory");
            Path target = generations.resolve(intent.target());
            Path selector = root.resolve("selected.json");

            if (Files.notExists(target, NOFOLLOW_LINKS)) {
                NativeMigrationPreparation.requireUnchanged(root, intent);
                stage(root, generations, pending, intent, intentSha, target);
            }
            target = SourceGenerationActivation.generation(root, intent.target());
            var selected = new PathSourceStorage.Selection(SELECTOR_VERSION, intent.target(),
                hashFile(target.resolve(RECEIPT)));
            var committed = committed(root, selected);
            if (!committed.receipt().intentSha256().equals(intentSha))
                throw new IOException("Native target belongs to another migration intent");
            Path database = target.resolve("database");
            if (!Files.isDirectory(database, NOFOLLOW_LINKS)
                    || !committed.receipt().databaseSha256().equals(hashFile(database.resolve(SOURCE_DATA))))
                throw new IOException("Verified native target database changed before activation");
            verifyInventory(committed);
            DurableFiles.forceDirectory(generations);
            if (!alreadySelected(selector, selected)) {
                NativeMigrationPreparation.requireUnchanged(root, intent);
                writeAtomic(selector, selected);
            }
            Files.delete(pending);
            DurableFiles.forceDirectory(root);
            return selected;
        }
    }

    private static void stage(Path root, Path generations, Path pending, NativeMigrationPreparation.Intent intent,
            String intentSha, Path target) throws IOException, SQLException {
        Path staging = stagingPath(generations, intent);
        Path stagedIntent = clearStaging(staging, intentSha);
        if (stagedIntent == null) {
            Files.createDirectory(staging);
            stagedIntent = staging.resolve(NativeMigrationPreparation.INTENT);
        }
        if (Files.notExists(stagedIntent, NOFOLLOW_LINKS)) Files.createLink(stagedIntent, pending);
        DurableFiles.forceFile(stagedIntent);
        DurableFiles.forceDirectory(staging);
        DurableFiles.forceDirectory(generations);

        var predecessor = intent.predecessor();
        if (predecessor.legacyActivated()) Files.copy(root.resolve("selected.json"), staging.resolve(PREDECESSOR_SELECTOR), NOFOLLOW_LINKS);
        Path source = NativeMigrationPreparation.database(root, predecessor.generation());
        Path database = staging.resolve("database");
        try (var ignored = SourceGenerationActivation.lock(source.resolve(OWNER_MARKER))) {
            copyDatabaseTree(source, database);
        }
        if (!predecessor.databaseSha256().equals(hashFile(database.resolve(SOURCE_DATA))))
            throw new IOException("Native database copy differs from its predecessor");

        var identity = new NativeGenerationSchema.Identity(intent.operation(), intentSha);
        try (var staged = H2SourceDatabase.openForRestore(database)) {
            if (staged.nativeGeneration() != null || !predecessor.engine().equals(StagedPathSourceImport.databaseIdentity(staged)))
                throw new IOException("No registered native migration for this predecessor");
            staged.verifyNativeMigrationSource();
            staged.read(connection -> {
                NativeGenerationSchema.install(connection, identity);
                return null;
            });
        }
        try (var staged = H2SourceDatabase.openForRestore(database)) {
            if (!identity.equals(staged.nativeGeneration()) || !predecessor.engine().equals(StagedPathSourceImport.databaseIdentity(staged)))
                throw new IOException("Native target failed strict reopen");
            if (predecessor.legacyActivated()) {
                var legacy = readSelector(staging.resolve(PREDECESSOR_SELECTOR));
                PathSourceStorage.verifyMigrationPredecessor(root, legacy, staged, predecessor.importedMaps());
            }
            sealInventory(staged, database, staging.resolve(BLOB_INVENTORY));
        }
        var receipt = new Receipt(intent.operation(), intent.target(), intentSha, hashFile(database.resolve(SOURCE_DATA)),
            hashFile(staging.resolve(BLOB_INVENTORY)), NativeGenerationSchema.IMPLEMENTATION, predecessor.engine());
        writeAtomic(staging.resolve(RECEIPT), receipt);
        commitStagedGeneration(staging, target);
    }

    static void commitStagedGeneration(Path staging, Path target) throws IOException {
        DurableFiles.forceTree(staging);
        Files.move(staging, target, ATOMIC_MOVE);
        DurableFiles.forceDirectory(target.getParent());
    }

    static void discardStaging(Path root, NativeMigrationPreparation.Intent intent, Path pending) throws IOException {
        Path staging = stagingPath(root.resolve("generations"), intent);
        var marker = clearStaging(staging, hashFile(pending));
        if (marker != null) {
            Files.deleteIfExists(marker);
            Files.delete(staging);
            DurableFiles.forceDirectory(staging.getParent());
        }
    }

    private static Path stagingPath(Path generations, NativeMigrationPreparation.Intent intent) {
        return generations.resolve(".native-" + intent.operation());
    }

    private static Path clearStaging(Path staging, String intentSha) throws IOException {
        if (Files.notExists(staging, NOFOLLOW_LINKS)) return null;
        if (!Files.isDirectory(staging, NOFOLLOW_LINKS)) throw new IOException("Invalid native staging path");
        Path marker = staging.resolve(NativeMigrationPreparation.INTENT);
        boolean owned = !Files.notExists(marker, NOFOLLOW_LINKS);
        if (owned && !intentSha.equals(hashFile(marker))) throw new IOException("Native staging belongs to another migration intent");
        try (var files = Files.newDirectoryStream(staging)) {
            for (var child : files) {
                if (child.equals(marker)) continue;
                if (!owned) throw new IOException("Unowned native staging directory");
                FileTreeOps.deleteTree(child);
            }
        }
        return marker;
    }

    static void copyDatabaseTree(Path source, Path target) throws IOException {
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) throws IOException {
                checkInterrupted();
                Files.createDirectory(target.resolve(source.relativize(directory)));
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path path, BasicFileAttributes attributes) throws IOException {
                checkInterrupted();
                if (!attributes.isRegularFile()) throw new IOException("Unexpected native source file " + path);
                var copy = target.resolve(source.relativize(path));
                Files.copy(path, copy, NOFOLLOW_LINKS);
                if (!hashFile(path).equals(hashFile(copy))) throw new IOException("Native source file changed during copy");
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void sealInventory(H2SourceDatabase staged, Path database, Path inventory) throws IOException, SQLException {
        var connection = staged.acquire(false);
        try (connection; var output = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(inventory)))) {
            var files = new PublicationFiles(database.resolve("publication-blobs"));
            net.methanium.veiled.map.publication.PublicationRepository.Digest after = null;
            while (true) {
                checkInterrupted();
                var page = PublicationBlobReferences.reachablePage(connection, after, 128);
                if (page.isEmpty()) break;
                for (var blob : page) {
                    PublicationFiles.verify(files.path(blob.digest()), blob);
                    PublicationBackup.writeBlob(output, blob);
                }
                after = page.getLast().digest();
            }
            output.writeUTF("");
        } finally {
            staged.release(false);
        }
    }

    private static void verifyInventory(Committed committed) throws IOException {
        Path inventory = committed.generation().resolve(BLOB_INVENTORY);
        if (!committed.receipt().inventorySha256().equals(hashFile(inventory)))
            throw new IOException("Native blob inventory changed before activation");
        var files = new PublicationFiles(committed.generation().resolve("database/publication-blobs"));
        try (var input = new DataInputStream(new BufferedInputStream(Files.newInputStream(inventory, NOFOLLOW_LINKS)))) {
            for (String digest; !(digest = input.readUTF()).isEmpty();) {
                checkInterrupted();
                var id = new net.methanium.veiled.map.publication.PublicationRepository.Digest(digest);
                var blob = new net.methanium.veiled.map.publication.PublicationRepository.Blob(id, input.readLong(), input.readUTF());
                PublicationFiles.verify(files.path(id), blob);
            }
            if (input.read() != -1) throw new IOException("Unexpected native blob inventory data");
        }
    }

    static Committed committed(Path root, PathSourceStorage.Selection selector) throws IOException {
        if (selector.version() != SELECTOR_VERSION) throw new IOException("Expected a native generation selector");
        Path generation = SourceGenerationActivation.generation(root, selector.generation());
        Path evidence = generation.resolve(RECEIPT);
        if (!hashFile(evidence).equals(selector.verificationSha256())) throw new IOException("Native selector receipt differs");
        var receipt = StrictJson.decode(StrictJson.read(evidence, PathSourceStorage.MAX_SELECTION_BYTES), Receipt.class);
        var captured = generation.resolve(NativeMigrationPreparation.INTENT);
        String intentSha = hashFile(captured);
        var intent = NativeMigrationPreparation.read(captured);
        if (!intentSha.equals(receipt.intentSha256()) || !intent.operation().equals(receipt.operation())
                || !selector.generation().equals(intent.target()) || !intent.target().equals(receipt.generation())
                || !NativeGenerationSchema.IMPLEMENTATION.equals(receipt.implementationSha256())
                || !intent.predecessor().engine().equals(receipt.engine()))
            throw new IOException("Native generation evidence disagrees");
        return new Committed(intent, receipt, generation);
    }

    static PathSourceStorage.Selection legacyPredecessor(Committed committed) throws IOException {
        var predecessor = committed.intent().predecessor();
        if (!predecessor.legacyActivated()) return null;
        var path = committed.generation().resolve(PREDECESSOR_SELECTOR);
        if (!hashFile(path).equals(predecessor.selectorSha256())) throw new IOException("Native predecessor selector differs");
        var selector = readSelector(path);
        if (selector.version() != 2 || !selector.generation().equals(predecessor.generation()))
            throw new IOException("Native predecessor generation differs");
        return selector;
    }

    private static boolean alreadySelected(Path path, PathSourceStorage.Selection selector) throws IOException {
        return !Files.notExists(path, NOFOLLOW_LINKS) && selector.equals(readSelector(path));
    }

    private static PathSourceStorage.Selection readSelector(Path path) throws IOException {
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) throw new IOException("Missing source selector");
        return StrictJson.decode(StrictJson.read(path, PathSourceStorage.MAX_SELECTION_BYTES), PathSourceStorage.Selection.class);
    }

    private static void writeAtomic(Path path, Object data) throws IOException {
        Path temporary = Files.createTempFile(path.getParent(), ".native-migration-", ".tmp");
        try {
            Files.writeString(temporary, StrictJson.GSON.toJson(data) + "\n");
            DurableFiles.forceFile(temporary);
            Files.move(temporary, path, ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            DurableFiles.forceDirectory(path.getParent());
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static String hashFile(Path path) throws IOException {
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) throw new IOException("Missing native migration file " + path);
        try (var input = Files.newInputStream(path, NOFOLLOW_LINKS)) {
            return PackageHashes.inspect(input, NativeGenerationMigration::checkInterrupted).sha256();
        }
    }

    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Native storage migration interrupted");
    }

    private NativeGenerationMigration() {}
}
