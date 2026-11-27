package net.methanium.veiled.server.setup;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.persistence.VersionedJsonEnvelope;
import net.methanium.veiled.infrastructure.persistence.h2.H2ProfileDatabase;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

public final class KnownPlayerDirectory {
    public record Identity(UUID playerId, String name, long lastSeenMillis) {
        public Identity {
            WaitingRoster.validateIdentity(playerId, name);
            if (lastSeenMillis < 0) throw new IllegalArgumentException("Negative last-seen time");
        }
    }

    public static final class Store implements AutoCloseable {
        private static final String TYPE = "veiled-known-player-directory";
        private static final String SCHEMA = """
            CREATE TABLE participant_profile (
                player_id UUID PRIMARY KEY,
                last_known_name VARCHAR(64) NOT NULL,
                last_seen_millis BIGINT NOT NULL CHECK (last_seen_millis >= 0),
                list_order BIGINT NOT NULL UNIQUE CHECK (list_order >= 0)
            )
            """;
        private static final int PAGE_SIZE = 256;
        private final H2ProfileDatabase database;
        private final IOException unavailable;
        private List<Identity> unresolvedWrite = List.of();

        Store(Path path, List<Identity> legacyRosterNames) throws IOException {
            database = new H2ProfileDatabase(path.getParent(), "known-players", SCHEMA, connection -> {
                var imported = readLegacy(path, legacyRosterNames);
                write(connection, imported);
                if (!imported.equals(load(connection))) throw new IOException("Participant profile import differs from legacy directory");
                return null;
            });
            unavailable = null;
        }

        Store(IOException unavailable) {
            database = null;
            this.unavailable = unavailable;
        }

        public List<Identity> load() throws IOException {
            if (unavailable != null) throw new IOException("Participant profiles are unavailable", unavailable);
            try {
                return database.run(Store::load);
            } catch (IllegalArgumentException failure) {
                throw new IOException("Invalid participant profile", failure);
            }
        }

        public synchronized void write(List<Identity> identities) throws IOException {
            if (identities.isEmpty()) return;
            if (unavailable != null) throw new IOException("Participant profiles are unavailable", unavailable);
            if (!unresolvedWrite.isEmpty()) reconcileWrite();
            try {
                database.run(connection -> {
                    write(connection, identities);
                    return null;
                });
            } catch (H2ProfileDatabase.UnknownCommitException failure) {
                unresolvedWrite = List.copyOf(identities);
                try {
                    if (reconcileWrite()) {
                        Veiled.LOGGER.warn("Reconciled participant profiles after an uncertain commit", failure);
                        return;
                    }
                } catch (IOException | RuntimeException readFailure) {
                    failure.addSuppressed(readFailure);
                }
                throw failure;
            }
        }

        private boolean reconcileWrite() throws IOException {
            boolean persisted = database.run(connection -> {
                try (var select = connection.prepareStatement("""
                        SELECT last_known_name, last_seen_millis FROM participant_profile WHERE player_id = ?
                        """)) {
                    boolean present = true;
                    for (var identity : unresolvedWrite) {
                        select.setObject(1, identity.playerId());
                        try (var row = select.executeQuery()) {
                            if (!row.next()) {
                                present = false;
                                continue;
                            }
                            long lastSeen = row.getLong(2);
                            if (lastSeen < identity.lastSeenMillis() || lastSeen == identity.lastSeenMillis()
                                    && !row.getString(1).equals(identity.name())) present = false;
                        }
                    }
                    return present;
                }
            });
            unresolvedWrite = List.of();
            return persisted;
        }

        private static List<Identity> load(Connection connection) throws SQLException {
            var identities = new ArrayList<Identity>();
            try (var select = connection.prepareStatement("""
                    SELECT player_id, last_known_name, last_seen_millis, list_order FROM participant_profile
                    WHERE list_order > ? ORDER BY list_order FETCH FIRST ? ROWS ONLY
                    """)) {
                long order = -1;
                select.setInt(2, PAGE_SIZE);
                int count;
                do {
                    count = 0;
                    select.setLong(1, order);
                    try (var rows = select.executeQuery()) {
                        while (rows.next()) {
                            identities.add(new Identity(rows.getObject(1, UUID.class), rows.getString(2), rows.getLong(3)));
                            order = rows.getLong(4);
                            count++;
                        }
                    }
                } while (count == PAGE_SIZE);
            }
            return List.copyOf(identities);
        }

