package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyInstallerTest.stabilize;
import static net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyTransactionRecord.CleanupState.CLEANUP_COMPLETE;
import static net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyTransactionRecord.CleanupState.CLEANUP_INTENT;
import static org.junit.jupiter.api.Assertions.*;

class PrimaryLobbyRetentionTest {
    @TempDir Path temporary;

    @Test
    void interruptedCleanupRetriesWithoutLosingMigrationBackup() throws IOException {
        var fixture = PrimaryLobbyFixture.create(temporary);
        Path backup = PrimaryLobbyOwnership.enrollOffline(fixture.save(), fixture.save());
        try (var installer = fixture.installer()) {
            installer.install("first");
        }
        Path previous;
        try (var installer = fixture.installer(name -> {
            if (name.equals("cleanup-stable-backup")) throw new IOException("interrupted cleanup");
        })) {
            var second = installer.install("second");
            previous = PrimaryLobbyOwnership.directory(fixture.save()).resolve("transactions")
                .resolve(second.receipt().installationId().toString()).resolve("backup/region/r.0.0.mca");
            assertNotNull(stabilize(installer, second).cleanupFailure());
            assertEquals("first", Files.readString(previous));
        }
        try (var installer = fixture.installer()) {
            installer.recover();
        }
        assertFalse(Files.exists(previous));
        assertEquals("original", Files.readString(backup.resolve("region/original.mca")));
    }

    @Tag("large-fixture")
    @Test
    void interruptedQuarantineDeletionValidatesTheRemainingInventory() throws IOException {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
        installStableFirst(fixture);
        for (int region = 1; region <= 2_050; region++) {
            Files.writeString(fixture.save().resolve("region/r." + region + ".0.mca"), "first");
        }

        var cleanup = interruptCleanup(fixture, "after-cleanup-delete");
        var transaction = cleanup.directory();
        assertEquals(CLEANUP_INTENT, cleanup.state());
        Path quarantine = transaction.resolve("quarantine");
        Path inventory = transaction.resolve(LobbyQuarantineInventory.FILE);
        var intent = PrimaryLobbyJournalStore.read(transaction.resolve("cleanup.json"), PrimaryLobbyRetention.CleanupIntent.class);
        assertTrue(intent.deleting());
        assertNull(intent.entries());
        assertTrue(intent.seal().rows() > 2_048);
        assertTrue(Files.size(transaction.resolve("cleanup.json")) < 1_024);

        Path unexpected = Files.writeString(quarantine.resolve("unknown"), "unowned");
        recover(fixture);
        assertEquals("unowned", Files.readString(unexpected));
        assertEquals(CLEANUP_INTENT, cleanup.state());
        Files.delete(unexpected);

        long length = Files.size(inventory);
        Files.writeString(inventory, "corrupt", StandardOpenOption.APPEND);
        recover(fixture);
        assertTrue(Files.isDirectory(quarantine));
        assertEquals(CLEANUP_INTENT, cleanup.state());
        try (var channel = FileChannel.open(inventory, StandardOpenOption.WRITE)) {
            channel.truncate(length);
        }

        finishCleanup(fixture, cleanup);
        assertFalse(Files.exists(quarantine));
        assertFalse(Files.exists(inventory));
        var root = PrimaryLobbyOwnership.directory(fixture.save());
        assertEquals("original", Files.readString(root.resolve("migration-original/region/original.mca")));
    }

