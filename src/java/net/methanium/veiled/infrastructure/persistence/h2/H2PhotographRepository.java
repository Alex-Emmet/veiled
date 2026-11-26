package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.infrastructure.persistence.h2.PublicationRows.bytes;
import static net.methanium.veiled.infrastructure.persistence.h2.PublicationRows.digest;
import static net.methanium.veiled.map.publication.PublicationRepository.Blob;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;

public final class H2PhotographRepository {
    private static final String MEDIA = "image/jpeg";
    private static final int CLEANUP_PAGE = 64;

    private record Entry(UUID photographer, Blob blob, int width, int height, boolean ready) {}
    private record PhotoId(UUID match, UUID photo) {}

    private final H2SourceDatabase database;
    private final PublicationFiles files;
    private final PublicationBlobReferences references;

    H2PhotographRepository(H2SourceDatabase database, PublicationFiles files, PublicationBlobReferences references) {
        this.database = database;
        this.files = files;
        this.references = references;
    }

    public Blob publish(UUID match, UUID photo, UUID photographer, int width, int height, byte[] image)
            throws IOException {
        var hash = digest(PackageHashes.sha256Digest().digest(image));
        var candidate = new Entry(photographer, new Blob(hash, image.length, MEDIA), width, height, false);
        try (var activity = database.fileActivity()) {
            var staged = files.stage(path -> Files.write(path, image));
            try {
                PublicationFiles.verify(staged, candidate.blob());
                return install(match, photo, candidate, staged);
            } finally {
                Files.deleteIfExists(staged);
            }
        } catch (SQLException failure) {
            throw new IOException("Could not publish photograph " + photo, failure);
        }
    }

    private Blob install(UUID match, UUID photo, Entry candidate, Path staged)
            throws IOException, SQLException {
        synchronized (references) {
            var connection = database.acquire(false);
            try (connection) {
                var existing = H2Transactions.write(connection, tx -> {
                    var entry = find(tx, match, photo);
                    if (entry != null) return entry;
                    PublicationBlobReferences.registerBlob(tx, candidate.blob());
                    Jdbc.update(tx, """
                        INSERT INTO photograph_storage.photograph VALUES (?, ?, ?, ?, ?, ?, FALSE)
                        """, match, photo, candidate.photographer(), bytes(candidate.blob().digest()),
                        candidate.width(), candidate.height());
                    return candidate;
                });
                if (!Objects.equals(existing.photographer(), candidate.photographer())
                        || existing.width() != candidate.width() || existing.height() != candidate.height()
                        || !existing.ready() && !existing.blob().equals(candidate.blob())) {
                    throw new IOException("Photograph publication identity conflicts with its existing record " + photo);
                }
                if (existing.ready() && !existing.blob().equals(candidate.blob())) {
                    PublicationFiles.verify(files.path(existing.blob().digest()), existing.blob());
                    return existing.blob();
                }
                files.install(staged, existing.blob());
                if (!existing.ready()) markReady(connection, match, photo);
                return existing.blob();
            } finally {
                database.release(false);
            }
        }
    }

    public InputStream open(UUID match, UUID photo, String expectedHash, int width, int height, int maxBytes)
            throws IOException {
        synchronized (references) {
            try {
                var entry = database.read(connection -> find(connection, match, photo));
                if (entry == null || !entry.ready() || entry.width() != width || entry.height() != height
                        || entry.blob().byteLength() > maxBytes || !entry.blob().mediaKind().equals(MEDIA)
                        || expectedHash != null && !entry.blob().digest().hex().equals(expectedHash)) {
                    throw new IOException("Photograph is unavailable " + photo);
                }
                return references.open(entry.blob());
            } catch (SQLException failure) {
                throw new IOException("Could not open photograph " + photo, failure);
            }
        }
    }

    public void discard(UUID match, UUID photo) throws IOException {
        synchronized (references) {
            try {
                var blob = database.read(connection -> H2Transactions.write(connection, tx -> {
                    var entry = find(tx, match, photo);
                    if (entry == null) return null;
                    Jdbc.update(tx, "DELETE FROM photograph_storage.photograph WHERE match_id = ? AND photo_id = ?", match, photo);
                    return entry.blob();
                }));
                if (blob != null) references.collect(blob.digest());
            } catch (SQLException failure) {
                throw new IOException("Could not discard photograph " + photo, failure);
            }
        }
    }

    public void discardMatch(UUID match) throws IOException {
        try {
            while (true) {
                var photos = database.read(connection -> Jdbc.rows(connection, """
                    SELECT photo_id FROM photograph_storage.photograph
                    WHERE match_id = ? ORDER BY photo_id FETCH FIRST ? ROWS ONLY
                    """, row -> row.getObject(1, UUID.class), match, CLEANUP_PAGE));
                if (photos.isEmpty()) return;
                for (UUID photo : photos) discard(match, photo);
            }
        } catch (SQLException failure) {
            throw new IOException("Could not list photographs for match " + match, failure);
        }
    }

    void recoverPending() throws IOException, SQLException {
        while (true) {
            var pending = database.read(connection -> Jdbc.rows(connection, """
                SELECT match_id, photo_id FROM photograph_storage.photograph
                WHERE NOT ready ORDER BY match_id, photo_id FETCH FIRST ? ROWS ONLY
                """, row -> new PhotoId(row.getObject(1, UUID.class), row.getObject(2, UUID.class)), CLEANUP_PAGE));
            if (pending.isEmpty()) return;
            for (var id : pending) {
                var entry = database.read(connection -> find(connection, id.match(), id.photo()));
                var path = files.path(entry.blob().digest());
                if (Files.notExists(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    discard(id.match(), id.photo());
                } else {
                    PublicationFiles.verify(path, entry.blob());
                    files.forceInstalled(entry.blob());
                    database.read(connection -> markReady(connection, id.match(), id.photo()));
                }
            }
        }
    }

    private static int markReady(Connection connection, UUID match, UUID photo) throws SQLException {
        return H2Transactions.write(connection, tx -> Jdbc.update(tx, """
            UPDATE photograph_storage.photograph SET ready = TRUE WHERE match_id = ? AND photo_id = ?
            """, match, photo));
    }

    private static Entry find(Connection connection, UUID match, UUID photo) throws SQLException {
        return Jdbc.one(connection, """
            SELECT p.photographer_id, p.blob_digest, b.byte_length, b.media_kind, p.width, p.height, p.ready
            FROM photograph_storage.photograph p JOIN publication_blob b ON p.blob_digest = b.digest
            WHERE p.match_id = ? AND p.photo_id = ?
            """, row -> new Entry(row.getObject(1, UUID.class), new Blob(digest(row.getBytes(2)), row.getLong(3),
                row.getString(4)), row.getInt(5), row.getInt(6), row.getBoolean(7)), match, photo);
    }
}
