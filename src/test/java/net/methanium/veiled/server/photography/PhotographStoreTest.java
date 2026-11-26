package net.methanium.veiled.server.photography;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import net.methanium.veiled.game.items.photography.FilmState;
import net.methanium.veiled.infrastructure.persistence.h2.H2SourceDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PhotographStoreTest {
    @TempDir Path directory;
    private H2SourceDatabase database;
    private Path databaseDirectory;
    private final UUID match = UUID.randomUUID();
    private final UUID photographer = UUID.randomUUID();

    @BeforeEach
    void open() throws Exception {
        databaseDirectory = Files.createDirectory(directory.resolve("database"));
        database = H2SourceDatabase.create(databaseDirectory, 2);
    }

    @AfterEach
    void close() throws Exception {
        database.close();
    }

    private PhotographStore store() {
        return new PhotographStore(database.publications().photographs(), match);
    }

    private Path object(String hash) {
        return databaseDirectory.resolve("publication-blobs/objects").resolve(hash);
    }

    @Test
    void leasedReadRejectsModifiedContentAndReturnsDetachedBytes() throws Exception {
        var photo = UUID.randomUUID();
        byte[] content = jpeg();
        var store = store();
        var stored = store.persist(photo, photographer, content, FilmState.Type.COLOR);
        var hash = stored.contentHash();
        var target = object(hash);
        var workers = new ArrayDeque<Runnable>();
        var lease = new PhotoStorageLease(store, () -> 0L, workers::addLast);
        var detached = new AtomicReference<byte[]>();
        var failure = new AtomicReference<Throwable>();

        lease.readAsync(photo, hash, (value, error) -> detached.set(value));
        workers.removeFirst().run();
        Files.write(target, new byte[] {4, 5, 6});
        lease.readAsync(photo, hash, (value, error) -> failure.set(error));
        workers.removeFirst().run();
        assertNull(detached.get());
        lease.drain(() -> null);

        assertInstanceOf(IOException.class, failure.get());
        assertArrayEquals(content, detached.get());
        assertTrue(lease.cleanupWhenIdle());
        assertFalse(Files.exists(target));
    }

    @Test
    void readyUploadsKeepTheirTickWhenTheOptionalDeadlineHasPassed() throws IOException {
        var workers = new ArrayDeque<Runnable>();
        var time = new AtomicLong();
        var expire = new AtomicBoolean();
        var lease = new PhotoStorageLease(store(),
            () -> expire.get() ? time.getAndAdd(2_000_000) : time.get(), workers::addLast);
        var photo = UUID.randomUUID();
        byte[] image = jpeg();
        var order = new ArrayList<String>();
        lease.readAsync(photo, "", (value, failure) -> order.add("read"));
        lease.write(photo, photographer, image, FilmState.Type.COLOR, (value, failure) -> {
            order.add("upload");
            workers.removeFirst().run();
        });
        lease.write(photo, photographer, image, FilmState.Type.COLOR, (value, failure) -> order.add("late upload"));
        workers.removeFirst().run();
        workers.removeFirst().run();

        expire.set(true);
        lease.drain(() -> null);
        assertEquals(List.of("upload"), order);

        expire.set(false);
        lease.drain(() -> null);
        assertEquals(List.of("upload", "late upload", "read"), order);
    }

    @Test
    void queuedCompletionsKeepTheirAdmissionSlotsUntilDrainedOrDetached() throws IOException {
        var workers = new ArrayDeque<Runnable>();
        var lease = new PhotoStorageLease(store(), () -> 0L, workers::addLast);
        var photo = UUID.randomUUID();
        var delivered = new AtomicInteger();
        for (int i = 0; i < 18; i++) {
            lease.readAsync(photo, "", (value, failure) -> delivered.incrementAndGet());
            workers.removeFirst().run();
        }
        assertThrows(RejectedExecutionException.class, () -> lease.readAsync(photo, "", (value, failure) -> {}));

        lease.drain(() -> null);
        assertEquals(7, delivered.get());
        lease.readAsync(photo, "", (value, failure) -> delivered.incrementAndGet());
        assertFalse(lease.cleanupWhenIdle());
        workers.removeFirst().run();
        lease.drain(() -> null);

        assertEquals(7, delivered.get());
        assertTrue(lease.cleanupWhenIdle());
    }

    @Test
    void readsAndCleanupEachGetTurnsAndRejectedDeletesRetry() {
        var workers = new ArrayDeque<Runnable>();
        var reject = new AtomicBoolean();
        var lease = new PhotoStorageLease(store(), () -> 0L, task -> {
            if (reject.getAndSet(false)) throw new RejectedExecutionException();
            workers.addLast(task);
        });
        var discarded = new ArrayDeque<UUID>();
        var photo = UUID.randomUUID();
        var delivered = new AtomicInteger();
        for (int i = 0; i < 8; i++) {
            discarded.add(UUID.randomUUID());
            lease.readAsync(photo, "", (value, failure) -> delivered.incrementAndGet());
            workers.removeFirst().run();
        }

        reject.set(true);
        lease.drain(discarded::pollFirst);
        assertEquals(7, delivered.get());
        assertEquals(7, discarded.size());
        assertTrue(workers.isEmpty());

        lease.drain(discarded::pollFirst);
        assertEquals(8, delivered.get());
        assertEquals(7, workers.size());
        assertEquals(1, discarded.size());

        lease.drain(discarded::pollFirst);
        assertEquals(8, workers.size());
        assertTrue(discarded.isEmpty());
    }

    @Test
    void legacyImportReopensAndUsesTheDatabaseIdentity() throws Exception {
        var photo = UUID.randomUUID();
        byte[] image = jpeg();
        var legacy = Files.createDirectory(directory.resolve("legacy"));
        var loose = Files.write(legacy.resolve(photo + ".jpg"), image);
        database.close();
        try (var connection = connectOffline(); var statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA photograph_storage CASCADE");
        }
        database = H2SourceDatabase.open(databaseDirectory, 2);
        assertThrows(IOException.class, () -> store().read(photo));

        store().importLegacy(legacy);
        store().importLegacy(legacy);
        database.close();
        database = H2SourceDatabase.open(databaseDirectory, 2);
        Files.write(loose, new byte[] {1});

        assertArrayEquals(image, store().read(photo));
        var other = new PhotographStore(database.publications().photographs(), UUID.randomUUID());
        assertThrows(IOException.class, () -> other.read(photo));
        assertThrows(IOException.class, () -> store().persist(photo, photographer, image, FilmState.Type.COLOR));
    }

    @Test
    void backupRestoresMetadataAndBytesAndCollectionRespectsOtherOwners() throws Exception {
        var photo = UUID.randomUUID();
        var second = UUID.randomUUID();
        byte[] image = jpeg();
        var store = store();
        var stored = store.persist(photo, photographer, image, FilmState.Type.COLOR);
        assertEquals(stored, store.persist(second, photographer, image, FilmState.Type.COLOR));
        var backup = Files.createDirectory(directory.resolve("backup"));
        database.publications().backup(backup);

        store.delete(photo);
        assertArrayEquals(image, store.read(second));
        assertTrue(Files.exists(object(stored.contentHash())));
        store.delete(second);
        assertFalse(Files.exists(object(stored.contentHash())));

        var restored = Files.createDirectory(directory.resolve("restored"));
        net.methanium.veiled.infrastructure.persistence.h2.H2PublicationRepository.restore(backup, restored);
        try (var reopened = H2SourceDatabase.open(restored, 2)) {
            assertArrayEquals(image, new PhotographStore(reopened.publications().photographs(), match).read(photo));
        }
    }

    @Test
    void reopenReconcilesPendingReferencesAgainstInstalledBlobs() throws Exception {
        var installed = UUID.randomUUID();
        var interrupted = UUID.randomUUID();
        byte[] image = jpeg();
        var store = store();
        var retained = store.persist(installed, photographer, image, FilmState.Type.COLOR);
        var missing = store.persist(interrupted, photographer, image, FilmState.Type.BLACK_AND_WHITE);
        assertNotEquals(retained.contentHash(), missing.contentHash());
        database.close();
        try (var connection = connectOffline(); var statement = connection.createStatement()) {
            assertEquals(2, statement.executeUpdate("UPDATE photograph_storage.photograph SET ready = FALSE"));
        }
        Files.delete(object(missing.contentHash()));

        database = H2SourceDatabase.open(databaseDirectory, 2);
        assertArrayEquals(image, store().read(installed));
        assertThrows(IOException.class, () -> store().read(interrupted));
        assertEquals(missing, store().persist(interrupted, photographer, image, FilmState.Type.BLACK_AND_WHITE));
    }

    @Test
    void detachedMatchKeepsAQueuedReadUntilTheWorkerActuallyFinishes() throws IOException {
        var photo = UUID.randomUUID();
        var store = store();
        var blob = store.persist(photo, photographer, jpeg(), FilmState.Type.COLOR);
        var workers = new ArrayDeque<Runnable>();
        var lease = new PhotoStorageLease(store, () -> 0L, workers::addLast);
        var delivered = new AtomicBoolean();
        lease.readAsync(photo, blob.contentHash(), (value, failure) -> delivered.set(true));
        lease.detach();

        assertFalse(lease.cleanupWhenIdle());
        assertTrue(Files.exists(object(blob.contentHash())));
        workers.removeFirst().run();
        lease.drain(() -> null);
        assertFalse(delivered.get());
        assertTrue(lease.cleanupWhenIdle());
        assertFalse(Files.exists(object(blob.contentHash())));
    }

    @Test
    void collectionLeavesTheBlobInPlaceWhileAReadLeaseIsOpen() throws Exception {
        var photo = UUID.randomUUID();
        var store = store();
        byte[] image = jpeg();
        var blob = store.persist(photo, photographer, image, FilmState.Type.COLOR);
        var publications = database.publications();
        try (var lease = publications.photographs().open(match, photo, blob.contentHash(), PhotographStore.WIDTH,
                PhotographStore.HEIGHT, PhotographStore.MAX_COMPRESSED_BYTES)) {
            store.delete(photo);
            assertEquals(0, publications.collect(Optional.empty(), 4).collected());
            assertTrue(Files.exists(object(blob.contentHash())));
            assertArrayEquals(image, lease.readAllBytes());
        }
        assertEquals(1, publications.collect(Optional.empty(), 4).collected());
        assertFalse(Files.exists(object(blob.contentHash())));
    }

    private static byte[] jpeg() throws IOException {
        var image = new BufferedImage(PhotographStore.WIDTH, PhotographStore.HEIGHT, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try {
            graphics.setColor(java.awt.Color.RED);
            graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
        } finally {
            graphics.dispose();
        }
        var encoded = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, "jpg", encoded));
        return encoded.toByteArray();
    }

    private java.sql.Connection connectOffline() throws java.sql.SQLException {
        return DriverManager.getConnection("jdbc:h2:file:" + databaseDirectory.resolve("map-source") + ";IFEXISTS=TRUE",
            "sa", "");
    }

    @Test
    void rejectsAnImageEncodingTheViewerCannotDecode() throws IOException {
        var image = new BufferedImage(PhotographStore.WIDTH, PhotographStore.HEIGHT, BufferedImage.TYPE_INT_RGB);
        var encoded = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, "png", encoded));
        var store = store();

        assertThrows(IllegalArgumentException.class,
            () -> store.persist(UUID.randomUUID(), encoded.toByteArray(), FilmState.Type.COLOR));
    }
}
