package net.methanium.veiled.infrastructure.persistence.h2;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class NativeMigrationPreparationTest {
    @TempDir Path root;

    @Test
    void preparationRetriesAndCancelsWithoutSwitchingTheDefaultStore() throws Exception {
        try (var source = H2SourceDatabase.create(Files.createDirectory(root.resolve("database")), 1)) {
            source.repository().createMap(UUID.randomUUID());
        }
        UUID operation = UUID.randomUUID();
        var prepared = NativeMigrationPreparation.prepare(root, operation, "native-target");
        assertNull(prepared.predecessor().generation());
        assertNull(prepared.predecessor().selectorSha256());
        assertFalse(prepared.predecessor().legacyActivated());
        assertTrue(prepared.predecessor().importedMaps().isEmpty());
        assertEquals(prepared, NativeMigrationPreparation.prepare(root, operation, "native-target"));
        assertThrows(IOException.class, () -> PathSourceStorage.open(root, 1, 1));
        assertFalse(Files.exists(root.resolve("selected.json")));
        assertFalse(Files.exists(root.resolve("generations")));
        assertThrows(IOException.class, () -> NativeMigrationPreparation.cancel(root, UUID.randomUUID()));
        NativeMigrationPreparation.cancel(root, operation);
        var opened = PathSourceStorage.open(root, 1, 1);
        opened.close().join();
    }

    @Test
    void activationPreservesRowsAndResumesAfterTheSelectorWasWritten() throws Exception {
        var sourceDir = Files.createDirectory(root.resolve("database"));
        UUID map = UUID.randomUUID();
        net.methanium.veiled.map.persistence.PathSourceRepository.Revision head;
        try (var source = H2SourceDatabase.create(sourceDir, 1)) {
            head = source.repository().createMap(map);
        }
        UUID operation = UUID.randomUUID();
        NativeMigrationPreparation.prepare(root, operation, "native-target");
        var predecessor = net.methanium.veiled.hosting.catalogue.archive.PackageHashes.sha256(sourceDir.resolve("map-source.mv.db"));
        Path partial = Files.createDirectories(root.resolve("generations/.native-" + operation));
        Files.createLink(partial.resolve(NativeMigrationPreparation.INTENT), root.resolve(NativeMigrationPreparation.INTENT));
        Files.writeString(partial.resolve("interrupted-copy"), "partial bytes");
        var selected = NativeGenerationMigration.activate(root, operation);
        assertEquals(3, selected.version());
        assertEquals(predecessor, net.methanium.veiled.hosting.catalogue.archive.PackageHashes.sha256(sourceDir.resolve("map-source.mv.db")));
        assertEquals(selected, NativeGenerationMigration.activate(root, operation));

        Path target = root.resolve("generations/native-target");
        Files.copy(target.resolve(NativeMigrationPreparation.INTENT), root.resolve(NativeMigrationPreparation.INTENT));
        assertThrows(IOException.class, () -> PathSourceStorage.open(root, 1, 1));
        assertEquals(selected, NativeGenerationMigration.activate(root, operation));
        var reopened = PathSourceStorage.open(root, 1, 1);
        try {
            assertFalse(reopened.activated());
        } finally {
            reopened.close().join();
        }
        try (var database = H2SourceDatabase.open(target.resolve("database"), 1)) {
            assertEquals(head, database.repository().draftHead(map));
            assertEquals(operation, database.nativeGeneration().operation());
        }
    }

    @Test
    void corruptionOfAReachableBlobBlocksTheSwitchUntilTheSameOperationCanRetry() throws Exception {
        var sourceDir = Files.createDirectory(root.resolve("database"));
        var blob = H2PublicationRepositoryTest.blob("retained payload");
        var encoded = Files.writeString(root.resolve("encoded"), "retained payload");
        try (var source = H2SourceDatabase.create(sourceDir, 1)) {
            source.publications().storeRetained(H2PublicationRepository.RootKind.EXPORT, UUID.randomUUID(), blob, encoded);
        }
        var sourceBlob = new PublicationFiles(sourceDir.resolve("publication-blobs")).path(blob.digest());
        UUID operation = UUID.randomUUID();
        NativeMigrationPreparation.prepare(root, operation, "native-target");
        Files.writeString(sourceBlob, "corrupt payload!");
        assertThrows(IOException.class, () -> NativeGenerationMigration.activate(root, operation));
        assertFalse(Files.exists(root.resolve("selected.json")));
        assertTrue(Files.exists(root.resolve(NativeMigrationPreparation.INTENT)));

        Files.writeString(sourceBlob, "retained payload");
        NativeGenerationMigration.activate(root, operation);
        try (var target = H2SourceDatabase.open(root.resolve("generations/native-target/database"), 1);
                var data = target.publications().open(blob)) {
            assertArrayEquals(Files.readAllBytes(encoded), data.readAllBytes());
        }
    }

    @Test
    void refusesCancellationAfterTheSourceOrSelectorChanges() throws Exception {
        try (var source = H2SourceDatabase.create(Files.createDirectory(root.resolve("database")), 1)) {}
        UUID operation = UUID.randomUUID();
        NativeMigrationPreparation.prepare(root, operation, "native-target");
        Path selector = root.resolve("selected.json");
        Files.writeString(selector, "{}");
        assertThrows(IOException.class, () -> NativeMigrationPreparation.cancel(root, operation));
        Files.delete(selector);
        Files.write(root.resolve("database/map-source.mv.db"), new byte[]{0}, java.nio.file.StandardOpenOption.APPEND);
        assertThrows(IOException.class, () -> NativeMigrationPreparation.prepare(root, operation, "native-target"));
        assertThrows(IOException.class, () -> NativeMigrationPreparation.cancel(root, operation));
        assertTrue(Files.exists(root.resolve("native-migration-intent.json")));
    }

    @Test
    void incompleteIntentBlocksStartupBeforeItCreatesADefaultDatabase() throws Exception {
        Files.writeString(root.resolve("native-migration-intent.json"), "{");
        assertThrows(IOException.class, () -> PathSourceStorage.open(root, 1, 1));
        assertFalse(Files.exists(root.resolve("database")));
    }

    @Test
    void preparationRequiresTheOfflineOwnerAndAnExistingStrictSource() throws Exception {
        assertThrows(IOException.class, () -> NativeMigrationPreparation.prepare(root, UUID.randomUUID(), "native-target"));
        assertFalse(Files.exists(root.resolve("native-migration-intent.json")));
        var opened = PathSourceStorage.open(root, 1, 1);
        try {
            assertThrows(IOException.class, () -> NativeMigrationPreparation.prepare(root, UUID.randomUUID(), "native-target"));
        } finally {
            opened.close().join();
        }
    }
}
