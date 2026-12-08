package net.methanium.veiled.relay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class CatalogueRetentionTest {
    @TempDir Path root;

    @Test void cliReplansUnderLockAndRetainsRollbackAndObjects() throws Exception {
        var store = new CatalogueStore(root);
        String retired = publish(store, "retired");
        String rollback = publish(store, "rollback");
        String active = publish(store, "active");
        Path legacy = Files.writeString(store.generationDirectory().resolve("legacy.index"), "legacy");
        Path corrupt = Files.writeString(store.generationFile("a".repeat(64)), "bad digest");
        byte[] nonDatabase = {1, 2, 3};
        Path invalid = Files.write(store.generationFile(PackageHashes.sha256(nonDatabase)), nonDatabase);
        Path symlink = Files.createSymbolicLink(store.generationFile("b".repeat(64)), store.generationFile(rollback));
        Path directory = Files.createDirectory(store.generationFile("c".repeat(64)));
        Path pack = store.object("map-packages", "1".repeat(64));
        Path media = store.object("map-media", "2".repeat(64));
        for (Path object : List.of(pack, media)) {
            Files.createDirectories(object.getParent());
            Files.writeString(object, "referenced by releases");
        }

        var dryRun = store.collectRetiredGenerations(Set.of(rollback), false);
        assertEquals(active, dryRun.plan().active());
        assertEquals(List.of(retired), identities(dryRun.plan()));
        assertEquals(List.of(), dryRun.removed());
        assertEquals(5, dryRun.plan().ignored().size());
        Path config = configurationFile(root);
        RelayMain.main(new String[] {"catalogue", "retention", "--config", config.toString(), "--retain", rollback});
        assertTrue(Files.exists(store.generationFile(retired)));

        activate(root, retired);
        RelayMain.main(new String[] {"catalogue", "retention", "--config", config.toString(), "--retain", rollback, "--apply"});
        assertTrue(Files.exists(store.generationFile(retired)));
        assertTrue(Files.exists(store.generationFile(rollback)));
        assertFalse(Files.exists(store.generationFile(active)));
        for (Path item : List.of(legacy, corrupt, invalid, symlink, directory, pack, media)) assertTrue(Files.exists(item));
    }

    @Test void serveBlocksOfflineCollectionUntilDirectClose() throws Exception {
        var store = new CatalogueStore(root);
        String previous = publishRetiredGeneration(store);
        try (var server = server()) {
            assertTrue(server.ready());
            assertBusy(store);
            Path alias = Files.createSymbolicLink(root.resolve("alias"), root);
            assertBusy(new CatalogueStore(alias));
            assertFalse(availableToAnotherProcess(root.resolve(".catalogue-use.lock")));
            assertTrue(Files.exists(store.generationFile(previous)));
        }

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            while (!availableToAnotherProcess(root.resolve(".catalogue-use.lock"))) Thread.sleep(10);
        });
        assertEquals(List.of(previous), store.collectRetiredGenerations(Set.of(), true).removed());
    }

    @Test void publisherBusyFailsWithoutRemovingAGeneration() throws Exception {
        var store = new CatalogueStore(root);
        String previous = publishRetiredGeneration(store);
        try (var lock = store.publisherLock(true)) {
            var failure = assertThrows(IOException.class, () -> store.collectRetiredGenerations(Set.of(), true));
            assertEquals("Catalogue publisher is busy", failure.getMessage());
            assertFalse(availableToAnotherProcess(root.resolve(".publisher.lock")));
            assertTrue(Files.exists(store.generationFile(previous)));
        }
        assertEquals(List.of(previous), store.collectRetiredGenerations(Set.of(), true).removed());
    }

    @Test void externallyHeldGatesRejectPlanAndApply() throws Exception {
        var store = new CatalogueStore(root);
        String previous = publishRetiredGeneration(store);
        assertExternalGateBusy(store, ".catalogue-use.lock", "Catalogue is already in use");
        assertExternalGateBusy(store, ".publisher.lock", "Catalogue publisher is busy");
        assertTrue(Files.exists(store.generationFile(previous)));
        assertEquals(List.of(previous), store.collectRetiredGenerations(Set.of(), true).removed());
    }

    @Test void partialRemovalReportsOnlyCompletedDeletes() throws Exception {
        var store = new CatalogueStore(root);
        publish(store, "first");
        publish(store, "second");
        publish(store, "active");
        var plan = store.collectRetiredGenerations(Set.of(), false).plan();
        var expected = identities(plan);
        var report = CatalogueRetention.apply(store, plan, path -> {
            if (path.equals(store.generationFile(expected.getLast()))) throw new IOException("Simulated delete failure");
            Files.delete(path);
        });
        assertEquals(List.of(expected.getFirst()), report.removed());
        assertEquals(new CatalogueRetention.Failure(expected.getLast(), "Simulated delete failure"), report.failure());
        assertEquals(List.of(expected.getLast()), identities(store.collectRetiredGenerations(Set.of(), false).plan()));
    }

    @Test void applyingAPlanRejectsAChangedActivation() throws Exception {
        var store = new CatalogueStore(root);
        String previous = publishRetiredGeneration(store);
        var plan = store.collectRetiredGenerations(Set.of(), false).plan();
        activate(root, previous);
        var report = CatalogueRetention.apply(store, plan, Files::delete);
        assertEquals(List.of(), report.removed());
        assertEquals(new CatalogueRetention.Failure(previous, "Catalogue activation changed during retention"), report.failure());
        assertTrue(Files.exists(store.generationFile(previous)));
    }

    @Test void planRejectsRetainedAndDuplicateCandidates() {
        String active = "a".repeat(64);
        var rollback = new CatalogueRetention.Candidate("b".repeat(64), 100);
        var inactive = new CatalogueRetention.Candidate("c".repeat(64), 200);
        var retained = List.of(active, rollback.identity());
        for (var candidates : List.of(List.of(rollback), List.of(inactive, inactive))) {
            assertThrows(IllegalArgumentException.class,
                () -> new CatalogueRetention.Plan(active, retained, candidates, List.of()));
        }
    }

    @Test void interruptedStopWaitKeepsGateUntilContentReaderExits() throws Exception {
        var store = new CatalogueStore(root);
        String previous = publish(store, "previous");
        var entered = new CountDownLatch(1);
        var release = new CompletableFuture<Void>();
        var read = new CompletableFuture<Integer>();
        try (var server = server()) {
            var field = CatalogueServer.class.getDeclaredField("content");
            field.setAccessible(true);
            ((ThreadPoolExecutor) field.get(server)).execute(() -> {
                try (var db = CatalogueDatabase.open(store.generationDirectory().resolve(previous), true, true);
                        var query = CatalogueDatabase.query(db, "SELECT version FROM catalogue_format");
                        var rows = query.executeQuery()) {
                    entered.countDown();
                    release.join();
                    Thread.interrupted();
                    if (!rows.next()) throw new IOException("Catalogue format row disappeared");
                    read.complete(rows.getInt(1));
                } catch (Exception failure) {
                    read.completeExceptionally(failure);
                }
            });
            try {
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                publish(store, "active");
                var stopped = server.requestStop();
                server.termination().toCompletableFuture().get(5, TimeUnit.SECONDS);
                assertThrows(TimeoutException.class, () -> stopped.get(10, TimeUnit.MILLISECONDS));
                Thread.currentThread().interrupt();
                try { assertThrows(InterruptedException.class, server::awaitLocalStop); }
                finally { Thread.interrupted(); }
                assertBusy(store);
                assertTrue(Files.exists(store.generationFile(previous)));
                release.complete(null);
                assertEquals(1, read.get(5, TimeUnit.SECONDS));
                stopped.get(5, TimeUnit.SECONDS);
            } finally {
                release.complete(null);
            }
        }
        assertEquals(List.of(previous), store.collectRetiredGenerations(Set.of(), true).removed());
    }

    @Test void injectedReloadUsesTheReadersDrain() throws Exception {
        var store = new CatalogueStore(root);
        String active = publish(store, "active");
        var entered = new CountDownLatch(1);
        var release = new CompletableFuture<Void>();
        var reload = new AtomicReference<Runnable>();
        var observations = new CatalogueObservations() {
            @Override public void failed(Route route, Throwable failure) {
                entered.countDown();
                release.join();
            }
        };
        try (var server = new CatalogueServer(configuration(), observations, 0, 0, reload::set)) {
            activate(root, "a".repeat(64));
            var callback = CompletableFuture.runAsync(reload.get());
            try {
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                server.close();
                assertBusy(store);
                activate(root, active);
            } finally {
                release.complete(null);
            }
            callback.get(5, TimeUnit.SECONDS);
            server.awaitLocalStop();
        }
        assertEquals(active, store.collectRetiredGenerations(Set.of(), false).plan().active());
    }

    @Test void failedConstructionReleasesTheUseGate() throws Exception {
        var store = new CatalogueStore(root);
        String active = publish(store, "active");
        var expected = new IllegalStateException("Test scheduler failed");
        var failure = assertThrows(IllegalStateException.class, () -> new CatalogueServer(configuration(),
            CatalogueObservations.NONE, 0, 0, callback -> { throw expected; }));
        assertEquals(expected, failure);
        assertEquals(active, store.collectRetiredGenerations(Set.of(), false).plan().active());
    }

    private static void assertBusy(CatalogueStore store) {
        var failure = assertThrows(IOException.class, () -> store.collectRetiredGenerations(Set.of(), true));
        assertEquals("Catalogue is already in use", failure.getMessage());
    }

    private void assertExternalGateBusy(CatalogueStore store, String file, String reason) throws Exception {
        withExternalLock(Files.createFile(root.resolve(file)), "hold", () -> {
            for (boolean apply : new boolean[] {false, true}) {
                assertEquals(reason, assertThrows(IOException.class, () -> store.collectRetiredGenerations(Set.of(), apply)).getMessage());
            }
        });
    }

    @FunctionalInterface
    interface LockAction { void run() throws Exception; }

    static void withExternalLock(Path path, String mode, LockAction action) throws Exception {
        var process = startLockProbe(path, mode);
        try {
            assertTimeoutPreemptively(Duration.ofSeconds(5), () -> assertEquals("held", process.inputReader().readLine()));
            action.run();
            process.getOutputStream().close();
            assertTrue(process.waitFor(5, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue());
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    private static List<String> identities(CatalogueRetention.Plan plan) {
        return plan.candidates().stream().map(CatalogueRetention.Candidate::identity).toList();
    }

    private String publishRetiredGeneration(CatalogueStore store) throws Exception {
        String previous = publish(store, "previous");
        publish(store, "active");
        return previous;
    }

    private String publish(CatalogueStore store, String marker) throws Exception {
        Path staged = root.resolve("test-" + marker);
        try (var db = CatalogueDatabase.open(staged, false, false); var statement = db.createStatement()) {
            CatalogueDatabase.create(db);
            statement.execute("CREATE TABLE fixture_" + marker + " (id INT)");
        }
        Path file = staged.resolveSibling(staged.getFileName() + ".mv.db");
        return publishDatabase(store, file);
    }

    static String publishDatabase(CatalogueStore store, Path file) throws IOException {
        Path directory = store.generationDirectory();
        String identity = PackageHashes.sha256(file);
        Files.createDirectories(directory);
        Files.move(file, store.generationFile(identity));
        activate(directory.getParent(), identity);
        return identity;
    }

    static void activate(Path root, String identity) throws IOException {
        Files.writeString(root.resolve("active-generation"), identity + "\n");
    }

    private CatalogueServer server() throws Exception {
        return new CatalogueServer(configuration(), CatalogueObservations.NONE, 0, 0, null);
    }

    private RelayConfiguration configuration() {
        return new RelayConfiguration("127.0.0.1", 8080, root, 1, 1, 25570, 25571, 25572, 4, 8);
    }

    static Path configurationFile(Path root) throws IOException {
        return Files.writeString(root.resolve("relay.properties"), """
            bindAddress=127.0.0.1
            port=8080
            catalogueRoot=%s
            contentWorkers=1
            contentQueue=1
            controlPort=25570
            dataPort=25571
            voicePort=25572
            maxRooms=4
            maxPeers=8
            """.formatted(root));
    }

    private static boolean availableToAnotherProcess(Path file) throws Exception {
        var process = startLockProbe(file, "probe");
        try {
            assertTrue(process.waitFor(5, TimeUnit.SECONDS));
            assertTrue(process.exitValue() == 0 || process.exitValue() == 2);
            return process.exitValue() == 0;
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    static Process startLockProbe(Path file, String mode) throws Exception {
        var java = Path.of(System.getProperty("java.home"), "bin", "java");
        var classpath = Path.of(LockProbe.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        return new ProcessBuilder(java.toString(), "-cp", classpath.toString(), LockProbe.class.getName(), file.toString(), mode)
            .redirectError(ProcessBuilder.Redirect.INHERIT).start();
    }

    public static final class LockProbe {
        public static void main(String[] args) throws IOException {
            boolean shared = args[1].equals("hold-shared");
            try (var channel = FileChannel.open(Path.of(args[0]), StandardOpenOption.READ, StandardOpenOption.WRITE);
                    var lock = channel.tryLock(0, Long.MAX_VALUE, shared)) {
                if (lock != null) {
                    if (args[1].startsWith("hold")) {
                        System.out.println("held");
                        System.in.read();
                    }
                    return;
                }
            }
            System.exit(2);
        }
    }
}
