package net.methanium.veiled.map.packageio;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class PackageSourceLocksTest {
    @TempDir Path root;
    @Test void allPinsMustCloseBeforeAnImmutableSourceCanBeRemoved() throws Exception {
        Path file=root.resolve("source.lock");
        var first=PackageSourceLocks.acquire(file); var second=PackageSourceLocks.acquire(file);
        assertThrows(IOException.class,() -> PackageSourceLocks.exclusive(file));
        first.requestRelease().get();
        first.close();
        assertThrows(IOException.class,() -> PackageSourceLocks.exclusive(file));
        second.requestRelease().get();
        try (var exclusive=PackageSourceLocks.exclusive(file)) {
            assertThrows(java.nio.channels.OverlappingFileLockException.class,() -> PackageSourceLocks.acquire(file));
        }
        try (var available=PackageSourceLocks.acquire(file)) { assertNotNull(available); }
    }

    @Test
    void uncertainChannelCloseKeepsSharedAndExclusiveAdmissionClosed() throws Exception {
        var file = root.resolve("uncertain.lock");
        var closes = new AtomicInteger();
        var failure = new IOException("Uncertain channel close");
        var first = PackageSourceLocks.acquire(file, channel -> {
            closes.incrementAndGet();
            channel.close();
            throw failure;
        });
        var last = PackageSourceLocks.acquire(file);

        first.requestRelease().get();
        assertEquals(0, closes.get());
        var released = last.requestRelease();
        assertSame(failure, assertThrows(ExecutionException.class, released::get).getCause());
        assertSame(failure, assertThrows(IOException.class, last::close));
        assertEquals(1, closes.get());
        assertThrows(PackageInUseException.class, () -> PackageSourceLocks.acquire(file));
        assertThrows(PackageInUseException.class, () -> PackageSourceLocks.exclusive(file));
    }
}
