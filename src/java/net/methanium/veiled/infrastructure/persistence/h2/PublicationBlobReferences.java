package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.infrastructure.persistence.h2.PublicationRows.bytes;
import static net.methanium.veiled.infrastructure.persistence.h2.PublicationRows.digest;
import static net.methanium.veiled.map.publication.PublicationRepository.*;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

final class PublicationBlobReferences {
    static final String REACHABLE = """
        (EXISTS (SELECT 1 FROM publication_artifact a WHERE a.blob_digest = b.digest)
            OR EXISTS (SELECT 1 FROM publication_blob_root r WHERE r.blob_digest = b.digest)
            OR EXISTS (SELECT 1 FROM photograph_storage.photograph p WHERE p.blob_digest = b.digest))
        """;

    private final H2SourceDatabase database;
    private final PublicationFiles files;
    private final Map<Digest, Integer> pins = new ConcurrentHashMap<>();

    PublicationBlobReferences(H2SourceDatabase database, PublicationFiles files) {
        this.database = database;
        this.files = files;
    }

    void installArtifact(Intent intent, ArtifactKind kind, Receipt receipt, Path staged) throws IOException, SQLException {
        install(staged, receipt.blob(), connection -> register(connection, intent, kind, receipt));
    }

    void reuseArtifact(Intent intent, ArtifactKind kind, Receipt receipt) throws IOException, SQLException {
        var connection = database.acquire(false);
        try (connection) {
            Pin lease;
            synchronized (this) {
                if (!receipt.blob().equals(live(connection, receipt.blob().digest())))
                    throw new IOException("Reused blob is unavailable");
                lease = pin(List.of(receipt.blob()));
            }
            try (lease) {
                PublicationFiles.verify(files.path(receipt.blob().digest()), receipt.blob());
                files.forceInstalled(receipt.blob());
                synchronized (this) {
                    register(connection, intent, kind, receipt);
                }
            }
        } finally {
            database.release(false);
        }
    }

    static void register(Connection connection, Intent intent, ArtifactKind kind, Receipt receipt) throws SQLException {
        H2Transactions.write(connection, tx -> {
            SourceEdits.lock(tx, intent.source().mapId());
            var outcome = PublicationRows.checked(PublicationRows.stored(tx, intent.id()), intent);
            var previous = PublicationRows.artifacts(tx, intent).get(kind);
            if (outcome.state() != State.PENDING || previous != null && !previous.equals(receipt)) {
                throw new SQLException("Publication artifact cannot be changed " + intent.id() + "/" + kind);
            }
            if (previous == null) {
                registerBlob(tx, receipt.blob());
                Jdbc.update(tx, "INSERT INTO publication_artifact VALUES (?, ?, ?, ?, ?)",
                    intent.id(), kind.name(), bytes(receipt.blob().digest()), bytes(receipt.validationResult()),
                    bytes(receipt.bindingDigest()));
            }
            return null;
        });
    }

    void store(H2PublicationRepository.RootKind kind, UUID id, Blob blob, Path encoded) throws IOException, SQLException {
        try (var activity = database.fileActivity()) {
            var staged = files.stage(encoded);
            try {
                PublicationFiles.verify(staged, blob);
                install(staged, blob, connection -> H2Transactions.write(connection, tx -> {
                    registerBlob(tx, blob);
                    Jdbc.update(tx, "MERGE INTO publication_blob_root VALUES (?, ?, ?)", kind.name(), id, bytes(blob.digest()));
                    return null;
                }));
            } finally {
                Files.deleteIfExists(staged);
            }
        }
    }

    private void install(Path staged, Blob blob, BlobRegistration registration)
            throws IOException, SQLException {
        // Backup drains this admission through installation, after the reference transaction commits.
        var connection = database.acquire(false);
        try (connection) {
            Pin lease;
            synchronized (this) {
                registration.commit(connection);
                lease = pin(List.of(blob));
            }
            try (lease) {
                files.install(staged, blob);
            }
        } finally {
            database.release(false);
        }
    }

    @FunctionalInterface
    private interface BlobRegistration {
        void commit(Connection connection) throws SQLException;
    }

    void release(H2PublicationRepository.RootKind kind, UUID id, Digest digest) throws SQLException {
        database.read(connection -> Jdbc.update(connection,
            "DELETE FROM publication_blob_root WHERE root_kind = ? AND root_id = ? AND blob_digest = ?", kind.name(), id, bytes(digest)));
    }

    InputStream open(Blob blob) throws SQLException, IOException {
        var activity = database.fileActivity();
        try {
            return open(blob, activity);
        } catch (IOException | SQLException | RuntimeException failure) {
            activity.close();
            throw failure;
        }
    }

