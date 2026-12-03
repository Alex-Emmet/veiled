package net.methanium.veiled.infrastructure.persistence.h2;

import java.sql.Connection;
import java.sql.Driver;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.infrastructure.persistence.cartography.NamedDraftCartography;

final class NamedMapSchema {
    private static final H2SchemaFingerprint.Scope SCOPE = H2SchemaFingerprint.Scope.MAP_STORAGE;
    private static final String HISTORICAL = "CREATE CONSTANT map_storage.cartography_layout_version VALUE 2";
    private static final String CURRENT = "CREATE CONSTANT map_storage.cartography_layout_version VALUE 3";
    private static final String DROP_VERSION = "DROP CONSTANT map_storage.cartography_layout_version";
    private static final String MIGRATION = "CREATE CONSTANT map_storage.cartography_block_migration VALUE 1";
    private static final String END_MIGRATION = "DROP CONSTANT map_storage.cartography_block_migration";
    private static final String INDEXING = "CREATE CONSTANT map_storage.cartography_index_migration VALUE 1";
    private static final String END_INDEXING = "DROP CONSTANT map_storage.cartography_index_migration";
    private static final List<String> UPGRADES = List.of(MIGRATION, NamedDraftCartography.BLOCK_TABLE,
        NamedDraftCartography.SLOT_TABLE, HISTORICAL, END_MIGRATION,
        INDEXING, NamedDraftCartography.INDEXED_SLOT_TABLE, NamedDraftCartography.PAGE_INDEX_TABLE,
        DROP_VERSION, CURRENT, END_INDEXING);

    static void configure(Connection connection, Driver driver, boolean create, String namedMapTable) throws SQLException {
        var archiveLayout = List.of("CREATE SCHEMA map_storage AUTHORIZATION sa", namedMapTable,
            MapRetirements.TABLE, NamedDraftCartography.TABLE);
        var blockLayout = List.of(NamedDraftCartography.BLOCK_TABLE, NamedDraftCartography.SLOT_TABLE,
            NamedDraftCartography.INDEXED_SLOT_TABLE, NamedDraftCartography.PAGE_INDEX_TABLE);
        try (var reference = H2SourceDatabase.schemaReference(driver, "CREATE TABLE map_catalog (map_id UUID PRIMARY KEY)",
                "CREATE TABLE source_revision (map_id UUID, ordinal BIGINT, PRIMARY KEY (map_id, ordinal))")) {
            execute(reference, archiveLayout);
            var stages = new ArrayList<H2SchemaFingerprint.CanonicalSchema>();
            for (String step : UPGRADES) {
                stages.add(H2SchemaFingerprint.read(reference, SCOPE));
                Jdbc.update(reference, step);
            }
            var expected = H2SchemaFingerprint.read(reference, SCOPE);
            Jdbc.update(reference, "DROP TABLE map_storage.cartography_page_indexed");
            Jdbc.update(reference, "DROP TABLE map_storage.cartography_slot_indexed");
            Jdbc.update(reference, DROP_VERSION);
            var unmarkedBlocks = H2SchemaFingerprint.read(reference, SCOPE);

            if (create) {
                execute(connection, archiveLayout);
                execute(connection, blockLayout);
                Jdbc.update(connection, CURRENT);
            } else {
                var actual = H2SchemaFingerprint.read(connection, SCOPE);
                if (actual.matches(expected)) return;
                if (actual.matches(unmarkedBlocks)) {
                    Jdbc.update(connection, HISTORICAL);
                    actual = H2SchemaFingerprint.read(connection, SCOPE);
                }
                int step = 0;
                while (step < stages.size() && !actual.matches(stages.get(step))) step++;
                if (step == stages.size()) throw mismatch();
                if (step == 0) NamedDraftCartography.verifyArchiveDrafts(connection);
                execute(connection, UPGRADES.subList(step, UPGRADES.size()));
            }
            if (!H2SchemaFingerprint.read(connection, SCOPE).matches(expected)) throw mismatch();
        }
    }

    private static void execute(Connection connection, List<String> commands) throws SQLException {
        try (var statement = connection.createStatement()) {
            for (String command : commands) statement.execute(command);
        }
    }

    private static SQLException mismatch() { return new SQLException("H2 named map schema differs"); }

    private NamedMapSchema() {}
}
