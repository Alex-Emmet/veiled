package net.methanium.veiled.map.packageio;

import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class PackageSourceLocksTest {
    @TempDir Path root;
    @Test void allPinsMustCloseBeforeAnImmutableSourceCanBeRemoved() throws Exception {
        Path file=root.resolve("source.lock");
        var first=PackageSourceLocks.acquire(file); var second=PackageSourceLocks.acquire(file);
        assertThrows(IOException.class,() -> PackageSourceLocks.exclusive(file));
        first.close(); first.close();
        assertThrows(IOException.class,() -> PackageSourceLocks.exclusive(file));
        second.close();
        try (var exclusive=PackageSourceLocks.exclusive(file)) {
            assertThrows(java.nio.channels.OverlappingFileLockException.class,() -> PackageSourceLocks.acquire(file));
        }
        try (var available=PackageSourceLocks.acquire(file)) { assertNotNull(available); }
    }
}
