package net.methanium.veiled.server.recap;

import static net.methanium.veiled.server.recap.ArchiveFactCodec.VALUES;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.methanium.veiled.game.history.FactContext;
import net.methanium.veiled.game.history.HistoryFact;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.action.PublicActionRecord;
import net.methanium.veiled.game.history.output.FinalHistorySnapshot;
import net.methanium.veiled.game.history.output.FinalResultSnapshot;
import net.methanium.veiled.game.knowledge.presentation.PublicDeathAnnouncement;
import net.methanium.veiled.game.knowledge.presentation.PublicDeclaration;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.presentation.recap.FinalMatchProjection;
import net.methanium.veiled.presentation.recap.RecapFactIndex;

final class RecapArchiveFacts implements AutoCloseable {
    static final String FILE = "facts.mv.db";
    private static final String CAPTURING = "capturing-facts";
    private static final int SCHEMA = 1;
    private static final int BATCH = 128;
    private static final String FACT_FIELDS = "fact_id, round_number, phase, tick, kind, payload";

    record Boundary(int schema, long sequence, FinalMatchProjection.Identity identity, FinalResultSnapshot result,
            Map<String, String> abilityNames, int count, RecapArchiveManifest.FileReceipt audience) {}

    private final Connection connection;
    private final Boundary boundary;

    private RecapArchiveFacts(Connection connection, Boundary boundary) {
        this.connection = connection;
        this.boundary = boundary;
    }

    static void write(Path directory, long sequence, FinalMatchProjection source, RecapArchiveManifest.FileReceipt audience) throws IOException, SQLException {
        Path capture = directory.resolve(CAPTURING + ".mv.db");
        Files.deleteIfExists(capture);
        try (var db = RecapDatabase.open(directory, CAPTURING, ";WRITE_DELAY=0")) {
            try (var schema = db.createStatement()) {
                schema.execute("CREATE TABLE archive_boundary (payload CLOB NOT NULL)");
                schema.execute("""
                    CREATE TABLE archive_fact (
                        ordinal INTEGER PRIMARY KEY, fact_id BIGINT NOT NULL UNIQUE,
                        round_number INTEGER NOT NULL, phase VARCHAR NOT NULL, tick BIGINT NOT NULL,
                        kind VARCHAR NOT NULL, payload CLOB NOT NULL
                    )
                    """);
                schema.execute("""
                    CREATE TABLE archive_public_record (
                        kind VARCHAR NOT NULL, ordinal INTEGER NOT NULL, payload CLOB NOT NULL,
                        PRIMARY KEY (kind, ordinal)
                    )
                    """);
            }
            db.setAutoCommit(false);
            var history = source.history();
            int ordinal = 0;
            try (var insert = db.prepareStatement("INSERT INTO archive_fact VALUES (?, ?, ?, ?, ?, ?, ?)")) {
                for (var fact : history.facts()) {
                    var value = (HistoryFact) fact.value();
                    insert.setInt(1, ordinal++);
                    insert.setLong(2, fact.id());
                    insert.setInt(3, fact.context().round());
                    insert.setString(4, fact.context().phase().name());
                    insert.setLong(5, fact.context().tick());
                    insert.setString(6, ArchiveFactCodec.kind(value));
                    insert.setString(7, VALUES.toJson(value));
                    insert.executeUpdate();
                    if (ordinal % BATCH == 0) db.commit();
                }
            }
            var publicHistory = history.publicHistory();
            writePublic(db, "action", publicHistory.actions());
            writePublic(db, "declaration", publicHistory.declarations());
            writePublic(db, "death", publicHistory.deathAnnouncements());
            try (var insert = db.prepareStatement("INSERT INTO archive_boundary VALUES (?)")) {
                insert.setString(1, VALUES.toJson(new Boundary(SCHEMA, sequence, source.identity(), history.result(),
                    source.abilityNames(), ordinal, audience)));
                insert.executeUpdate();
            }
            db.commit();
        }
        DurableFiles.forceFile(capture);
        Files.move(capture, directory.resolve(FILE), StandardCopyOption.ATOMIC_MOVE);
        DurableFiles.forceDirectory(directory);
    }

