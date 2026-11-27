package net.methanium.veiled.infrastructure.persistence.h2;

import java.sql.Connection;
import java.sql.Driver;
import java.sql.SQLException;

final class H2PhotographSchema {
    private static final String SCHEMA = "CREATE SCHEMA IF NOT EXISTS photograph_storage AUTHORIZATION sa";
    private static final String TABLE = """
        CREATE CACHED TABLE IF NOT EXISTS photograph_storage.photograph (
            match_id UUID NOT NULL,
            photo_id UUID NOT NULL,
            photographer_id UUID,
            blob_digest BINARY(32) NOT NULL,
            width INT NOT NULL CONSTRAINT photograph_width CHECK (width > 0),
            height INT NOT NULL CONSTRAINT photograph_height CHECK (height > 0),
            ready BOOLEAN NOT NULL,
            CONSTRAINT photograph_identity PRIMARY KEY (match_id, photo_id),
            CONSTRAINT photograph_blob FOREIGN KEY (blob_digest) REFERENCES public.publication_blob(digest)
        )
        """;
    private static final String BLOB_INDEX = """
        CREATE INDEX IF NOT EXISTS photograph_storage.photograph_by_blob
        ON photograph_storage.photograph(blob_digest)
        """;
    private static final String PENDING_INDEX = """
        CREATE INDEX IF NOT EXISTS photograph_storage.photograph_by_state
        ON photograph_storage.photograph(ready, match_id, photo_id)
        """;

    static void configure(Connection connection, Driver driver, boolean create) throws SQLException {
        String unknown = Jdbc.one(connection, """
            SELECT schema_name FROM information_schema.schemata
            WHERE schema_name NOT IN ('PUBLIC', 'INFORMATION_SCHEMA', 'PHOTOGRAPH_STORAGE', 'MAP_STORAGE', 'VEILED_NATIVE')
            FETCH FIRST ROW ONLY
            """, row -> row.getString(1));
        if (unknown != null) throw new SQLException("Unexpected H2 source schema " + unknown);
        var scope = H2SchemaFingerprint.Scope.PHOTOGRAPH_STORAGE;
        try (var reference = H2SourceDatabase.schemaReference(driver, "CREATE TABLE publication_blob (digest BINARY(32) PRIMARY KEY)")) {
            install(reference);
            if (create || canMigrateLegacy(connection)) install(connection);
            if (!H2SchemaFingerprint.read(connection, scope).matches(H2SchemaFingerprint.read(reference, scope))) {
                throw new SQLException("H2 photograph schema differs");
            }
        }
    }

    private static boolean canMigrateLegacy(Connection connection) throws SQLException {
        if (Jdbc.one(connection, """
                SELECT schema_name FROM information_schema.schemata WHERE schema_name = 'PHOTOGRAPH_STORAGE'
                """, row -> row.getString(1)) != null) return false;
        if (Jdbc.one(connection, """
                SELECT digest FROM publication_blob WHERE media_kind = ? FETCH FIRST ROW ONLY
                """, row -> row.getBytes(1), H2PhotographRepository.MEDIA) != null) {
            throw new SQLException("H2 photograph schema is missing for existing photograph data");
        }
        return true;
    }

    private static void install(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(SCHEMA);
            statement.execute(TABLE);
            statement.execute(BLOB_INDEX);
            statement.execute(PENDING_INDEX);
        }
    }

    private H2PhotographSchema() {}
}
