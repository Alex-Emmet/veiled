package net.methanium.veiled.infrastructure.persistence.h2;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;

final class MapRetirements {
    static final String TABLE = """
        CREATE CACHED TABLE IF NOT EXISTS map_storage.retired_map (
            name VARCHAR(80) CONSTRAINT retired_map_name PRIMARY KEY,
            map_id UUID NOT NULL CONSTRAINT retired_map_source UNIQUE,
            draft_ordinal BIGINT NOT NULL,
            publication_id UUID,
            metadata_revision BIGINT NOT NULL,
            CONSTRAINT retired_map_revision_exists FOREIGN KEY (map_id, draft_ordinal) REFERENCES public.source_revision(map_id, ordinal)
        )
        """;

    static void commit(H2SourceDatabase database, PathSourceStorage.Retirement expected) throws SQLException {
        try {
            database.read(connection -> H2Transactions.write(connection, tx -> {
                var map = expected.draft().mapId();
                var draft = SourceEdits.lock(tx, map);
                var prior = find(tx, map);
                if (expected.equals(prior)) return null;
                Long metadata = Jdbc.one(tx, "SELECT draft_revision FROM map_storage.named_map WHERE name = ? AND map_id = ?",
                    row -> row.getLong(1), expected.name(), map);
                if (prior != null || draft.ordinal() != expected.draft().ordinal()
                        || Objects.requireNonNullElse(metadata, 0L) != expected.metadataRevision()
                        || !Objects.equals(PublicationRows.head(tx, map), expected.publication())) {
                    throw new SQLException("Map heads changed before retirement: " + expected.name());
                }
                Jdbc.update(tx, "INSERT INTO map_storage.retired_map VALUES (?, ?, ?, ?, ?)",
                    expected.name(), map, draft.ordinal(), expected.publication(), expected.metadataRevision());
                return null;
            }));
        } catch (SQLException failure) {
            var map = expected.draft().mapId();
            try {
                if (expected.equals(database.read(connection -> find(connection, map)))) return;
            } catch (SQLException lookupFailure) {
                failure.addSuppressed(lookupFailure);
            }
            throw failure;
        }
    }

    static List<PathSourceStorage.Retirement> entries(H2SourceDatabase database) throws SQLException {
        return database.read(connection -> Jdbc.rows(connection, "SELECT * FROM map_storage.retired_map", MapRetirements::read));
    }

    private static PathSourceStorage.Retirement find(Connection connection, UUID map) throws SQLException {
        return Jdbc.one(connection, "SELECT * FROM map_storage.retired_map WHERE map_id = ?", MapRetirements::read, map);
    }

    private static PathSourceStorage.Retirement read(java.sql.ResultSet row) throws SQLException {
        return new PathSourceStorage.Retirement(row.getString(1), new Revision(row.getObject(2, UUID.class), row.getLong(3)),
            row.getObject(4, UUID.class), row.getLong(5));
    }

    static boolean contains(Connection connection, UUID map) throws SQLException {
        return Jdbc.one(connection, "SELECT 1 FROM map_storage.retired_map WHERE map_id = ?", row -> row.getInt(1), map) != null;
    }

    private MapRetirements() {}
}