    private InputStream open(Blob blob, H2SourceDatabase.FileActivity activity) throws SQLException, IOException {
        Pin lease;
        synchronized (this) {
            var existing = database.read(connection -> live(connection, blob.digest()));
            if (!blob.equals(existing)) throw new IOException("Blob is unavailable " + blob.digest().hex());
            lease = pin(List.of(blob));
        }
        try {
            var path = files.path(blob.digest());
            PublicationFiles.verify(path, blob);
            return new FilterInputStream(Files.newInputStream(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                @Override
                public void close() throws IOException {
                    try {
                        super.close();
                    } finally {
                        lease.close();
                        activity.close();
                    }
                }
            };
        } catch (IOException | RuntimeException failure) {
            lease.close();
            throw failure;
        }
    }

    synchronized boolean collect(Digest digest) throws IOException, SQLException {
        if (pins.containsKey(digest)) return false;
        var connection = database.acquire(false);
        try (connection) {
            return collect(connection, digest);
        } finally {
            database.release(false);
        }
    }

    private boolean collect(Connection connection, Digest digest) throws IOException, SQLException {
        var identity = bytes(digest);
        var claim = H2Transactions.write(connection, tx -> {
            Jdbc.update(tx, """
                UPDATE publication_blob b SET collection_state = 'CLAIMED'
                WHERE digest = ? AND collection_state = 'LIVE' AND NOT
                """ + REACHABLE, identity);
            return Jdbc.one(tx, "SELECT collection_state FROM publication_blob WHERE digest = ?", row -> row.getString(1),
                identity);
        });
        if (claim == null || claim.equals("LIVE")) return false;

        if (claim.equals("CLAIMED")) {
            files.quarantine(digest);
            H2Transactions.write(connection, tx -> Jdbc.update(tx,
                "UPDATE publication_blob SET collection_state = 'QUARANTINED' WHERE digest = ?", identity));
        }
        files.deleteQuarantined(digest);
        H2Transactions.write(connection, tx -> Jdbc.update(tx, "DELETE FROM publication_blob WHERE digest = ?", identity));
        return true;
    }

    List<Digest> candidates(Optional<Digest> after, int max) throws SQLException {
        if (max < 1) throw new IllegalArgumentException("Invalid collection allowance");
        byte[] cursor = after.map(PublicationRows::bytes).orElse(null);
        return database.read(connection -> Jdbc.rows(connection, """
            SELECT b.digest FROM publication_blob b WHERE (? IS NULL OR b.digest > ?)
                AND (b.collection_state <> 'LIVE' OR NOT
            """ + REACHABLE + ") ORDER BY b.digest FETCH FIRST ? ROWS ONLY", row -> digest(row.getBytes(1)), cursor, cursor, max));
    }

    static List<Blob> reachable(Connection connection) throws SQLException {
        return Jdbc.rows(connection, """
            SELECT digest, byte_length, media_kind FROM publication_blob b WHERE
            """ + REACHABLE + " ORDER BY b.digest", row -> new Blob(digest(row.getBytes(1)), row.getLong(2), row.getString(3)));
    }

    static List<Blob> reachablePage(Connection connection, Digest after, int max) throws SQLException {
        byte[] cursor = after == null ? null : bytes(after);
        return Jdbc.rows(connection, """
            SELECT digest, byte_length, media_kind FROM publication_blob b
            WHERE (? IS NULL OR b.digest > ?) AND
            """ + REACHABLE + " ORDER BY b.digest FETCH FIRST ? ROWS ONLY",
            row -> new Blob(digest(row.getBytes(1)), row.getLong(2), row.getString(3)), cursor, cursor, max);
    }

    synchronized Pin pin(Collection<Blob> blobs) {
        for (var blob : blobs) pins.merge(blob.digest(), 1, Math::addExact);
        return new Pin(blobs);
    }

    boolean pinned(Digest digest) { return pins.containsKey(digest); }

    final class Pin implements AutoCloseable {
        private final Collection<Blob> blobs;
        private boolean closed;

        private Pin(Collection<Blob> blobs) {
            this.blobs = blobs;
        }

        @Override
        public void close() {
            synchronized (PublicationBlobReferences.this) {
                if (closed) return;
                closed = true;
                for (var blob : blobs) {
                    pins.compute(blob.digest(), (digest, count) -> count == 1 ? null : count - 1);
                }
            }
        }
    }

    static void registerBlob(Connection connection, Blob blob) throws SQLException {
        var identity = bytes(blob.digest());
        String state = Jdbc.one(connection, "SELECT collection_state FROM publication_blob WHERE digest = ?",
            row -> row.getString(1), identity);
        if (state == null) {
            Jdbc.update(connection, "INSERT INTO publication_blob VALUES (?, ?, ?, 'LIVE')", identity, blob.byteLength(), blob.mediaKind());
        } else if (!state.equals("LIVE")) {
            throw new SQLException("Blob collection has claimed " + blob.digest().hex());
        } else if (!blob.equals(live(connection, blob.digest()))) {
            throw new SQLException("Conflicting metadata for blob " + blob.digest().hex());
        }
    }

    private static Blob live(Connection connection, Digest digest) throws SQLException {
        return Jdbc.one(connection, """
            SELECT byte_length, media_kind FROM publication_blob WHERE digest = ? AND collection_state = 'LIVE'
            """, row -> new Blob(digest, row.getLong(1), row.getString(2)), bytes(digest));
    }
}
