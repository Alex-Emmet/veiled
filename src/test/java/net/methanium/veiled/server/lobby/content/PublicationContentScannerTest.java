package net.methanium.veiled.server.lobby.content;

import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class PublicationContentScannerTest {
    @TempDir Path root;

    @Test void injectedFileAdmissionCoversBothDimensions() throws IOException {
        var authoring = template("authoring");
        var runtime = template("runtime");
        var scanner = scanner(1, Long.MAX_VALUE, Long.MAX_VALUE);
        assertTrue(assertThrows(IOException.class, () -> scanner.scan(authoring, runtime))
            .getMessage().contains("file limit"));
        assertEquals(2, scanner.progress().filesScanned());
    }

    @Test void reportsStoredAndDecodedProgressAcrossDimensions() throws IOException {
        var authoring = template("authoring");
        var runtime = template("runtime");
        Files.createDirectory(authoring.resolve("dimension/entities"));
        Files.copy(authoring.resolve("dimension/region/r.0.0.mca"), authoring.resolve("dimension/entities/r.0.0.mca"));
        var scanner = scanner(3, 36_864, 12_288);
        scanner.scan(authoring, runtime);
        assertEquals(3, scanner.progress().filesScanned());
        assertEquals(3, scanner.progress().recordsScanned());
        assertEquals(2, scanner.progress().terrainRecordsScanned());
        assertEquals(36_864, scanner.progress().storedBytes());
        assertTrue(scanner.progress().decodedBytes() > 0);
    }

    @Test void enforcesInjectedStoredByteAdmission() throws IOException {
        var authoring = template("authoring");
        var runtime = template("runtime");
        assertTrue(assertThrows(IOException.class, () -> scanner(2, 24_575, 12_288).scan(authoring, runtime))
            .getMessage().contains("byte limit"));
        assertTrue(assertThrows(IOException.class, () -> scanner(2, 24_576, 12_287).scan(authoring, runtime))
            .getMessage().contains("byte limit"));
    }

    @Test void generousAdmissionStillRejectsMalformedRecords() throws IOException {
        var authoring = template("authoring");
        var runtime = template("runtime");
        var region = authoring.resolve("dimension/region/r.0.0.mca");
        byte[] bytes = Files.readAllBytes(region);
        bytes[8196] = 127;
        Files.write(region, bytes);
        assertTrue(assertThrows(IOException.class,
            () -> scanner(Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE).scan(authoring, runtime))
            .getMessage().contains("Invalid region chunk header"));
    }

    @Test void generousAdmissionStillRejectsDeepNbtRecords() throws IOException {
        var chunk = new CompoundTag();
        var nested = chunk;
        for (int depth = 0; depth < 70; depth++) {
            var child = new CompoundTag();
            nested.put("nested", child);
            nested = child;
        }
        var authoring = template("authoring", chunk);
        var runtime = template("runtime");
        assertTrue(assertThrows(IOException.class,
            () -> scanner(Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE).scan(authoring, runtime))
            .getMessage().contains("Invalid or oversized region chunk NBT"));
    }

    @Test void generousAdmissionStillRejectsUnattributedExternalRecords() throws IOException {
        var authoring = template("authoring");
        var runtime = template("runtime");
        Files.write(authoring.resolve("dimension/region/c.0.0.mcc"), new byte[] {1});
        assertTrue(assertThrows(IOException.class,
            () -> scanner(Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE).scan(authoring, runtime))
            .getMessage().contains("Unattributed external"));
    }

    private PublicationContentScanner scanner(long files, long expandedBytes, long fileBytes) {
        var host = new HostContentSnapshot(Map.of(), Map.of(), Map.of(), "acoustic-test", "navigation-test");
        return new PublicationContentScanner(host, new IoCancellation(),
            new PackageLimits(files, Long.MAX_VALUE, expandedBytes, fileBytes, 1024));
    }

    private Path template(String name) throws IOException {
        return template(name, new CompoundTag());
    }

    private Path template(String name, CompoundTag chunk) throws IOException {
        SharedConstants.tryDetectVersion();
        var template = root.resolve(name);
        var folder = Files.createDirectories(template.resolve("dimension/region"));
        var raw = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(raw)) {
            NbtIo.write(NbtUtils.addCurrentDataVersion(chunk), output);
        }
        var region = ByteBuffer.allocate(4096 * 3);
        region.putInt((2 << 8) | 1);
        region.position(8192);
        region.putInt(raw.size() + 1).put((byte) 3).put(raw.toByteArray());
        Files.write(folder.resolve("r.0.0.mca"), region.array());
        return template;
    }
}
