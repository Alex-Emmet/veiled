package net.methanium.veiled.hosting.catalogue;

import net.methanium.veiled.hosting.catalogue.archive.PackageFile;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StrictJsonTest {
    @Test void rejectsDuplicateKeysAndTrailingDocuments() {
        for (String text : new String[] {"{\"x\":1,\"x\":2}", "{}{}", "{\"x\":NaN}", "{\"x\":1,}", "{/* comment */}"}) {
            assertThrows(IOException.class, () -> StrictJson.parse(text.getBytes(StandardCharsets.UTF_8)));
        }
        assertThrows(IOException.class, () -> StrictJson.parse(new byte[] {'{', '"', (byte) 0xff, '"', ':', '0', '}'}));
    }

    @Test void requiresExactNumericTypesAndKnownFields() throws IOException {
        for (String text : new String[] {
                "{\"path\":\"a\",\"bytes\":1.5,\"sha256\":\"" + "a".repeat(64) + "\"}",
                "{\"path\":\"a\",\"bytes\":\"1\",\"sha256\":\"" + "a".repeat(64) + "\"}",
                "{\"path\":\"a\",\"bytes\":1,\"sha256\":\"" + "a".repeat(64) + "\",\"other\":0}"}) {
            var json = StrictJson.parse(text.getBytes(StandardCharsets.UTF_8));
            assertThrows(IOException.class, () -> StrictJson.decode(json, PackageFile.class));
        }
    }

    @Test void rejectsNonportablePaths() {
        for (String path : new String[] {"../a", "/a", "C:/a", "a\\b", "a//b", "a/./b", "a/../b", "CON.txt", "a.", "a/NUL", "a:b"}) {
            assertThrows(IllegalArgumentException.class, () -> PackagePaths.requireCanonical(path), path);
        }
        assertEquals("dimension/region/r.-1.2.mca", PackagePaths.requireCanonical("dimension/region/r.-1.2.mca"));
    }
}