        private static void write(Connection connection, List<Identity> identities) throws SQLException {
            long order;
            try (var statement = connection.createStatement();
                    var rows = statement.executeQuery("SELECT COALESCE(MAX(list_order), -1) FROM participant_profile")) {
                rows.next();
                order = rows.getLong(1);
            }
            try (var merge = connection.prepareStatement("""
                    MERGE INTO participant_profile p USING (
                        VALUES (CAST(? AS UUID), CAST(? AS VARCHAR(64)), CAST(? AS BIGINT), CAST(? AS BIGINT))
                    ) AS incoming(player_id, last_known_name, last_seen_millis, list_order)
                    ON p.player_id = incoming.player_id
                    WHEN MATCHED AND p.last_seen_millis <= incoming.last_seen_millis THEN UPDATE SET
                        last_known_name = incoming.last_known_name, last_seen_millis = incoming.last_seen_millis
                    WHEN NOT MATCHED THEN INSERT VALUES (
                        incoming.player_id, incoming.last_known_name, incoming.last_seen_millis, incoming.list_order
                    )
                    """)) {
                for (var identity : identities) {
                    order = Math.incrementExact(order);
                    merge.setObject(1, identity.playerId());
                    merge.setString(2, identity.name());
                    merge.setLong(3, identity.lastSeenMillis());
                    merge.setLong(4, order);
                    merge.executeUpdate();
                }
            }
        }

        private static List<Identity> readLegacy(Path path, List<Identity> legacyRosterNames) throws IOException {
            var merged = new LinkedHashMap<UUID, Identity>();
            if (LobbyRosterDocumentStore.exists(path)) {
                try {
                    var payload = VersionedJsonEnvelope.unwrapOrLegacy(StrictJson.read(path, 16 * 1024 * 1024),
                        TYPE, Set.of("identities"));
                    var document = StrictJson.decode(payload, Document.class);
                    for (var identity : document.identities()) {
                        if (merged.putIfAbsent(identity.playerId(), identity) != null) throw new IOException("Duplicate known-player identities");
                    }
                } catch (RuntimeException failure) {
                    throw new IOException("Invalid known player directory", failure);
                }
            }
            for (var identity : legacyRosterNames) merged.merge(identity.playerId(), identity, KnownPlayerDirectory::latest);
            return List.copyOf(merged.values());
        }

        private record Document(List<Identity> identities) {}

        @Override
        public void close() throws IOException {
            if (database != null) database.close();
        }
    }

    private static final int RETRY_TICKS = 100;
    private final LinkedHashMap<UUID, Identity> identities = new LinkedHashMap<>();
    private final LinkedHashMap<UUID, Identity> dirty = new LinkedHashMap<>();
    private final Store store;
    private final WorldIoExecutor worker = new WorldIoExecutor("Veiled-Known-Players", 1);
    private CompletableFuture<Void> writing;
    private List<Identity> submitted = List.of();
    private long retryAt;
    private CompletableFuture<Void> drained;

    public KnownPlayerDirectory(Store store, List<Identity> restored) {
        this.store = store;
        restored.forEach(identity -> identities.put(identity.playerId(), identity));
    }

    public void remember(UUID player, String name) {
        var identity = new Identity(player, name, System.currentTimeMillis());
        identities.put(player, identity);
        dirty.merge(player, identity, KnownPlayerDirectory::latest);
    }

    public Optional<String> name(UUID player) {
        return Optional.ofNullable(identities.get(player)).map(Identity::name);
    }

    public Optional<UUID> find(String name) {
        return identities.values().stream().filter(identity -> identity.name().equalsIgnoreCase(name))
            .max(Comparator.comparingLong(Identity::lastSeenMillis)).map(Identity::playerId);
    }

    public List<Identity> entries() {
        return List.copyOf(identities.values());
    }

    public void tick(long tick) {
        if (drained != null) return;
        if (writing != null && writing.isDone()) {
            try {
                writing.join();
            } catch (RuntimeException failure) {
                Veiled.LOGGER.warn("Known player directory write failed; retry scheduled", failure);
                var updates = retry(submitted, List.copyOf(dirty.values()));
                dirty.clear();
                updates.forEach(identity -> dirty.put(identity.playerId(), identity));
                retryAt = tick + RETRY_TICKS;
            } finally {
                writing = null;
                submitted = List.of();
            }
        }
        if (writing == null && !dirty.isEmpty() && tick >= retryAt) {
            submitted = List.copyOf(dirty.values());
            dirty.clear();
            var batch = submitted;
            var work = worker.<Void>submit(() -> {
                store.write(batch);
                return null;
            });
            writing = work.workerFinished().thenCompose(ignored -> work.completion());
        }
    }

    private static Identity latest(Identity earlier, Identity later) {
        return later.lastSeenMillis() >= earlier.lastSeenMillis() ? later : earlier;
    }

    private static List<Identity> retry(List<Identity> earlier, List<Identity> pending) {
        var combined = new LinkedHashMap<UUID, Identity>();
        earlier.forEach(identity -> combined.put(identity.playerId(), identity));
        pending.forEach(identity -> combined.merge(identity.playerId(), identity, KnownPlayerDirectory::latest));
        return List.copyOf(combined.values());
    }

    public CompletableFuture<Void> beginClose() {
        if (drained == null) {
            var previous = writing;
            var inflight = submitted;
            var pending = List.copyOf(dirty.values());
            writing = worker.run(() -> store.write(previous != null && previous.isCompletedExceptionally()
                ? retry(inflight, pending) : pending));
            drained = worker.drain();
        }
        return drained;
    }

    public void finishClose() {
        try {
            writing.join();
        } catch (RuntimeException failure) {
            Veiled.LOGGER.warn("Could not save advisory known-player names before shutdown", failure);
        }
    }
}
