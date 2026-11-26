package net.methanium.veiled.infrastructure.persistence.h2;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;

public final class H2PublicationRepository implements PublicationRepository {
    public enum RootKind { SOURCE, PACKAGE, EXPORT }

    private final H2SourceDatabase database;
    private final PublicationFiles files;
    private final PublicationBlobReferences references;
    private final H2PhotographRepository photographs;
    private final Map<UUID, Integer> installing = new HashMap<>();
    private final Set<UUID> settling = new HashSet<>();

    H2PublicationRepository(H2SourceDatabase database, PublicationFiles files) {
        this.database = database;
        this.files = files;
        references = new PublicationBlobReferences(database, files);
        photographs = new H2PhotographRepository(database, files, references);
    }

    public H2PhotographRepository photographs() { return photographs; }

    @Override
    public Outcome begin(Intent intent) throws SQLException {
        return database.read(connection -> H2Transactions.write(connection, tx -> PublicationRows.begin(tx, intent)));
    }

    @Override
    public void install(Intent intent, ArtifactKind kind, Path encoded, Validator validator) throws IOException, SQLException {
        install(intent, kind, temporary -> PublicationFiles.copy(encoded, temporary), validator);
    }

    @Override
    public void install(Intent intent, ArtifactKind kind, ArtifactWriter writer, Validator validator) throws IOException, SQLException {
        var compatibility = intent.compatibility(kind);
        if (compatibility == null) throw new IllegalArgumentException("Unexpected publication artifact " + kind);
        synchronized (this) {
            if (settling.contains(intent.id())) throw new SQLException("Publication settlement is in progress");
            installing.merge(intent.id(), 1, Math::addExact);
        }
        try (var activity = database.fileActivity()) {
            var previous = database.read(connection -> PublicationRows.checked(PublicationRows.stored(connection, intent.id()), intent));
            if (previous.state() != State.PENDING) {
                throw new SQLException("Publication is already settled " + intent.id());
            }
            var staged = files.stage(writer);
            try {
                var validated = validator.verify(staged);
                if (!compatibility.equals(validated.compatibility())) {
                    throw new IOException("Artifact does not satisfy the captured publication dependencies " + kind);
                }
                PublicationFiles.verify(staged, validated.blob());
                references.installArtifact(intent, kind, PublicationReceiptBinding.receipt(intent, kind, validated), staged);
            } finally {
                Files.deleteIfExists(staged);
            }
        } finally {
            synchronized (this) {
                installing.compute(intent.id(), (id, count) -> count == 1 ? null : count - 1);
            }
        }
    }

    @Override
    public Attempt publish(Intent intent) throws IOException, SQLException {
        startSettlement(intent);
        try (var activity = database.fileActivity()) {
            var snapshot = database.read(connection -> {
                var previous = PublicationRows.checked(PublicationRows.stored(connection, intent.id()), intent);
                return new Pending(previous, previous.state() == State.PENDING
                    ? PublicationRows.artifacts(connection, intent) : Map.of());
            });
            if (snapshot.outcome().state() != State.PENDING) return new Confirmed(snapshot.outcome(), Optional.empty());

            Map<ArtifactKind, Receipt> verified = snapshot.artifacts();
            for (var receipt : snapshot.artifacts().values()) {
                try {
                    PublicationFiles.verify(files.path(receipt.blob().digest()), receipt.blob());
                    files.forceInstalled(receipt.blob());
                } catch (InterruptedIOException failure) {
                    throw failure;
                } catch (IOException incomplete) {
                    verified = Map.of();
                    break;
                }
            }
            var evidence = verified;
            var connection = database.acquire(true);
            try {
                return commit(connection, intent, evidence);
            } finally {
                database.release(true);
            }
        } finally {
            endSettlement(intent);
        }
    }

    static Attempt commit(Connection connection, Intent intent, Map<ArtifactKind, Receipt> evidence) throws SQLException {
        var settlement = H2Transactions.settle(connection, tx -> PublicationRows.finish(tx, intent, evidence, false));
        if (settlement.uncertainty() != null) return new Uncertain(intent.id(), settlement.uncertainty());
        return new Confirmed(settlement.outcome(), settlement.cleanupFailure());
    }

    @Override
    public Optional<Outcome> outcome(Intent intent) throws SQLException {
        return database.read(connection -> {
            var stored = PublicationRows.stored(connection, intent.id());
            return stored == null ? Optional.empty() : Optional.of(PublicationRows.checked(stored, intent));
        });
    }

