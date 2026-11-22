package net.methanium.veiled.infrastructure.world.template;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class TemplateManifestTest {
    @TempDir Path root;

    @Test
    void theLegacyManifestIsReadWithoutWritingItsBytes() throws IOException {
        arrangeTemplate();
        byte[] stem = Files.readAllBytes(root.resolve("stem"));
        String legacy = """
            {"templateId":"test","revision":1,"stemSourceId":"minecraft:overworld",
            "files":{"stem":{"size":%d,"sha256":"%s"}}}
            """.formatted(stem.length, PackageHashes.sha256(stem));
        Path manifest = root.resolve("manifest.json");
        Files.writeString(manifest, legacy);

        TemplateManifest.validate(root, "test", 1, true);
        assertEquals(legacy, Files.readString(manifest));

        TemplateManifest.makePortable(root, "test", 1);
        var versioned = StrictJson.parse(Files.readAllBytes(manifest));
        assertEquals("veiled-template-manifest", versioned.get("documentType").getAsString());
        assertEquals(StrictJson.parse(legacy.getBytes(StandardCharsets.UTF_8)), versioned.getAsJsonObject("payload"));
    }

    @Test
    void futureWrongAndAmbiguousEnvelopesRemainUnchangedAfterRejection() throws IOException {
        arrangeTemplate();
        TemplateManifest.write(root, "test", 1, "minecraft:overworld");
        Path path = root.resolve("manifest.json");
        String versioned = Files.readString(path);
        var invalidDocuments = List.of(
            versioned.replace("\"formatVersion\": 1", "\"formatVersion\": 99"),
            versioned.replace("veiled-template-manifest", "unknown-template-document"),
            versioned.replace("\"templateId\":", "\"unknown\": null, \"templateId\":"),
            versioned.replace("\"revision\": 1", "\"revision\": 1, \"revision\": 1"));
        for (var malformed : invalidDocuments) {
            Files.writeString(path, malformed);
            assertThrows(TemplateManifest.InvalidManifest.class, () -> TemplateManifest.validate(root, "test", 1, true));
            assertEquals(malformed, Files.readString(path));
        }
    }

    private void arrangeTemplate() throws IOException {
        Files.createDirectories(root.resolve("dimension/region"));
        Files.writeString(root.resolve("stem"), "minecraft:overworld");
    }
}
