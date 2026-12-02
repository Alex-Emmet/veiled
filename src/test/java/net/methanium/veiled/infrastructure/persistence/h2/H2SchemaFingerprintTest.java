package net.methanium.veiled.infrastructure.persistence.h2;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.sql.Connection;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class H2SchemaFingerprintTest {
    @TempDir Path directory;

    @Test
    void pinnedScriptsExcludeStatisticsAndSurviveReopenAcrossScopes() throws Exception {
        var driver = new org.h2.Driver();
        String url = "jdbc:h2:file:" + directory.resolve("structure") + ";DB_CLOSE_ON_EXIT=FALSE";
        var before = new java.util.EnumMap<H2SchemaFingerprint.Scope, H2SchemaFingerprint.CanonicalSchema>(H2SchemaFingerprint.Scope.class);
        try (var connection = driver.connect(url, new java.util.Properties()); var statement = connection.createStatement()) {
            for (String schema : List.of("PUBLIC", "MAP_STORAGE", "PHOTOGRAPH_STORAGE", "VEILED_NATIVE")) {
                if (!schema.equals("PUBLIC")) statement.execute("CREATE SCHEMA " + schema);
                statement.execute("CREATE TABLE " + schema + ".parent (id INT PRIMARY KEY)");
                statement.execute("CREATE TABLE " + schema + ".child (id INT REFERENCES " + schema
                    + ".parent(id), \"SELECTIVITY\" VARCHAR DEFAULT 'it''s SELECTIVITY 7, a' NOT NULL,"
                    + " amount DECIMAL(10, 2) DEFAULT 1 CHECK (amount > 0))");
                statement.execute("CREATE INDEX " + schema + ".child_amount ON " + schema + ".child(amount)");
                statement.execute("INSERT INTO " + schema + ".parent SELECT X FROM SYSTEM_RANGE(1, 100)");
                statement.execute("INSERT INTO " + schema + ".child(id) SELECT X FROM SYSTEM_RANGE(1, 100)");
            }
            connection.setAutoCommit(false);
            connection.commit();
            for (var scope : H2SchemaFingerprint.Scope.values()) before.put(scope, H2SchemaFingerprint.read(connection, scope));
            var raw = H2SchemaFingerprint.script(connection, H2SchemaFingerprint.Scope.PROFILE);
            statement.execute("ANALYZE SAMPLE_SIZE 0");
            assertNotEquals(raw, H2SchemaFingerprint.script(connection, H2SchemaFingerprint.Scope.PROFILE));
            for (var scope : before.keySet()) assertTrue(before.get(scope).matches(H2SchemaFingerprint.read(connection, scope)));
        }
        try (var connection = driver.connect(url, new java.util.Properties())) {
            for (var scope : before.keySet()) assertTrue(before.get(scope).matches(H2SchemaFingerprint.read(connection, scope)));
            try (var statement = connection.createStatement(); var rows = statement.executeQuery("SELECT COUNT(*) FROM PUBLIC.child")) {
                assertTrue(rows.next());
                assertEquals(100, rows.getInt(1));
            }
            assertTamper(connection, "ALTER TABLE PUBLIC.child ALTER COLUMN amount SET DEFAULT 2");
            assertTamper(connection, "ALTER TABLE PUBLIC.child ALTER COLUMN amount SET DATA TYPE DECIMAL(12, 2)");
            assertTamper(connection, "ALTER TABLE PUBLIC.child ADD CHECK (amount < 10)");
            assertTamper(connection, "CREATE UNIQUE INDEX PUBLIC.child_id ON PUBLIC.child(id)");
            assertTamper(connection, "ALTER TABLE PUBLIC.child ALTER COLUMN id SET NOT NULL");
            assertTamper(connection, "ALTER TABLE PUBLIC.child ADD CONSTRAINT extra_fk FOREIGN KEY(id) REFERENCES PUBLIC.parent(id)");
            assertTamper(connection, "CREATE TABLE PUBLIC.unexpected(id INT)");
        }
    }

    @Test
    void acceptsCompletePinnedDriverFixtures() throws Exception {
        var before = fixture("before");
        var after = fixture("after");
        assertNotEquals(before, after);
        assertLegacyDigest("before", before);
        assertLegacyDigest("after", after);
        assertTrue(H2SchemaFingerprint.canonicalize(before).matches(H2SchemaFingerprint.canonicalize(after)));
    }

    private static void assertLegacyDigest(String name, List<String> script) throws Exception {
        String legacy = script.stream().filter(command -> !command.startsWith("--")).sorted()
            .collect(java.util.stream.Collectors.joining("\n"));
        String digest = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
            .digest(legacy.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        try (var resource = H2SchemaFingerprintTest.class.getResourceAsStream(
                "/veiled-persistence/schema-fingerprint/" + name + ".sha256")) {
            assertNotNull(resource);
            assertEquals(new String(resource.readAllBytes(), java.nio.charset.StandardCharsets.US_ASCII).strip(), digest);
        }
    }

    private static List<String> fixture(String name) throws Exception {
        try (var resource = H2SchemaFingerprintTest.class.getResourceAsStream(
                "/veiled-persistence/schema-fingerprint/" + name + ".sql")) {
            assertNotNull(resource);
            String sql = new String(resource.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            return java.util.Arrays.stream(sql.split("(?<=;)\\s*")).toList();
        }
    }

    @Test
    void preservesQuotedValuesAndRejectsUnsupportedGrammar() {
        var left = canonical("CREATE MEMORY TABLE \"T\" (\"SELECTIVITY\" VARCHAR DEFAULT 'it''s SELECTIVITY 7, a' NOT NULL);");
        var right = canonical("CREATE CACHED TABLE \"T\" (\"SELECTIVITY\" VARCHAR DEFAULT 'it''s SELECTIVITY 7, a' SELECTIVITY 9 NOT NULL);");
        assertTrue(left.matches(right));
        assertFalse(left.matches(canonical("CREATE CACHED TABLE \"T\" (\"SELECTIVITY\" VARCHAR DEFAULT 'changed' NOT NULL);")));
        assertFalse(left.matches(new H2SchemaFingerprint.CanonicalSchema("another-contract", left.statements(), left.sha256())));
        byte[] bytes = left.sha256();
        bytes[0] ^= 1;
        assertTrue(left.matches(right));
        assertThrows(H2SchemaFingerprint.UnsupportedGrammarException.class, () -> canonical("CREATE TABLE T(X VARCHAR DEFAULT $$text$$)"));
        assertThrows(H2SchemaFingerprint.UnsupportedGrammarException.class, () -> canonical("CREATE CACHED TABLE \"T\" (\"X\" INT SELECTIVITY 2 DEFAULT 1)"));
    }

    private static H2SchemaFingerprint.CanonicalSchema canonical(String sql) {
        return H2SchemaFingerprint.canonicalize(List.of(sql));
    }

    private static void assertTamper(Connection connection, String sql) throws Exception {
        var before = H2SchemaFingerprint.read(connection, H2SchemaFingerprint.Scope.PROFILE);
        try (var statement = connection.createStatement()) { statement.execute(sql); }
        assertFalse(before.matches(H2SchemaFingerprint.read(connection, H2SchemaFingerprint.Scope.PROFILE)), sql);
    }
}
