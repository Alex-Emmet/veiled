package net.methanium.veiled.server.lobby.bootstrap;

import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.server.lobby.LobbyReleaseStore;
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

    private static final net.methanium.veiled.server.lobby.PrimaryLobbyHostContract HOST =
        new net.methanium.veiled.server.lobby.PrimaryLobbyHostContract("minecraft263-primary-overworld-v1",
            new net.methanium.veiled.hosting.catalogue.release.MapCompatibility("26.3", 1, 1, 1,
                "player", "build", "registries", List.of("minecraft:overworld")), "minecraft:overworld", -64, 384);

    private static net.methanium.veiled.server.lobby.LobbyHealthCheckpoint health(InstalledLobby installed) {
        return new net.methanium.veiled.server.lobby.LobbyHealthCheckpoint(installed.receipt().installationId(), 1, 1,
            1_000_000, 1_000_000, HOST);
    }


    static PrimaryLobbyInstaller.StablePromotion stabilize(PrimaryLobbyInstaller installer, InstalledLobby installed)
            throws IOException {
        return installer.markStable(new StableLobbyWriteIntent(installed.receipt(), installer.lastStable(), health(installed)));
    }

    @Test
    void enrollmentRequiresAnOfflineSaveAndRetainsOriginalDirectories() throws IOException {
        var fixture = PrimaryLobbyFixture.create(temporary);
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
            stabilize(installer, installed);
            assertEquals("original", Files.readString(backup.resolve("region/original.mca")));
            assertEquals("player", Files.readString(fixture.save().resolve("playerdata/player.dat")));
        }
    }

    @Test
    void fullReplacementAndSameReleaseResetUseImmutableRuntimeTemplate() throws Exception {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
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
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
        try (var installer = fixture.installer()) {
            var first = installer.install("first");
            stabilize(installer, first);
            try (var reader = first.assets().retain()) {
                var second = installer.install("second");
                stabilize(installer, second);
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
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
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
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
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
        var fixture = PrimaryLobbyFixture.enrolled(Files.createDirectory(temporary.resolve(interruption)));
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
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
        var first = fixture.installFirst();

        var store = new PrimaryLobbyJournalStore(PrimaryLobbyOwnership.directory(fixture.save()));
        Path liveRegion = fixture.save().resolve("region/r.0.0.mca");
        crashInstaller(temporary, "after-receipt");
        assertEquals("second", store.installed().identity().releaseId());
        assertEquals("second", Files.readString(liveRegion));
        try (var restarted = PrimaryLobbyFixture.open(temporary).installer()) {
            restarted.recover();
        }
        assertEquals(first, store.installed());
        assertEquals("first", Files.readString(liveRegion));

        crashInstaller(temporary, "committed");
        var committed = store.installed();
        assertEquals("second", committed.identity().releaseId());
        try (var restarted = PrimaryLobbyFixture.open(temporary).installer()) {
            restarted.recover();
        }
        assertEquals(committed, store.installed());
        assertEquals("second", Files.readString(liveRegion));
    }

    static void crashInstaller(Path directory, String checkpoint) throws Exception {
        var classpath = System.getProperty("veiled.test.runtimeClasspath");
        assertNotNull(classpath, "The Gradle test task supplies the child JVM classpath");
        boolean windows = System.getProperty("os.name").startsWith("Windows");
        var java = Path.of(System.getProperty("java.home"), "bin", windows ? "java.exe" : "java");
        var log = directory.resolve(checkpoint + ".log");
        Process child = new ProcessBuilder(java.toString(), "-cp", classpath,
            CrashProcess.class.getName(), directory.toString(), checkpoint)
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
            try (var installer = PrimaryLobbyFixture.open(Path.of(args[0])).installer(name -> {
                if (name.equals(args[1])) Runtime.getRuntime().halt(INTERRUPTED);
            })) {
                installer.install("second");
            }
        }
    }

    @Test
    void rollbackPreservesAbsentOriginalAndStopsOnAmbiguousLiveFiles() throws IOException {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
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
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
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
    void anUnstableReplacementRetainsTheOlderFallbackUntilAnotherInstallationStabilizes() throws Exception {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
        var root = PrimaryLobbyOwnership.directory(fixture.save());
        PrimaryLobbyReceipt second;
        try (var installer = fixture.installer()) {
            var first = installer.install("first");
            assertNull(stabilize(installer, first).cleanupFailure());
            second = installer.install("second").receipt();
        }

        var backup = root.resolve("transactions").resolve(second.installationId().toString()).resolve("backup/region/r.0.0.mca");
        assertEquals("first", Files.readString(backup));
        try (var reopened = fixture.installer()) {
            var fallback = reopened.stage("missing");
            assertEquals("first", fallback.release().releaseId());
            var current = reopened.commit(fallback);
            assertEquals("first", Files.readString(backup));
            assertNull(stabilize(reopened, current).cleanupFailure());
            var store = new PrimaryLobbyJournalStore(root);
            assertEquals(current.receipt(), store.lastStable().installation());
            assertNull(store.index(PrimaryLobbyOwnership.require(fixture.save())).activeInstallationId());
            assertTrue(Files.isRegularFile(root.resolve("history").resolve(second.installationId() + ".json")));
        }
        assertFalse(Files.exists(backup));
        assertEquals("original", Files.readString(root.resolve("migration-original/region/original.mca")));
    }

    @Test
    void legacyReadinessMigratesWithoutCreatingStableEvidence() throws IOException {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
        var installed = fixture.installFirst();
        var root = PrimaryLobbyOwnership.directory(fixture.save());
        var owner = PrimaryLobbyOwnership.require(fixture.save());
        var store = new PrimaryLobbyJournalStore(root);
        var record = store.transaction(owner, installed.installationId());
        var gson = new com.google.gson.Gson();

        Files.writeString(root.resolve("owner.json"), "{\"ownerId\":\"" + owner.ownerId() + "\",\"purpose\":\"public-lobby\"}");
        Files.writeString(root.resolve("journal.json"), gson.toJson(record.progress()));
        String lastReady = gson.toJson(installed) + "\n";
        Files.writeString(root.resolve("last-ready.json"), lastReady);
        Files.writeString(root.resolve("installed.json"), gson.toJson(installed));
        Files.delete(root.resolve("deployment-index.json"));
        Files.delete(root.resolve("metadata-migration.json"));
        net.methanium.veiled.infrastructure.world.storage.FileTreeOps.deleteTree(root.resolve("metadata-legacy"));
        Files.delete(store.transactionPath(installed.installationId()));

        try (var installer = fixture.installer()) {
            installer.recover();
            assertEquals(installed.identity(), store.lastReady().identity());
            assertNull(store.lastStable());
            assertEquals(lastReady, Files.readString(root.resolve("metadata-legacy/last-ready.json")));
        }
    }

    @Test
    void anUnindexedTransactionDraftCannotStageOrChangeTerrain() throws IOException {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
        var root = PrimaryLobbyOwnership.directory(fixture.save());
        try (var installer = fixture.interruptedAt("before-index-activation")) {
            assertThrows(IOException.class, () -> installer.stage("first"));
        }
        var owner = PrimaryLobbyOwnership.require(fixture.save());
        assertTrue(new PrimaryLobbyJournalStore(root).index(owner).knownInstallationIds().isEmpty());
        try (var paths = Files.list(root.resolve("transactions"))) {
            var draft = paths.findFirst().orElseThrow();
            assertTrue(Files.isRegularFile(draft.resolve("transaction.json")));
            assertFalse(Files.exists(draft.resolve("staging")));
        }
        assertEquals("original", Files.readString(fixture.save().resolve("region/original.mca")));
    }

    @Test
    void originalTerrainRestoreRejectsAStalePlanAndArchivesTheCurrentTerrain() throws IOException {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
        fixture.installFirst();
        Path save = fixture.save();
        Path root = PrimaryLobbyOwnership.directory(save);
        var store = new PrimaryLobbyJournalStore(root);
        var owner = PrimaryLobbyOwnership.require(save);
        String firstPlan = PrimaryLobbyOfflineTool.inspect(save, root, store, owner, false).reviewDigest("restore-migration-original");
        Path live = save.resolve("region/r.0.0.mca");
        Files.writeString(live, "live revision");
        assertThrows(IOException.class, () -> PrimaryLobbyOfflineTool.execute("restore-migration-original", save, save, firstPlan));
        assertEquals("live revision", Files.readString(live));
        String plan = PrimaryLobbyOfflineTool.inspect(save, root, store, owner, false).reviewDigest("restore-migration-original");

        PrimaryLobbyOfflineTool.execute("restore-migration-original", save, save, plan);

        assertEquals(PrimaryLobbyOwnership.Enrollment.DECOMMISSIONED, PrimaryLobbyOwnership.enrollment(save));
        assertEquals("original", Files.readString(save.resolve("region/original.mca")));
        assertFalse(Files.exists(save.resolve("poi")));
        assertEquals("original", Files.readString(root.resolve("migration-original/region/original.mca")));
        try (var paths = Files.list(root.resolve("offline-archives"))) {
            assertEquals("live revision", Files.readString(paths.findFirst().orElseThrow().resolve("previous/region/r.0.0.mca")));
        }
    }

    @Test
    void incompatiblePrimaryBoundsAreRejectedBeforeStaging() throws IOException {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
        var restrictedHost = new net.methanium.veiled.server.lobby.PrimaryLobbyHostContract(HOST.adapterContract(),
            HOST.mapCompatibility(), HOST.primaryStem(), 0, 384);
        try (var installer = fixture.installer()) {
            var failure = assertThrows(IOException.class, () -> installer.resolveCandidate("first", java.util.Optional.empty(),
                restrictedHost, new IoCancellation()));
            var rejected = assertInstanceOf(net.methanium.veiled.server.lobby.PrimaryLobbyCompatibility.Rejected.class,
                failure.getSuppressed()[0].getCause());
            assertEquals("lobby.compatibility.vertical_bounds", rejected.problems().getFirst().code());
        }
        assertEquals("original", Files.readString(fixture.save().resolve("region/original.mca")));
        assertFalse(Files.exists(PrimaryLobbyOwnership.directory(fixture.save()).resolve("transactions")));
    }

    @Test
    void futureDeploymentMetadataIsPreservedDuringRecovery() throws IOException {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
        fixture.installFirst();
        Path path = PrimaryLobbyOwnership.directory(fixture.save()).resolve("deployment-index.json");
        String future = Files.readString(path).replace("\"formatVersion\":1", "\"formatVersion\":99");
        Files.writeString(path, future);

        try (var installer = fixture.installer()) {
            assertThrows(PrimaryLobbyInstaller.IdentityException.class, installer::recover);
        }
        assertEquals(future, Files.readString(path));
    }

    @Test
    void indexedOwnerRejectsAMissingIndexWithoutUsingTheLegacyArchive() throws IOException {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
        fixture.installFirst();
        var root = PrimaryLobbyOwnership.directory(fixture.save());
        Files.delete(root.resolve("deployment-index.json"));
        try (var installer = fixture.installer()) {
            assertThrows(IOException.class, installer::recover);
        }
        assertFalse(Files.exists(root.resolve("deployment-index.json")));
        assertEquals("first", Files.readString(fixture.save().resolve("region/r.0.0.mca")));
    }

    @Test
    void interruptedCleanupRetriesWithoutLosingMigrationBackup() throws IOException {
        var fixture = PrimaryLobbyFixture.create(temporary);
        Path backup = PrimaryLobbyOwnership.enrollOffline(fixture.save(), fixture.save());
        try (var installer = fixture.installer()) {
            installer.install("first");
        }
        Path previous;
        try (var installer = fixture.installer(name -> {
            if (name.equals("cleanup-stable-backup")) throw new IOException("interrupted cleanup");
        })) {
            var second = installer.install("second");
            previous = PrimaryLobbyOwnership.directory(fixture.save()).resolve("transactions")
                .resolve(second.receipt().installationId().toString()).resolve("backup/region/r.0.0.mca");
            assertNotNull(stabilize(installer, second).cleanupFailure());
            assertEquals("first", Files.readString(previous));
        }
        try (var installer = fixture.installer()) {
            installer.recover();
        }
        assertFalse(Files.exists(previous));
        assertEquals("original", Files.readString(backup.resolve("region/original.mca")));
    }

    @Test
    void interruptedQuarantineDeletionValidatesTheRemainingInventory() throws IOException {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
        try (var initial = fixture.installer()) {
            assertNull(stabilize(initial, initial.install("first")).cleanupFailure());
        }

        PrimaryLobbyReceipt stable;
        try (var interrupted = fixture.interruptedAt("after-cleanup-delete")) {
            var installed = interrupted.install("second");
            var promotion = stabilize(interrupted, installed);
            assertNotNull(promotion.cleanupFailure());
            stable = promotion.receipt();
        }

        var root = PrimaryLobbyOwnership.directory(fixture.save());
        var store = new PrimaryLobbyJournalStore(root);
        var owner = PrimaryLobbyOwnership.require(fixture.save());
        var transaction = store.transactionPath(stable.installationId()).getParent();
        assertEquals(PrimaryLobbyTransactionRecord.CleanupState.CLEANUP_INTENT,
            store.transaction(owner, stable.installationId()).cleanupState());
        assertTrue(Files.isDirectory(transaction.resolve("quarantine")));

        try (var reopened = fixture.installer()) {
            reopened.recover();
        }
        assertEquals(PrimaryLobbyTransactionRecord.CleanupState.CLEANUP_COMPLETE,
            store.transaction(owner, stable.installationId()).cleanupState());
        assertFalse(Files.exists(transaction.resolve("quarantine")));
        assertEquals("original", Files.readString(root.resolve("migration-original/region/original.mca")));
    }

    @Test
    void sameProcessStabilityRetriesBeforeAndAfterReceiptPublication() throws IOException {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
        var root = PrimaryLobbyOwnership.directory(fixture.save());
        var store = new PrimaryLobbyJournalStore(root);
        var interruptedAt = new java.util.concurrent.atomic.AtomicReference<>("before-stable-receipt");

        try (var installer = fixture.installer(name -> {
            if (name.equals(interruptedAt.get())) throw new IOException(name);
        })) {
            var installed = installer.install("first");
            var intent = new StableLobbyWriteIntent(installed.receipt(), null, health(installed));
            var transaction = root.resolve("transactions").resolve(installed.receipt().installationId().toString());

            assertThrows(IOException.class, () -> installer.markStable(intent));
            assertNull(store.lastStable());
            assertTrue(Files.isDirectory(transaction));

            interruptedAt.set("cleanup-stable-backup");
            assertNotNull(installer.markStable(intent).cleanupFailure());
            assertEquals(installed.receipt(), store.lastStable().installation());
            assertTrue(Files.isDirectory(transaction));

            interruptedAt.set(null);
            installer.markStable(intent);
            installer.markStable(intent);

            assertEquals(installed.receipt(), store.lastStable().installation());
            assertEquals(installed.receipt(), store.installed());
            assertTrue(Files.isRegularFile(transaction.resolve("transaction.json")));
            assertEquals("original", Files.readString(root.resolve("migration-original/region/original.mca")));
        }
    }

    @Test
    void bootstrapCloseQueuesOnceBehindTheWriterAndRetainsItsSaveClaim() throws Exception {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
        var writerEntered = new CountDownLatch(1);
        var releaseWriter = new CountDownLatch(1);
        var attempt = new PrimaryLobbyAttempt(Duration.ofSeconds(10), Duration.ofSeconds(10));
        var replacement = new PrimaryLobbyAttempt(Duration.ofSeconds(10), Duration.ofSeconds(10));

        try (var installer = new PrimaryLobbyInstaller(fixture.save(), fixture.releases(), fixture.worlds(), attempt.pins, name -> {
            if (!name.equals("before-stable-receipt")) return;
            writerEntered.countDown();
            try {
                if (!releaseWriter.await(10, TimeUnit.SECONDS)) throw new IOException("Test writer was never released");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException(interrupted);
            }
        })) {
            var installed = installer.install("first");
            PrimaryLobbyBootstrap.claim(fixture.save(), attempt);
            var equivalentSave = fixture.save().resolve("../save");
            var bootstrap = new PrimaryLobbyBootstrap(fixture.save(), attempt, installer, installed, HOST, 1_000_000, null);
            var intent = bootstrap.acceptStableCheckpoint(health(installed), 1);
            var writer = bootstrap.markStableJob(intent);
            var ownerReleased = new java.util.concurrent.atomic.AtomicBoolean();

            try {
                assertTrue(writer.admitted());
                assertTrue(writerEntered.await(10, TimeUnit.SECONDS));
                writer.completion().cancel(false);
                var close = bootstrap.beginClose();
                assertSame(close, bootstrap.beginClose());
                assertFalse(bootstrap.markStableJob(intent).admitted());
                assertFalse(writer.workerFinished().isDone());
                assertFalse(close.completion().isDone());
                assertTrue(attempt.pins.pinned("lobby", 1));
                var released = bootstrap.releaseWhenClosed(() -> ownerReleased.set(true));
                assertFalse(released.isDone());
                assertThrows(IllegalStateException.class, () -> PrimaryLobbyBootstrap.claim(equivalentSave, replacement));

                releaseWriter.countDown();
                released.get(10, TimeUnit.SECONDS);
                assertTrue(ownerReleased.get());
                assertTrue(writer.workerFinished().isDone());
                assertFalse(attempt.pins.pinned("lobby", 1));
                PrimaryLobbyBootstrap.claim(fixture.save(), replacement);
            } finally {
                releaseWriter.countDown();
                bootstrap.beginClose().workerFinished().get(10, TimeUnit.SECONDS);
                PrimaryLobbyBootstrap.forget(fixture.save(), attempt);
                PrimaryLobbyBootstrap.forget(equivalentSave, replacement);
                replacement.worker.drain();
            }
        }
    }

    @Test
    void stabilityRejectsAReplacedReceiptAsAnIdentityFailure() throws IOException {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
        try (var installer = fixture.installer()) {
            var old = installer.install("first");
            var current = installer.install("second");
            assertThrows(PrimaryLobbyInstaller.IdentityException.class, () -> stabilize(installer, old));
            stabilize(installer, current);
        }
    }

    @Test
    void rejectsOverlappingSourceAndSymlinkedSnapshotDirectories() throws IOException {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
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

    private static void assertDirectoryEmpty(Path path) throws IOException {
        try (var entries = Files.list(path)) {
            assertTrue(entries.findAny().isEmpty());
        }
    }
}
