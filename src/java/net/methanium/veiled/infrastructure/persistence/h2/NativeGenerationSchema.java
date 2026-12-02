package net.methanium.veiled.infrastructure.persistence.h2;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;

final class NativeGenerationSchema {
    private static final String SCHEMA = "CREATE SCHEMA VEILED_NATIVE";
    private static final String TABLE = """
        CREATE TABLE VEILED_NATIVE.MIGRATION (
            schema_version INT PRIMARY KEY CHECK (schema_version = 2),
            operation UUID NOT NULL,
            intent_sha256 VARCHAR(64) NOT NULL,
            fingerprint_contract VARCHAR(64) NOT NULL,
            implementation_sha256 VARCHAR(64) NOT NULL
        )
        """;
    static final String IMPLEMENTATION = PackageHashes.sha256(
        ("physical-v1-to-native-v2\n" + SCHEMA + TABLE).getBytes(StandardCharsets.UTF_8));

    record Identity(UUID operation, String intentSha256) {}

    static void install(Connection connection, Identity identity) throws SQLException {
        if (present(connection)) throw new SQLException("Native migration requires the registered v1 predecessor");
        Jdbc.update(connection, SCHEMA);
        Jdbc.update(connection, TABLE);
        Jdbc.update(connection, "INSERT INTO VEILED_NATIVE.MIGRATION VALUES (2, ?, ?, ?, ?)",
            identity.operation(), identity.intentSha256(), H2SchemaFingerprint.CONTRACT, IMPLEMENTATION);
    }

    static Identity verifyIfPresent(Connection connection, java.sql.Driver driver) throws SQLException {
        if (!present(connection)) return null;
        try (var reference = H2SourceDatabase.schemaReference(driver, SCHEMA, TABLE)) {
            if (!H2SchemaFingerprint.read(connection, H2SchemaFingerprint.Scope.NATIVE)
                    .matches(H2SchemaFingerprint.read(reference, H2SchemaFingerprint.Scope.NATIVE))) {
                throw new SQLException("Native generation schema differs");
            }
        }
        List<Identity> rows = Jdbc.rows(connection, """
            SELECT operation, intent_sha256, fingerprint_contract, implementation_sha256
            FROM VEILED_NATIVE.MIGRATION WHERE schema_version = 2
            """, row -> {
                String digest = row.getString(2);
                if (!digest.matches("[0-9a-f]{64}") || !H2SchemaFingerprint.CONTRACT.equals(row.getString(3))
                        || !IMPLEMENTATION.equals(row.getString(4))) throw new SQLException("Native generation receipt differs");
                return new Identity(row.getObject(1, UUID.class), digest);
            });
        if (rows.size() != 1) throw new SQLException("Missing native generation receipt");
        return rows.getFirst();
    }

    private static boolean present(Connection connection) throws SQLException {
        return Jdbc.one(connection, """
            SELECT schema_name FROM information_schema.schemata WHERE schema_name = 'VEILED_NATIVE'
            """, row -> row.getString(1)) != null;
    }

    private NativeGenerationSchema() {}
}
