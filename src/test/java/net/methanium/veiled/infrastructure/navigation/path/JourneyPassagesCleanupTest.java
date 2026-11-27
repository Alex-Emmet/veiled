package net.methanium.veiled.infrastructure.navigation.path;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JourneyPassagesCleanupTest {
    @TempDir Path directory;

    @Test
    void failedDeletionRetainsTheOwnedPathAndStopsNewWrites() throws Exception {
        var owned = Files.createDirectory(directory.resolve("owned"));
        var blocker = Files.writeString(owned.resolve("blocker"), "injected deletion failure");
        var passages = new JourneyPassages();
        var path = JourneyPassages.class.getDeclaredField("path");
        path.setAccessible(true);
        path.set(passages, owned);
        assertThrows(IOException.class, passages::close);
        assertEquals(owned, path.get(passages));
        assertThrows(IOException.class, () -> passages.append(null));
        Files.delete(blocker);
        passages.close();
        assertNull(path.get(passages));
        assertFalse(Files.exists(owned));
    }
}