    private static void writePublic(Connection db, String kind, List<?> records) throws SQLException {
        try (var insert = db.prepareStatement("INSERT INTO archive_public_record VALUES (?, ?, ?)")) {
            insert.setString(1, kind);
            int ordinal = 0;
            for (var record : records) {
                insert.setInt(2, ordinal++);
                insert.setString(3, VALUES.toJson(record));
                insert.executeUpdate();
                if (ordinal % BATCH == 0) db.commit();
            }
        }
    }

    static RecapArchiveFacts open(Path directory) throws IOException, SQLException {
        var db = RecapDatabase.open(directory, "facts", ";IFEXISTS=TRUE;ACCESS_MODE_DATA=r");
        try (var select = db.createStatement();
                var rows = select.executeQuery("SELECT payload FROM archive_boundary")) {
            if (!rows.next()) throw new IOException("Recap fact capture is incomplete");
            var boundary = VALUES.fromJson(rows.getString(1), Boundary.class);
            if (rows.next() || boundary.schema() != SCHEMA || boundary.count() < 0 || boundary.sequence() <= 0
                    || !boundary.identity().match().equals(boundary.result().matchId())
                    || boundary.identity().throughFact() != boundary.result().throughFactId()
                    || boundary.identity().outcomeFact() != boundary.result().outcomeFactId()) {
                throw new IOException("Invalid recap fact boundary");
            }
            return new RecapArchiveFacts(db, boundary);
        } catch (IOException | SQLException | RuntimeException failure) {
            RecapDatabase.closeAfterFailedOpen(db, failure);
            throw failure;
        }
    }

    Boundary boundary() { return boundary; }

    RecapFactIndex index() {
        return new RecapFactIndex(new FactList(), this::fact, boundary.abilityNames());
    }

    FinalHistorySnapshot.PublicHistory publicHistory() throws SQLException {
        return new FinalHistorySnapshot.PublicHistory(publicRecords("action", PublicActionRecord.class),
            publicRecords("declaration", PublicDeclaration.class), publicRecords("death", PublicDeathAnnouncement.class));
    }

    private <T> List<T> publicRecords(String kind, Class<T> type) throws SQLException {
        var records = new ArrayList<T>();
        try (var query = connection.prepareStatement(
                "SELECT payload FROM archive_public_record WHERE kind = ? ORDER BY ordinal")) {
            query.setString(1, kind);
            try (var rows = query.executeQuery()) {
                while (rows.next()) records.add(VALUES.fromJson(rows.getString(1), type));
            }
        }
        return records;
    }

    Optional<RecordedFact<?>> fact(long id) {
        try (var query = connection.prepareStatement("SELECT " + FACT_FIELDS + " FROM archive_fact WHERE fact_id = ?")) {
            query.setLong(1, id);
            try (var rows = query.executeQuery()) {
                return rows.next() ? Optional.of(read(rows)) : Optional.empty();
            }
        } catch (SQLException | IOException failure) {
            throw new UncheckedIOException(new IOException("Could not read archived fact " + id, failure));
        }
    }

    private static RecordedFact<?> read(ResultSet row) throws SQLException, IOException {
        long id = row.getLong(1);
        var context = new FactContext(row.getInt(2), MatchPhase.valueOf(row.getString(3)), row.getLong(4));
        return new RecordedFact<>(id, context, ArchiveFactCodec.decode(row.getString(5), row.getString(6)));
    }

    private final class FactList extends AbstractList<RecordedFact<?>> {
        private List<RecordedFact<?>> page = List.of();
        private int first = -1;

        @Override
        public RecordedFact<?> get(int ordinal) {
            java.util.Objects.checkIndex(ordinal, size());
            if (first < 0 || ordinal < first || ordinal - first >= page.size()) load(ordinal);
            return page.get(ordinal - first);
        }

        @Override public int size() { return boundary.count(); }

        private void load(int ordinal) {
            int start = ordinal - ordinal % BATCH;
            var next = new ArrayList<RecordedFact<?>>(BATCH);
            try (var query = connection.prepareStatement(
                    "SELECT " + FACT_FIELDS + " FROM archive_fact WHERE ordinal >= ? ORDER BY ordinal LIMIT ?")) {
                query.setInt(1, start);
                query.setInt(2, BATCH);
                try (var rows = query.executeQuery()) {
                    while (rows.next()) next.add(read(rows));
                }
                first = start;
                page = next;
            } catch (SQLException | IOException failure) {
                throw new UncheckedIOException(new IOException("Could not page archived facts", failure));
            }
        }
    }

    @Override public void close() throws SQLException { connection.close(); }
}
