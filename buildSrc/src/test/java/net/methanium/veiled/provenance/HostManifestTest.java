package net.methanium.veiled.provenance;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HostManifestTest {
    private static final HostManifest.Input FIRST = new HostManifest.Input("source", "src/First.java", 1, "a".repeat(64));
    private static final HostManifest.Input SECOND = new HostManifest.Input("resource", "src/second.json", 2, "b".repeat(64));

    @Test void manifestHasAStableOrderAndVersionedFraming() throws IOException {
        var facts = Map.of("profile", "development", "compiler", "25");
        var canonical = HostManifest.encode(facts, List.of(FIRST, SECOND));
        assertArrayEquals(canonical, HostManifest.encode(facts, List.of(SECOND, FIRST)));

        try (var input = new DataInputStream(new ByteArrayInputStream(canonical))) {
            assertEquals("veiled-host-provenance", string(input));
            assertEquals(2, input.readInt());
            assertEquals(2, input.readInt());
            assertEquals("compiler", string(input));
            assertEquals("25", string(input));
            assertEquals("profile", string(input));
            assertEquals("development", string(input));
            assertEquals(2, input.readInt());
            assertEquals("resource", string(input));
            assertEquals("src/second.json", string(input));
            assertEquals(2L, input.readLong());
            assertEquals(32, input.readNBytes(32).length);
        }
    }

    @Test void identityAndContentAreEachPartOfTheDigest() throws IOException {
        String original = fingerprint(FIRST);
        assertNotEquals(original, fingerprint(new HostManifest.Input("source", "src/Renamed.java", 1, FIRST.sha256())));
        assertNotEquals(original, fingerprint(new HostManifest.Input("source", FIRST.logicalName(), 1, SECOND.sha256())));
        assertThrows(IOException.class, () -> HostManifest.encode(Map.of(), List.of(FIRST, FIRST)));
        assertThrows(IllegalArgumentException.class, () -> new HostManifest.Input("source", "../First.java", 1, FIRST.sha256()));
    }

    private static String fingerprint(HostManifest.Input input) throws IOException {
        return HostManifest.fingerprint(HostManifest.encode(Map.of(), List.of(input)));
    }

    private static String string(DataInputStream input) throws IOException {
        return new String(input.readNBytes(input.readInt()), StandardCharsets.UTF_8);
    }
}
