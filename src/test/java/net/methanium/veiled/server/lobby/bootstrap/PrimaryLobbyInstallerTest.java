package net.methanium.veiled.server.lobby.bootstrap;

import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.NightRoomIndexBuilder;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.server.lobby.LobbyReleaseStore;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;

class PrimaryLobbyInstallerTest {
    @TempDir Path temporary;

    @Test
    void enrollmentRequiresAnOfflineSaveAndRetainsOriginalDirectories() throws IOException {
        var fixture = fixture();
        try (var installer = fixture.installer()) {
            assertThrows(IOException.class, () -> installer.install("first"));
            assertFalse(Files.exists(PrimaryLobbyOwnership.directory(fixture.save())));
            assertEquals("original", Files.readString(fixture.save().resolve("region/original.mca")));
            try (var channel = FileChannel.open(fixture.save().resolve("session.lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE); var lock = channel.lock()) {
                assertThrows(IOException.class, () -> PrimaryLobbyOwnership.enrollOffline(fixture.save(), fixture.save()));
            }
            Path backup = PrimaryLobbyOwnership.enrollOffline(fixture.save(), fixture.save());
            var installed = installer.install("first");
            installer.markReady(installed);
            assertEquals("original", Files.readString(backup.resolve("region/original.mca")));
            assertEquals("player", Files.readString(fixture.save().resolve("playerdata/player.dat")));
        }
    }

    @Test
    void fullReplacementAndSameReleaseResetUseImmutableRuntimeTemplate() throws Exception {
        var fixture = enrolledFixture(temporary);
        try (var installer = fixture.installer()) {
            var installed = installer.install("first");
            var bundleVariant = installed.assets().templates().matchVariants().require("lobby", 1).dimension();
            Path liveRegion = fixture.save().resolve("region/r.0.0.mca");
            assertEquals("first", Files.readString(liveRegion));
            assertFalse(Files.exists(fixture.save().resolve("region/original.mca")));
            assertFalse(Files.exists(fixture.save().resolve("region/editor-marker.mca")));
            assertDirectoryEmpty(fixture.save().resolve("entities"));
            assertDirectoryEmpty(fixture.save().resolve("poi"));
            assertThrows(IllegalStateException.class, () -> installed.assets().templates().delete("lobby", 1));

            Files.writeString(liveRegion, "live mutation");
            assertEquals("first", Files.readString(bundleVariant.resolve("region/r.0.0.mca")));
            var reset = installer.install("first");
            assertNotEquals(installed.receipt().installationId(), reset.receipt().installationId());
            assertEquals(installed.receipt().verifiedBundleId(), reset.receipt().verifiedBundleId());
            assertEquals("first", Files.readString(liveRegion));
        }
    }

    @Test
    void damagedSelectionUsesRetainedBundleAndRetainsAnActiveReader() throws Exception {
        var fixture = enrolledFixture(temporary);
        try (var installer = fixture.installer()) {
            var first = installer.install("first");
            installer.markReady(first);
            try (var reader = first.assets().retain()) {
                var second = installer.install("second");
                installer.markReady(second);
                LobbyReleaseStore.verifyFiles(first.assets().worldRoot(), first.release());
            }
            var published = new WorldTemplateStore(fixture.worlds().resolve("templates")).matchVariants();
            Files.delete(published.require("lobby", 2).dimension().resolve("region/r.0.0.mca"));
            var fallback = installer.stage("second");
            assertEquals("second", fallback.selectedReleaseId());
            assertEquals("second", fallback.release().releaseId());
            assertEquals("second", Files.readString(installer.commit(fallback).assets().templates().matchVariants()
                .require("lobby", 2).dimension().resolve("region/r.0.0.mca")));
            assertEquals("second", installer.stage("unavailable").release().releaseId());
        }
    }

    @Test
    void cancellationDuringCutoverWaitsForTheWriterBeforeRecoveryAndPinRelease() throws Exception {
        var fixture = enrolledFixture(temporary);
        var first = fixture.installFirst();
        var writerReached = new CountDownLatch(1);
        var returnWriter = new CountDownLatch(1);
        var attempt = new PrimaryLobbyAttempt(Duration.ofSeconds(1), Duration.ofMillis(20));
        attempt.installer = new PrimaryLobbyInstaller(fixture.save(), fixture.releases(), fixture.worlds(), attempt.pins, step -> {
            if (!step.equals("after-backup-region")) return;
            writerReached.countDown();
            try {
                if (!returnWriter.await(10, TimeUnit.SECONDS)) throw new IOException("Test writer was never released");
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                throw new IOException(failure);
            }
        });
        var staged = attempt.installer.stage("second");
        var journal = new PrimaryLobbyJournalStore(PrimaryLobbyOwnership.directory(fixture.save()));
        try {
            var timeout = assertThrows(TimeoutException.class, () -> attempt.await("cutover", token ->
                attempt.installer.commit(staged, token)));
            assertEquals(0, writerReached.getCount());
            var settlement = attempt.settleFailure();
            attempt.waitForSettlement(settlement, timeout);
            assertEquals(PrimaryLobbyAttempt.State.RECOVERY_REQUIRED, attempt.state.get());
            assertFalse(settlement.isDone());
            assertTrue(attempt.pins.pinned("lobby", 1));
            assertEquals(PrimaryLobbyJournalStore.Phase.CUTOVER, journal.journal().phase());

            returnWriter.countDown();
            settlement.get(10, TimeUnit.SECONDS);
            assertEquals(PrimaryLobbyAttempt.State.SETTLED, attempt.state.get());
            assertFalse(attempt.pins.pinned("lobby", 1));
            assertEquals(first, journal.installed());
            assertEquals("first", Files.readString(fixture.save().resolve("region/r.0.0.mca")));
        } finally {
            returnWriter.countDown();
            attempt.worker.drain().get(10, TimeUnit.SECONDS);
        }
        try (var restarted = fixture.installer()) {
            restarted.recover();
            assertEquals(first, journal.installed());
        }
    }

    @Test
    void cancellingBeforeWorkerStartSettlesWithoutCallingTheQueuedPhase() throws Exception {
        var attempt = new PrimaryLobbyAttempt(Duration.ofMillis(20), Duration.ofMillis(20));
        var workerStarted = new CountDownLatch(1);
        var releaseWorker = new CountDownLatch(1);
        attempt.worker.submit(() -> {
            workerStarted.countDown();
            return releaseWorker.await(10, TimeUnit.SECONDS);
        });
        try {
            assertTrue(workerStarted.await(10, TimeUnit.SECONDS));
            assertThrows(TimeoutException.class, () -> attempt.await("queued", token -> fail("Cancelled phase started")));
            var settlement = attempt.settleFailure();
            releaseWorker.countDown();
            settlement.get(10, TimeUnit.SECONDS);
            assertEquals(PrimaryLobbyAttempt.State.SETTLED, attempt.state.get());
        } finally {
            releaseWorker.countDown();
            attempt.worker.drain().get(10, TimeUnit.SECONDS);
        }
    }

    @Test
    void cancelledVerificationAndStagingStopWithoutChangingAnInstalledReceipt() throws Exception {
        var fixture = enrolledFixture(temporary);
        var first = fixture.installFirst();
        var cancelled = new IoCancellation();
        cancelled.request();
        assertThrows(CancellationException.class, () -> PrimaryLobbyFiles.treeDigest(fixture.save(), cancelled));
        assertThrows(CancellationException.class, () -> fixture.releases().verify(fixture.releases().read("second"), cancelled));

        var duringStage = new IoCancellation();
        try (var installer = fixture.installer(step -> {
            if (step.equals("preparing")) duringStage.request();
        })) {
            assertThrows(CancellationException.class, () -> installer.stage("second", duringStage));
        }
        try (var restarted = fixture.installer()) {
            restarted.recover();
        }
        var store = new PrimaryLobbyJournalStore(PrimaryLobbyOwnership.directory(fixture.save()));
        assertEquals(first, store.installed());
        assertEquals("first", Files.readString(fixture.save().resolve("region/r.0.0.mca")));
    }

    @TestFactory
    java.util.stream.Stream<DynamicTest> reopenedInstallerRecoversAtEachDurableBoundary() {
        return List.of("preparing", "staged", "atomic-move-probe", "cutover",
        "before-backup-region", "after-backup-region", "before-install-region", "after-install-region",
        "before-backup-entities", "after-backup-entities", "before-install-entities", "after-install-entities",
        "before-backup-poi", "after-backup-poi", "before-install-poi", "after-install-poi",
        "before-receipt", "after-receipt", "committed").stream()
            .map(name -> DynamicTest.dynamicTest(name, () -> recoverAtBoundary(name)));
    }

    private void recoverAtBoundary(String interruption) throws IOException {
        var fixture = enrolledFixture(Files.createDirectory(temporary.resolve(interruption)));
        var first = fixture.installFirst();
        Files.writeString(fixture.save().resolve("entities/entity.dat"), "live entity");
        try (var installer = fixture.interruptedAt(interruption)) {
            assertEquals(interruption, assertThrows(IOException.class, () -> installer.install("second")).getMessage());
        }

        try (var restarted = fixture.installer()) {
            restarted.recover();
            restarted.recover();
        }
        var store = new PrimaryLobbyJournalStore(PrimaryLobbyOwnership.directory(fixture.save()));
        if (interruption.equals("committed")) {
            assertEquals("second", store.installed().identity().releaseId());
            assertEquals("second", Files.readString(fixture.save().resolve("region/r.0.0.mca")));
            assertDirectoryEmpty(fixture.save().resolve("entities"));
        } else {
            assertEquals(first, store.installed());
            assertEquals("first", Files.readString(fixture.save().resolve("region/r.0.0.mca")));
            assertEquals("live entity", Files.readString(fixture.save().resolve("entities/entity.dat")));
        }
    }

    @Test
    void separateProcessRestartReconcilesReceiptBeforeAndAfterCommit() throws Exception {
        var fixture = enrolledFixture(temporary);
        var first = fixture.installFirst();

        var store = new PrimaryLobbyJournalStore(PrimaryLobbyOwnership.directory(fixture.save()));
        Path liveRegion = fixture.save().resolve("region/r.0.0.mca");
        crashInstaller("after-receipt");
        assertEquals("second", store.installed().identity().releaseId());
        assertEquals("second", Files.readString(liveRegion));
        try (var restarted = Fixture.open(temporary).installer()) {
            restarted.recover();
        }
        assertEquals(first, store.installed());
        assertEquals("first", Files.readString(liveRegion));

        crashInstaller("committed");
        var committed = store.installed();
        assertEquals("second", committed.identity().releaseId());
        try (var restarted = Fixture.open(temporary).installer()) {
            restarted.recover();
        }
        assertEquals(committed, store.installed());
        assertEquals("second", Files.readString(liveRegion));
    }

    private void crashInstaller(String checkpoint) throws Exception {
        var classpath = System.getProperty("veiled.test.runtimeClasspath");
        assertNotNull(classpath, "The Gradle test task supplies the child JVM classpath");
        boolean windows = System.getProperty("os.name").startsWith("Windows");
        var java = Path.of(System.getProperty("java.home"), "bin", windows ? "java.exe" : "java");
        var log = temporary.resolve(checkpoint + ".log");
        Process child = new ProcessBuilder(java.toString(), "-cp", classpath,
            CrashProcess.class.getName(), temporary.toString(), checkpoint)
            .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(child.waitFor(30, TimeUnit.SECONDS), () -> "Installer process timed out: " + log);
            assertEquals(CrashProcess.INTERRUPTED, child.exitValue(), Files.readString(log));
        } finally {
            if (child.isAlive()) {
                child.destroyForcibly();
                child.waitFor(30, TimeUnit.SECONDS);
            }
        }
    }

    public static final class CrashProcess {
        private static final int INTERRUPTED = 71;

        public static void main(String[] args) throws IOException {
            try (var installer = Fixture.open(Path.of(args[0])).installer(name -> {
                if (name.equals(args[1])) Runtime.getRuntime().halt(INTERRUPTED);
            })) {
                installer.install("second");
            }
        }
    }

    @Test
    void rollbackPreservesAbsentOriginalAndStopsOnAmbiguousLiveFiles() throws IOException {
        var fixture = enrolledFixture(temporary);
        fixture.interruptFirstInstall("after-install-poi");
        try (var installer = fixture.installer()) {
            installer.recover();
            assertFalse(Files.exists(fixture.save().resolve("poi")));
            assertEquals("original", Files.readString(fixture.save().resolve("region/original.mca")));
        }

        fixture.interruptFirstInstall("after-install-region");
        Path live = fixture.save().resolve("region/r.0.0.mca");
        Files.writeString(live, "unrecognized");
        try (var installer = fixture.installer()) {
            assertThrows(IOException.class, installer::recover);
        }
        assertEquals("unrecognized", Files.readString(live));
        assertEquals("original", Files.readString(PrimaryLobbyOwnership.directory(fixture.save())
            .resolve("migration-original/region/original.mca")));
    }

    @Test
    void rollbackCanResumeAfterCandidateIsQuarantinedAndAfterOriginalIsRestored() throws IOException {
        var fixture = enrolledFixture(temporary);
        fixture.interruptFirstInstall("after-install-region");
        for (String step : List.of("after-discard-region", "after-restore-region")) {
            try (var installer = fixture.interruptedAt(step)) {
                assertEquals(step, assertThrows(IOException.class, installer::recover).getMessage());
            }
        }
        try (var installer = fixture.installer()) {
            installer.recover();
        }
        assertEquals("original", Files.readString(fixture.save().resolve("region/original.mca")));
        assertFalse(Files.exists(fixture.save().resolve("region/r.0.0.mca")));
    }

    @Test
    void interruptedCleanupRetriesWithoutLosingMigrationBackup() throws IOException {
        var fixture = fixture();
        Path backup = PrimaryLobbyOwnership.enrollOffline(fixture.save(), fixture.save());
        try (var installer = fixture.installer()) {
            installer.install("first");
        }
        Path previous;
        try (var installer = fixture.installer(name -> {
            if (name.equals("cleanup-ready-backup")) throw new IOException("interrupted cleanup");
        })) {
            var second = installer.install("second");
            previous = PrimaryLobbyOwnership.directory(fixture.save()).resolve("transactions")
                .resolve(second.receipt().installationId().toString()).resolve("backup/region/r.0.0.mca");
            assertThrows(IOException.class, () -> installer.markReady(second));
            assertEquals("first", Files.readString(previous));
        }
        try (var installer = fixture.installer()) {
            installer.recover();
        }
        assertFalse(Files.exists(previous));
        assertEquals("original", Files.readString(backup.resolve("region/original.mca")));
    }

    @Test
    void rejectsOverlappingSourceAndSymlinkedSnapshotDirectories() throws IOException {
        var fixture = enrolledFixture(temporary);
        try (var installer = new PrimaryLobbyInstaller(fixture.save(), fixture.releases(),
            fixture.save().resolve("child"), fixture.pins())) {
            assertThrows(IOException.class, () -> installer.stage("first"));
        }
        Path outside = Files.createDirectory(temporary.resolve("outside"));
        Files.createSymbolicLink(fixture.save().resolve("poi"), outside);
        try (var installer = fixture.installer()) {
            assertThrows(IOException.class, () -> installer.stage("first"));
        }
        assertEquals("original", Files.readString(fixture.save().resolve("region/original.mca")));
        assertTrue(Files.isSymbolicLink(fixture.save().resolve("poi")));
    }

    private Fixture fixture() throws IOException {
        return fixture(temporary);
    }

    private Fixture enrolledFixture(Path directory) throws IOException {
        var fixture = fixture(directory);
        PrimaryLobbyOwnership.enrollOffline(fixture.save(), fixture.save());
        return fixture;
    }

    private Fixture fixture(Path directory) throws IOException {
        Path save = Files.createDirectory(directory.resolve("save"));
        write(save.resolve("region/original.mca"), "original");
        write(save.resolve("entities/original.dat"), "entity");
        write(save.resolve("playerdata/player.dat"), "player");
        Path worlds = directory.resolve("worlds");
        var templates = new WorldTemplateStore(worlds.resolve("templates"));
        var acoustics = new AcousticArtifactStore(worlds.resolve("acoustics"));
        var pins = new SpatialArtifactPins();
        var releases = new LobbyReleaseStore(directory.resolve("releases"), worlds, templates, acoustics, pins);
        for (int revision = 1; revision <= 2; revision++) {
            String release = revision == 1 ? "first" : "second";
            Path authoring = directory.resolve(release).resolve("authoring");
            Path runtime = directory.resolve(release).resolve("runtime");
            write(authoring.resolve("region/editor-marker.mca"), "marker");
            write(runtime.resolve("region/r.0.0.mca"), release);
            templates.publish("lobby", revision, authoring, "minecraft:overworld");
            templates.matchVariants().publish("lobby", revision, runtime, "minecraft:overworld");
            var graph = new NavigationGraph(revision, NavigationGraph.STANDARD_PLAYER,
                List.of(new NavigationNode(0, new Vec3(.5, 1, .5))), List.of(List.of()), List.of());
            var grid = new AcousticGrid(-2, 2, 0, 3, -2, 2);
            var topology = new AcousticTopology(grid, NightRoomIndexBuilder.buildAll(grid), List.of(), List.of())
                .withNavigation(graph).requiringMatchTemplate();
            acoustics.navigationArtifacts().save("lobby", revision, graph);
            acoustics.save("lobby", revision, topology);
            var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "lobby", "Lobby", "lobby",
                new CircularPlayArea(0, 0, 2), new VerticalPlayBounds(-3, 4),
                new PositionRegion(.5, 1, .5, 0, 0, .1), List.of(), List.of(),
                GameConfigs.standard(), revision, null, null, revision, MapKind.LOBBY, SpatialMetadata.EMPTY);
            releases.seal(release, map);
        }
        return new Fixture(save, worlds, releases, pins);
    }