    @Test
    void legacyCleanupIntentMigratesAfterAPayloadHasMoved() throws IOException {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
        installStableFirst(fixture);

        var cleanup = interruptCleanup(fixture, "after-quarantine-backup");
        var transaction = cleanup.directory();
        var quarantine = transaction.resolve("quarantine");
        assertTrue(Files.isDirectory(quarantine.resolve("backup")));
        var entries = new java.util.ArrayList<LobbyQuarantineInventory.Entry>();
        for (String payload : List.of("backup", "discarded", "staging", "move-probe")) {
            Path base = Files.exists(quarantine.resolve(payload)) ? quarantine : transaction;
            if (!Files.exists(base.resolve(payload))) continue;

            try (var walk = Files.walk(base.resolve(payload))) {
                for (Path path : walk.sorted().toList()) {
                    String relative = base.relativize(path).toString().replace(java.io.File.separatorChar, '/');
                    var entry = Files.isDirectory(path)
                        ? new LobbyQuarantineInventory.Entry(relative, true, 0, null)
                        : new LobbyQuarantineInventory.Entry(relative, false, Files.size(path), LobbyCopyPlan.digest(path, new IoCancellation()));
                    entries.add(entry);
                }
            }
        }
        var legacy = new PrimaryLobbyRetention.CleanupIntent(cleanup.owner().ownerId(), cleanup.installation(), false, entries, null);
        Path intent = transaction.resolve("cleanup.json");
        PrimaryLobbyJournalStore.write(intent, PrimaryLobbyRetention.CleanupIntent.class, legacy);
        Files.delete(transaction.resolve(LobbyQuarantineInventory.FILE));

        finishCleanup(fixture, cleanup);
        var migrated = PrimaryLobbyJournalStore.read(intent, PrimaryLobbyRetention.CleanupIntent.class);
        assertEquals(entries.size(), migrated.seal().rows());
        assertNull(migrated.entries());
        assertFalse(Files.exists(quarantine));
    }

    @Test
    void retainedBundleCollectionKeepsReadersAndValidatesInterruptedDeletion() throws Exception {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
        var root = PrimaryLobbyOwnership.directory(fixture.save());
        Path firstBundle;
        Path archive;
        try (var installer = fixture.interruptedAt("bundle-collection-after-delete")) {
            var first = installer.install("first");
            assertNull(stabilize(installer, first).cleanupFailure());
            firstBundle = root.resolve("bundles").resolve(first.receipt().identity().releaseManifestSha256());
            InstalledLobby second;
            try (var reader = first.assets().retain()) {
                second = installer.install("second");
                assertNull(stabilize(installer, second).cleanupFailure());
                assertTrue(Files.isDirectory(firstBundle));
            }
            assertNotNull(stabilize(installer, second).cleanupFailure());
            assertFalse(Files.exists(firstBundle));
        }
        try (var operations = Files.list(root.resolve("bundle-collection"))) {
            var operation = operations.findFirst().orElseThrow();
            archive = operation.resolve("bundle");
            var intent = PrimaryLobbyJournalStore.read(operation.resolve("intent.json"), LobbyBundleCollection.Intent.class);
            assertEquals(LobbyBundleCollection.Phase.DELETE, intent.phase());
            assertNotNull(intent.seal());
        }

        Path unexpected = Files.writeString(archive.resolve("unknown"), "unowned");
        recover(fixture);
        assertEquals("unowned", Files.readString(unexpected));
        Files.delete(unexpected);

        recover(fixture);
        assertFalse(Files.exists(archive));
        assertFalse(Files.exists(archive.resolveSibling(LobbyQuarantineInventory.FILE)));
        assertFalse(Files.exists(firstBundle));
    }

    private static void installStableFirst(PrimaryLobbyFixture fixture) throws IOException {
        try (var installer = fixture.installer()) {
            assertNull(stabilize(installer, installer.install("first")).cleanupFailure());
        }
    }

    private static InterruptedCleanup interruptCleanup(PrimaryLobbyFixture fixture, String checkpoint) throws IOException {
        UUID installation;
        try (var installer = fixture.interruptedAt(checkpoint)) {
            var promotion = stabilize(installer, installer.install("second"));
            assertNotNull(promotion.cleanupFailure());
            installation = promotion.receipt().installationId();
        }
        var store = new PrimaryLobbyJournalStore(PrimaryLobbyOwnership.directory(fixture.save()));
        return new InterruptedCleanup(store, PrimaryLobbyOwnership.require(fixture.save()), installation);
    }

    private static void finishCleanup(PrimaryLobbyFixture fixture, InterruptedCleanup cleanup) throws IOException {
        recover(fixture);
        assertEquals(CLEANUP_COMPLETE, cleanup.state());
    }

    private static void recover(PrimaryLobbyFixture fixture) throws IOException {
        try (var installer = fixture.installer()) {
            installer.recover();
        }
    }

    private record InterruptedCleanup(PrimaryLobbyJournalStore store, PrimaryLobbyOwnership owner, UUID installation) {
        Path directory() {
            return store.transactionPath(installation).getParent();
        }

        PrimaryLobbyTransactionRecord.CleanupState state() throws IOException {
            return store.transaction(owner, installation).cleanupState();
        }
    }
}
