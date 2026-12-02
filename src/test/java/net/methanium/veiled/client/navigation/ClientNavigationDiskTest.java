package net.methanium.veiled.client.navigation;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ClientNavigationDiskTest {
    @Test void reservationsCountAcrossOwnersAndEvictionSkipsPinnedEntries(@TempDir Path directory) throws Exception {
        var cancellation = new IoCancellation();
        var entry = directory.resolve("a".repeat(64) + ".bin");
        try (var first = new ClientNavigationDisk(directory); var second = new ClientNavigationDisk(directory)) {
            Files.write(entry, new byte[8]);
            try (var pin = first.pin("a".repeat(64))) {
                assertNotNull(pin);
                assertNull(second.reserve(25, 32, cancellation));
                assertTrue(Files.exists(entry));
            }
            try (var stage = second.reserve(25, 32, cancellation)) {
                assertNotNull(stage);
                assertFalse(Files.exists(entry));
                assertNull(first.reserve(8, 32, cancellation));
            }
            try (var admitted = first.reserve(32, 32, cancellation)) {
                assertNotNull(admitted);
            }
        }
        assertFalse(ClientNavigationDisk.fits(Long.MAX_VALUE, 1, 0, Long.MAX_VALUE));
    }

    @Test void recoversDeadProcessStagingAndLeavesTheLiveProcess(@TempDir Path directory) throws Exception {
        var staging = Files.createDirectories(directory.resolve("staging/v1"));
        var live = staging.resolve(UUID.randomUUID().toString());
        var dead = staging.resolve(UUID.randomUUID().toString());
        var legacy = Files.write(directory.resolve("navigation-legacy.tmp"), new byte[1]);
        var recovered = Files.write(directory.resolve("f".repeat(64) + ".bin"), new byte[4]);

        var liveProcess = startProcess(live, false);
        try {
            var deadProcess = startProcess(dead, true);
            stop(deadProcess);
            var cancellation = new IoCancellation();
            try (var cache = new ClientNavigationDisk(directory)) {
                cache.recover(cancellation);
                assertFalse(Files.exists(dead));
                assertTrue(Files.exists(live));
                assertTrue(Files.exists(recovered));
                assertTrue(Files.exists(legacy));
                assertNull(cache.reserve(1, 12, cancellation));
            }
        } finally {
            stop(liveProcess);
        }
        try (var next = new ClientNavigationDisk(directory)) {
            next.recover(new IoCancellation());
            assertFalse(Files.exists(live));
        }
    }

    private static Process startProcess(Path owner, boolean promoting) throws Exception {
        var java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var classpath = Path.of(HoldingProcess.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        var process = new ProcessBuilder(java, "-cp", classpath, HoldingProcess.class.getName(),
            owner.toString(), Boolean.toString(promoting)).redirectErrorStream(true).start();
        try {
            var output = CompletableFuture.supplyAsync(() -> {
                try { return process.inputReader().readLine(); }
                catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
            }).get(5, TimeUnit.SECONDS);
            if (!"locked".equals(output)) throw new IllegalStateException("Cache owner did not start: " + output);
            return process;
        } catch (Exception failure) {
            stop(process);
            throw failure;
        }
    }

    private static void stop(Process process) throws InterruptedException {
        process.destroyForcibly();
        assertTrue(process.waitFor(5, TimeUnit.SECONDS));
    }

    public static final class HoldingProcess {
        public static void main(String[] args) throws Exception {
            var owner = Files.createDirectory(Path.of(args[0]));
            try (var channel = FileChannel.open(owner.resolve("owner.lock"),
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE); var lock = channel.lock()) {
                var stage = owner.resolve(UUID.randomUUID().toString());
                boolean promoting = Boolean.parseBoolean(args[1]);
                Files.writeString(stage.resolveSibling(stage.getFileName() + ".receipt"),
                    promoting ? "8\n" + "f".repeat(64) : "12");
                if (!promoting) Files.write(stage.resolveSibling(stage.getFileName() + ".part"), new byte[2]);
                System.out.println("locked");
                System.in.read();
            }
        }
    }
}
