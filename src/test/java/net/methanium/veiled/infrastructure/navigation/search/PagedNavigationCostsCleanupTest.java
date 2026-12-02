package net.methanium.veiled.infrastructure.navigation.search;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PagedNavigationCostsCleanupTest {
    @TempDir Path directory;

    @Test
    void failedDeletionRetainsTheOwnedPathForRetry() throws Exception {
        var owned = Files.createDirectory(directory.resolve("owned"));
        var blocker = Files.writeString(owned.resolve("blocker"), "injected deletion failure");
        var costs = new PagedNavigationCosts(1, directory);
        var path = PagedNavigationCosts.class.getDeclaredField("path");
        path.setAccessible(true);
        path.set(costs, owned);
        assertThrows(IOException.class, costs::close);
        assertEquals(owned, path.get(costs));
        Files.delete(blocker);
        costs.close();
        assertNull(path.get(costs));
        assertFalse(Files.exists(owned));
    }
}
