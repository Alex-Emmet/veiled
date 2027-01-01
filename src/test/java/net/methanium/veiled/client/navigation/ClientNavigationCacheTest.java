package net.methanium.veiled.client.navigation;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.Random;
import net.methanium.veiled.infrastructure.navigation.direction.PieceBytes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ClientNavigationCacheTest {
    @TempDir Path directory;

    private static byte[] piece(long seed) {
        var raw = new byte[1000];
        new Random(seed).nextBytes(raw);
        return raw;
    }

    private static String store(ClientNavigationCache cache, byte[] raw) {
        cache.store(PieceBytes.hash(raw), PieceBytes.compress(raw));
        return PieceBytes.hash(raw);
    }

    private List<Path> files() throws IOException {
        if (!Files.exists(directory.resolve("pieces"))) return List.of();
        try (var files = Files.walk(directory.resolve("pieces"))) {
            return files.filter(Files::isRegularFile).toList();
        }
    }

    private ClientNavigationCache cache(long limit) { return new ClientNavigationCache(directory.resolve("pieces"), () -> limit); }

    @Test
    void aStoredPieceSurvivesARestart() throws Exception {
        var hash = store(cache(1 << 20), piece(1));
        assertArrayEquals(piece(1), cache(1 << 20).load(hash, 1000));
        assertNull(cache(1 << 20).load(PieceBytes.hash(piece(2)), 1000));
    }

    @Test
    void aDamagedPieceIsDeletedSoItIsDownloadedAgain() throws Exception {
        var hash = store(cache(1 << 20), piece(1));
        var file = files().getFirst();
        var bytes = Files.readAllBytes(file);
        bytes[bytes.length / 2] ^= 1;
        Files.write(file, bytes);

        assertNull(cache(1 << 20).load(hash, 1000));
        assertFalse(Files.exists(file));
    }

    @Test
    void theOldestPiecesMakeRoomForNewOnes() throws Exception {
        var cache = cache(3500);
        var hashes = new String[4];
        for (int index = 0; index < 3; index++) hashes[index] = store(cache, piece(index));
        for (int index = 0; index < 3; index++) {
            String hash = hashes[index];
            var file = files().stream().filter(path -> path.getFileName().toString().startsWith(hash)).findFirst().orElseThrow();
            Files.setLastModifiedTime(file, FileTime.from(Instant.now().minusSeconds(100 - index)));
        }
        assertNotNull(cache.load(hashes[0], 1000));

        hashes[3] = store(cache, piece(3));
        assertNull(cache.load(hashes[1], 1000));
        assertNotNull(cache.load(hashes[0], 1000));
        assertNotNull(cache.load(hashes[3], 1000));
    }

    @Test
    void aLimitOfZeroTurnsTheCacheOff() throws Exception {
        var cache = cache(0);
        assertNull(cache.load(store(cache, piece(1)), 1000));
        assertEquals(List.of(), files());
    }
}