    @Override
    public PendingPage pending(UUID map, Optional<UUID> after, int max) throws SQLException {
        if (max < 1) throw new IllegalArgumentException("Invalid pending publication allowance");
        return database.read(connection -> {
            var ids = Jdbc.rows(connection, """
                SELECT publication_id FROM publication_intent
                WHERE map_id = ? AND state = 'PENDING' AND (? IS NULL OR publication_id > ?)
                ORDER BY publication_id FETCH FIRST ? ROWS ONLY
                """, row -> row.getObject(1, UUID.class), map, after.orElse(null), after.orElse(null), max);
            var intents = new ArrayList<Intent>(ids.size());
            for (var id : ids) {
                var stored = PublicationRows.stored(connection, id);
                if (stored.outcome().state() == State.PENDING) intents.add(stored.intent());
            }
            return new PendingPage(intents, ids.isEmpty() ? after : Optional.of(ids.getLast()), ids.size() < max);
        });
    }

    @Override
    public Outcome cancel(Intent intent) throws SQLException {
        startSettlement(intent);
        try {
            return database.read(connection -> H2Transactions.write(connection,
                tx -> PublicationRows.finish(tx, intent, Map.of(), true)));
        } finally {
            endSettlement(intent);
        }
    }

    @Override
    public Optional<UUID> headId(UUID map) throws SQLException {
        return Optional.ofNullable(database.read(connection -> Jdbc.one(connection, """
            SELECT publication_id FROM publication_head WHERE map_id = ?
                AND NOT EXISTS (SELECT 1 FROM map_storage.retired_map WHERE map_id = ?)
            """, row -> row.getObject(1, UUID.class), map, map)));
    }

    Optional<CheckedManifest> retainedHead(UUID map) throws IOException, SQLException {
        UUID id = database.read(connection -> PublicationRows.head(connection, map));
        return id == null ? Optional.empty() : manifest(id);
    }

    @Override
    public Optional<CheckedManifest> head(UUID map) throws IOException, SQLException {
        UUID id = headId(map).orElse(null);
        return id == null ? Optional.empty() : manifest(id);
    }

    @Override
    public Optional<CheckedManifest> manifest(UUID id) throws SQLException, IOException {
        try (var activity = database.fileActivity()) {
            return checkedManifest(id);
        }
    }

    private Optional<CheckedManifest> checkedManifest(UUID id) throws SQLException, IOException {
        var manifest = database.read(connection -> {
            var stored = PublicationRows.stored(connection, id);
            if (stored == null || stored.outcome().state() != State.COMMITTED) return null;
            return new Manifest(stored.intent(), PublicationRows.artifacts(connection, stored.intent()));
        });
        if (manifest == null) return Optional.empty();

        String unavailable = null;
        for (var receipt : manifest.artifacts().values()) {
            try {
                PublicationFiles.verify(files.path(receipt.blob().digest()), receipt.blob());
            } catch (InterruptedIOException failure) {
                throw failure;
            } catch (IOException failure) {
                unavailable = "Cannot verify " + receipt.blob().digest().hex() + " (" + failure.getClass().getSimpleName() + ")";
                break;
            }
        }
        String reason = unavailable;
        database.read(connection -> Jdbc.update(connection, """
            UPDATE publication_manifest SET unavailable_reason = ? WHERE publication_id = ? AND unavailable_reason IS DISTINCT FROM ?
            """, reason, id, reason));
        return Optional.of(new CheckedManifest(manifest, Optional.ofNullable(reason)));
    }

    @Override
    public InputStream open(Blob blob) throws SQLException, IOException {
        return references.open(blob);
    }

    public void storeRetained(RootKind kind, UUID id, Blob blob, Path encoded) throws SQLException, IOException {
        references.store(kind, id, blob, encoded);
    }

    public void release(RootKind kind, UUID id, Digest blob) throws SQLException {
        references.release(kind, id, blob);
    }

    public boolean collect(Digest blob) throws SQLException, IOException {
        return references.collect(blob);
    }

    public record CollectionPage(Optional<Digest> scannedThrough, int collected, boolean exhausted) {}

    public CollectionPage collect(Optional<Digest> after, int max) throws SQLException, IOException {
        int count = 0;
        var candidates = references.candidates(after, max);
        for (var candidate : candidates) {
            if (references.collect(candidate)) count++;
        }
        var cursor = candidates.isEmpty() ? after : Optional.of(candidates.getLast());
        return new CollectionPage(cursor, count, candidates.size() < max);
    }

    public void backup(Path emptyDirectory) throws SQLException, IOException {
        try (var activity = database.fileActivity()) {
            PublicationBackup.write(database, files, references, emptyDirectory);
        }
    }

    public static void restore(Path backup, Path emptyDirectory) throws IOException, SQLException {
        PublicationBackup.restore(backup, emptyDirectory);
    }

    private synchronized void startSettlement(Intent intent) throws SQLException {
        if (installing.containsKey(intent.id()) || !settling.add(intent.id())) {
            throw new SQLException("Publication workers are still active " + intent.id());
        }
    }

    private synchronized void endSettlement(Intent intent) {
        settling.remove(intent.id());
    }

    private record Pending(Outcome outcome, Map<ArtifactKind, Receipt> artifacts) {}
}
