package net.methanium.veiled.server.recap;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;

final class RecapProjectionIndex {
    static final String FILE = "projection.mv.db";

    record Range(long firstPage, long endPage) {}

    private RecapProjectionIndex() {}

    static Connection create(Path directory) throws SQLException {
        var connection = RecapDatabase.open(directory, "projection", ";WRITE_DELAY=0");
        try (var statement = connection.createStatement()) {
            statement.execute("""
                CREATE TABLE IF NOT EXISTS recap_visible_row (
                    section VARCHAR(8) NOT NULL,
                    row_order BIGINT NOT NULL,
                    identity_key VARCHAR,
                    first_page BIGINT NOT NULL,
                    end_page BIGINT NOT NULL,
                    PRIMARY KEY (section, row_order)
                )
                """);
            statement.execute("CREATE INDEX IF NOT EXISTS recap_identity ON recap_visible_row(section, identity_key, row_order)");
            statement.execute("CREATE INDEX IF NOT EXISTS recap_identity_reverse ON recap_visible_row(section, identity_key, row_order DESC)");
            statement.execute("""
                CREATE TABLE IF NOT EXISTS recap_visible_evidence (
                    fact_id BIGINT NOT NULL,
                    first_page BIGINT NOT NULL,
                    PRIMARY KEY (fact_id, first_page)
                )
                """);
            statement.execute("""
                CREATE TABLE IF NOT EXISTS recap_completed_section (
                    section VARCHAR(8) PRIMARY KEY,
                    row_count BIGINT NOT NULL,
                    page_count BIGINT NOT NULL,
                    body_bytes BIGINT NOT NULL,
                    index_hash VARCHAR(64) NOT NULL,
                    data_hash VARCHAR(64) NOT NULL
                )
                """);
            connection.setAutoCommit(false);
            return connection;
        } catch (SQLException failure) {
            RecapDatabase.closeAfterFailedOpen(connection, failure);
            throw failure;
        }
    }

    static RecapArchiveSectionFile.Descriptor completed(Connection connection, Path directory, String section)
            throws SQLException, IOException {
        try (var query = connection.prepareStatement("""
                SELECT row_count, page_count, body_bytes, index_hash, data_hash FROM recap_completed_section WHERE section = ?
                """)) {
            query.setString(1, section);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) return null;
                var descriptor = new RecapArchiveSectionFile.Descriptor(rows.getLong(1), rows.getLong(2),
                    rows.getLong(3), rows.getString(4));
                RecapArchiveSectionFile.verifyIndex(directory, section, descriptor);
                if (!RecapArchiveSectionFile.dataHash(directory, section).equals(rows.getString(5))) {
                    throw new IOException("Recap section body changed after checkpoint");
                }
                return descriptor;
            }
        }
    }

    static void checkpoint(Connection connection, Path directory, String section,
            RecapArchiveSectionFile.Descriptor descriptor) throws SQLException, IOException {
        try (var insert = connection.prepareStatement("INSERT INTO recap_completed_section VALUES (?, ?, ?, ?, ?, ?)")) {
            insert.setString(1, section);
            insert.setLong(2, descriptor.rows());
            insert.setLong(3, descriptor.pages());
            insert.setLong(4, descriptor.bytes());
            insert.setString(5, descriptor.indexHash());
            insert.setString(6, RecapArchiveSectionFile.dataHash(directory, section));
            insert.executeUpdate();
        }
        DurableFiles.forceDirectory(directory);
        connection.commit();
        DurableFiles.forceFile(directory.resolve(FILE));
    }

    static PreparedStatement insert(Connection connection) throws SQLException {
        return connection.prepareStatement("INSERT INTO recap_visible_row VALUES (?, ?, ?, ?, ?)");
    }

    static void add(PreparedStatement insert, String section, String identity, long row,
            long firstPage, long endPage) throws IOException {
        try {
            insert.setString(1, section);
            insert.setLong(2, row);
            insert.setString(3, identity);
            insert.setLong(4, firstPage);
            insert.setLong(5, endPage);
            insert.executeUpdate();
        } catch (SQLException failure) {
            throw new IOException("Could not index recap row", failure);
        }
    }

    static PreparedStatement insertEvidence(Connection connection) throws SQLException {
        return connection.prepareStatement("MERGE INTO recap_visible_evidence VALUES (?, ?)");
    }

    static void addEvidence(PreparedStatement insert, long factId, long firstPage) throws IOException {
        try {
            insert.setLong(1, factId);
            insert.setLong(2, firstPage);
            insert.executeUpdate();
        } catch (SQLException failure) {
            throw new IOException("Could not index recap evidence", failure);
        }
    }

    static Range seekEvidence(Connection connection, String identity, long endPage) throws SQLException {
        long first = endPage;
        try (var query = connection.prepareStatement("""
                SELECT first_page FROM recap_visible_evidence
                WHERE fact_id = ? ORDER BY fact_id, first_page FETCH FIRST ROW ONLY
                """)) {
            for (String fact : identity.split(",", 17)) {
                if (!fact.matches("[0-9]{1,19}")) return null;
                long id;
                try {
                    id = Long.parseLong(fact);
                } catch (NumberFormatException invalid) {
                    return null;
                }
                query.setLong(1, id);
                Long found = page(query);
                if (found != null) first = Math.min(first, found);
            }
        }
        return first == endPage ? null : new Range(first, endPage);
    }

    static void finish(Connection connection, Path directory) throws SQLException, IOException {
        connection.commit();
        try (var statement = connection.createStatement()) {
            statement.execute("SHUTDOWN");
        }
        DurableFiles.forceFile(directory.resolve(FILE));
    }

    static Connection open(Path directory) throws SQLException {
        return RecapDatabase.open(directory, "projection", ";IFEXISTS=TRUE;ACCESS_MODE_DATA=r");
    }

    static Long previous(Connection connection, String section, long row) throws SQLException {
        if (row == 0) return null;
        try (var query = connection.prepareStatement("""
                SELECT first_page FROM recap_visible_row WHERE section = ? AND row_order = ?
                """)) {
            query.setString(1, section);
            query.setLong(2, row - 1);
            return page(query);
        }
    }

    static Range lookup(Connection connection, String section, String identity) throws SQLException {
        Long first = boundary(connection, section, identity, """
            SELECT first_page FROM recap_visible_row
            WHERE section = ? AND identity_key = ?
            ORDER BY section, identity_key, row_order FETCH FIRST ROW ONLY
            """);
        if (first == null) return null;
        Long end = boundary(connection, section, identity, """
            SELECT end_page FROM recap_visible_row
            WHERE section = ? AND identity_key = ?
            ORDER BY section, identity_key, row_order DESC FETCH FIRST ROW ONLY
            """);
        return new Range(first, end);
    }

    static boolean matches(Connection connection, String section, String identity, long row) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT first_page FROM recap_visible_row WHERE section = ? AND row_order = ? AND identity_key = ?
                """)) {
            query.setString(1, section);
            query.setLong(2, row);
            query.setString(3, identity);
            return page(query) != null;
        }
    }

    private static Long boundary(Connection connection, String section, String identity, String sql) throws SQLException {
        try (var query = connection.prepareStatement(sql)) {
            query.setString(1, section);
            query.setString(2, identity);
            return page(query);
        }
    }

    private static Long page(PreparedStatement query) throws SQLException {
        try (var rows = query.executeQuery()) {
            return rows.next() ? rows.getLong(1) : null;
        }
    }
}