    private record Fixture(Path save, Path worlds, LobbyReleaseStore releases, SpatialArtifactPins pins) {
        static Fixture open(Path directory) {
            Path worlds = directory.resolve("worlds");
            var pins = new SpatialArtifactPins();
            var releases = new LobbyReleaseStore(directory.resolve("releases"), worlds,
                WorldTemplateStore.readOnly(worlds.resolve("templates")),
                AcousticArtifactStore.readOnly(worlds.resolve("acoustics")), pins);
            return new Fixture(directory.resolve("save"), worlds, releases, pins);
        }

        PrimaryLobbyReceipt installFirst() throws IOException {
            try (var installer = installer()) {
                return installer.install("first").receipt();
            }
        }

        void interruptFirstInstall(String checkpoint) throws IOException {
            try (var installer = interruptedAt(checkpoint)) {
                assertEquals(checkpoint, assertThrows(IOException.class, () -> installer.install("first")).getMessage());
            }
        }

        PrimaryLobbyInstaller interruptedAt(String checkpoint) {
            return installer(name -> {
                if (name.equals(checkpoint)) throw new IOException(checkpoint);
            });
        }

        PrimaryLobbyInstaller installer() {
            return installer(name -> {});
        }

        PrimaryLobbyInstaller installer(PrimaryLobbyInstaller.Checkpoint checkpoint) {
            return new PrimaryLobbyInstaller(save, releases, worlds, pins, checkpoint);
        }
    }

    private static void write(Path path, String text) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, text);
    }

    private static void assertDirectoryEmpty(Path path) throws IOException {
        try (var entries = Files.list(path)) {
            assertTrue(entries.findAny().isEmpty());
        }
    }
}
