package net.methanium.veiled.infrastructure.world.template;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import org.junit.jupiter.api.Tag;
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
            versioned.replace("INVENTORY_1", "INVENTORY_99"),
            versioned.replace("\"entryCount\":1", "\"entryCount\":2"),
            versioned.replace("\"templateId\":", "\"unknown\": null, \"templateId\":"),
            versioned.replace("\"revision\":1", "\"revision\":1, \"revision\":1"));
        for (var malformed : invalidDocuments) {
            Files.writeString(path, malformed);
            assertThrows(TemplateManifest.InvalidManifest.class, () -> TemplateManifest.validate(root, "test", 1, true));
            assertEquals(malformed, Files.readString(path));
        }
    }

    @Tag("large-fixture")
    @Test
    void streamedManifestRejectsUndeclaredFilesAndCorruptInventory() throws IOException {
        arrangeTemplate();
        Path region = root.resolve("dimension/region");
        for (int i = 0; i < 2050; i++) Files.createFile(region.resolve("r." + i + ".0.mca"));
        TemplateManifest.write(root, "test", 1, "minecraft:overworld");
        TemplateManifest.validate(root, "test", 1, true);
        Path manifest = root.resolve("manifest.json");
        var original = Files.readString(manifest);
        TemplateManifest.makePortable(root, "test", 1);
        assertEquals(original, Files.readString(manifest));

        Path extra = Files.createFile(region.resolve("extra.mca"));
        assertThrows(TemplateManifest.InvalidManifest.class, () -> TemplateManifest.validate(root, "test", 1, false));
        Files.delete(extra);
        Files.writeString(manifest, original.replaceFirst("(\\t0\\t)[0-9a-f]{64}", "$1" + "f".repeat(64)));
        assertThrows(TemplateManifest.InvalidManifest.class, () -> TemplateManifest.validate(root, "test", 1, false));
    }

    private void arrangeTemplate() throws IOException {
        Files.createDirectories(root.resolve("dimension/region"));
        Files.writeString(root.resolve("stem"), "minecraft:overworld");
    }
}
