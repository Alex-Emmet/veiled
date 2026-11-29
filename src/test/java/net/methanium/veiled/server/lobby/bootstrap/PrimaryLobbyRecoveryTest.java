package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class PrimaryLobbyRecoveryTest {
    @TempDir Path temporary;

    @Tag("recovery-process")
    @TestFactory
    Stream<DynamicTest> retainedRepairReopensAtEachDurableBoundary() {
        return Stream.of("bundle-copy-intent", "bundle-copy-file", "bundle-copy-page", "bundle-verified", "bundle-replace-intent",
            "bundle-prior-moved", "bundle-candidate-moved", "bundle-published", "bundle-complete")
            .map(checkpoint -> DynamicTest.dynamicTest(checkpoint, () -> recoverRepair(checkpoint)));
    }

    @Test
    void streamedCopyInventoryRejectsACorruptMiddlePage() throws IOException {
        var path = temporary.resolve("copy-plan.json");
        var cancellation = new IoCancellation();
        var inventory = new GeneratedCopyInventory(UUID.randomUUID(), UUID.randomUUID(),
            new LobbyReleaseIdentity("test", "test", 1, 1, "0".repeat(64)));
        LobbyCopyPlanStore.write(path, inventory, cancellation);
        try (var cursor = LobbyCopyPlanStore.open(path, inventory, cancellation)) {
            assertEquals(List.of("region"), cursor.next().directories());
            assertEquals(512, cursor.next().files().size());
            assertEquals(512, cursor.next().files().size());
            assertEquals(1, cursor.next().files().size());
            assertNull(cursor.next());
        }

        Files.writeString(temporary.resolve("copy-plan-pages/2.page.json"), " ", java.nio.file.StandardOpenOption.APPEND);
        assertThrows(IOException.class, () -> LobbyCopyPlanStore.requireMatches(path, inventory, cancellation));
    }

    @Test
    void retainedCopyRejectsAnUnlistedEntryWithOtherwiseValidFiles() throws IOException {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
        var document = fixture.releases().readDocument("first");
        var intent = new BundleRepairIntent(UUID.randomUUID(), UUID.randomUUID(), document.identity(), null,
            BundleRepairIntent.Phase.COPYING);
        var target = Files.createDirectory(temporary.resolve("candidate"));
        var releaseFile = target.resolve(VerifiedLobbyBundle.MANIFEST);
        Files.write(releaseFile, document.bytes());
        var cancellation = new IoCancellation();
        try (var inventory = RetainedLobbyCopyInventory.open(intent, document, cancellation)) {
            inventory.requirePartial(target, ignored -> releaseFile);
            Files.writeString(target.resolve("unlisted"), "private");
            assertThrows(PrimaryLobbyInstaller.IdentityException.class,
                () -> inventory.requirePartial(target, ignored -> releaseFile));
        }
    }

    private record GeneratedCopyInventory(UUID saveOwnerId, UUID operationId, LobbyReleaseIdentity identity)
            implements LobbyCopyInventory {
        @Override public Rows rows() {
            return new Rows() {
                private boolean directoryRead;
                private int next;

                @Override public String nextDirectory() {
                    if (directoryRead) return null;
                    directoryRead = true;
                    return "region";
                }

                @Override public LobbyCopyPlan.File nextFile() {
                    return next < 1_025 ? new LobbyCopyPlan.File("region/r." + next++ + ".0.mca", 0, "0".repeat(64)) : null;
                }

                @Override public void close() {}
            };
        }
    }

    private void recoverRepair(String checkpoint) throws Exception {
        Path folder = Files.createDirectory(temporary.resolve(checkpoint));
        var fixture = PrimaryLobbyFixture.enrolled(folder);
        fixture.installFirst();
        InstalledLobby second;
        try (var installer = fixture.installer()) {
            second = installer.install("second");
        }
        Path live = fixture.save().resolve("region/r.0.0.mca");
        Files.writeString(live, "live terrain");
        Path retained = second.assets().templates().matchVariants().require("lobby", 2).dimension().resolve("region/r.0.0.mca");
        Files.writeString(retained, "corrupt retained bytes");

        PrimaryLobbyInstallerTest.crashInstaller(folder, checkpoint);
        var root = PrimaryLobbyOwnership.directory(fixture.save());
        var store = new PrimaryLobbyJournalStore(root);
        try (var reopened = fixture.installer()) {
            reopened.recover();
            if (checkpoint.equals("bundle-copy-file") || checkpoint.equals("bundle-copy-page"))
                assertEquals("second", Files.readString(retained));
            var staged = reopened.stage("second");
            assertEquals("second", staged.release().releaseId());
            assertEquals(second.receipt().identity(), staged.candidate().receipt().identity());
            assertEquals(second.receipt(), store.installed());
            assertEquals("second", Files.readString(retained));
            assertEquals("live terrain", Files.readString(live));
        }
        var relative = second.assets().worldRoot().getParent().relativize(retained);
        try (var paths = Files.list(root.resolve("bundle-operations"))) {
            var prior = paths.map(operation -> operation.resolve("prior").resolve(relative)).filter(Files::isRegularFile).toList();
            assertEquals(1, prior.size());
            assertEquals("corrupt retained bytes", Files.readString(prior.getFirst()));
        }
    }

    @Test
    void activeBundleLeaseBlocksRepairAndDoesNotChooseAFallback() throws IOException {
        var fixture = withStableFirstInstall().fixture();
        try (var installer = fixture.installer()) {
            var installed = installer.install("second");
            Path retained = installed.assets().terrain().resolve("region/r.0.0.mca");
            try (var reader = installed.assets().retain()) {
                Files.writeString(retained, "retained damage");
                assertThrows(IOException.class, () -> installer.stage("second"));
                assertEquals("retained damage", Files.readString(retained));
                assertEquals("second", Files.readString(fixture.save().resolve("region/r.0.0.mca")));
            }
            installer.stage("second");
            assertEquals("second", Files.readString(retained));
        }
    }

    @Test
    void missingCandidateContentDuringStagingRollsBackBeforeStableFallback() throws IOException {
        var fixture = withStableFirstInstall().fixture();
        var cancellation = new IoCancellation();
        var accepted = new java.util.concurrent.atomic.AtomicReference<PrimaryLobbyCandidates.Resolved>();
        try (var installer = fixture.installer(step -> {
            if (step.equals("preparing")) {
                Files.deleteIfExists(accepted.get().bundle().terrain().resolve("region/r.0.0.mca"));
            }
        })) {
            var selected = installer.resolveCandidate("second", Optional.empty(), null, cancellation);
            accepted.set(selected);
            var fallback = installer.stageResolved(selected, cancellation);
            assertEquals("second", fallback.selectedReleaseId());
            assertEquals("first", fallback.release().releaseId());
            assertEquals("first", Files.readString(fixture.save().resolve("region/r.0.0.mca")));
            installer.commit(fallback);
        }
    }

    @Test
    void cancellationBeforeCandidateDeliverySettlesThePreparationLease() throws Exception {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
        var attempt = new PrimaryLobbyAttempt(Duration.ofSeconds(10), Duration.ofSeconds(10));
        attempt.installer = new PrimaryLobbyInstaller(fixture.save(), fixture.releases(), fixture.worlds(), attempt.pins);
        try {
            assertThrows(CancellationException.class, () -> attempt.await("candidate", cancellation -> {
                var resolved = attempt.installer.resolveCandidate("second", Optional.empty(), null, cancellation);
                assertTrue(attempt.pins.activelyPinned("lobby", 2));
                cancellation.request();
                return resolved;
            }));
            attempt.settleFailure().get(10, TimeUnit.SECONDS);
            assertFalse(attempt.pins.activelyPinned("lobby", 2));
        } finally {
            attempt.worker.drain().get(10, TimeUnit.SECONDS);
        }
    }

    @Test
    void interruptedStagingUsesOnlySealedPrefixEvidence() throws IOException {
        var installed = withFirstInstall();
        Path staged;
        try (var interrupted = installed.fixture().interruptedAt("after-staging-copy")) {
            assertThrows(IOException.class, () -> interrupted.stage("second"));
            staged = installed.store().transactionPath(installed.store().journal().id()).getParent().resolve("staging");
        }
        Path file = staged.resolve("region/r.0.0.mca");
        Files.writeString(file, "wrong");
        try (var reopened = installed.fixture().installer()) {
            reopened.recover();
            assertEquals("wrong", Files.readString(file));
            Files.writeString(file, "sec");
            reopened.recover();
        }
        assertFalse(Files.exists(staged));
        assertEquals("first", Files.readString(installed.fixture().save().resolve("region/r.0.0.mca")));
    }

    @Test
    void aLegacyStagingCopyRequiresCurrentReviewedEvidence() throws IOException {
        var installed = withFirstInstall();
        Path firstFile;
        java.util.UUID installation;
        try (var interrupted = installed.fixture().interruptedAt("after-staging-copy")) {
            assertThrows(IOException.class, () -> interrupted.stage("second"));
            installation = installed.store().journal().id();
            Path transaction = installed.store().transactionPath(installation).getParent();
            Files.delete(transaction.resolve("staging-plan.json"));
            firstFile = transaction.resolve("staging/region/r.0.0.mca");
        }
        try (var reopened = installed.fixture().installer()) {
            reopened.recover();
        }
        var owner = PrimaryLobbyOwnership.require(installed.fixture().save());
        var recovery = new PrimaryLobbyAbandoned(installed.root(), installed.store());
        var cancellation = new IoCancellation();
        var reviewed = recovery.inspect(owner, cancellation).stream().filter(plan -> plan.installation().equals(installation))
            .findFirst().orElseThrow();

        Files.writeString(firstFile, "review changed");
        assertThrows(IOException.class, () -> recovery.quarantine(owner, reviewed, cancellation));
        assertTrue(Files.exists(firstFile));
        var current = recovery.inspect(owner, cancellation).stream().filter(plan -> plan.installation().equals(installation))
            .findFirst().orElseThrow();
        PrimaryLobbyOfflineTool.execute("quarantine-abandoned", installed.fixture().save(), installed.fixture().save(), current.digest());

        assertFalse(Files.exists(firstFile));
        assertFalse(installed.store().index(owner).knownInstallationIds().contains(installation));
        assertEquals("original", Files.readString(installed.root().resolve("migration-original/region/original.mca")));
    }

    @Test
    void reservedMetadataSlotIsQuarantinedWhileLegacyTemporaryEvidenceSurvives() throws IOException {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
        var first = fixture.installFirst();
        var root = PrimaryLobbyOwnership.directory(fixture.save());
        var store = new PrimaryLobbyJournalStore(root);
        Path transaction = store.transactionPath(first.installationId()).getParent();
        Path canonical = transaction.resolve("transaction.json");
        var current = Files.readAllBytes(canonical);
        Path slot = transaction.resolve(".transaction.json.next");
        Files.writeString(slot, "{\"incomplete\":");
        Path unknown = transaction.resolve(".lobby-legacy.tmp");
        Files.writeString(unknown, "unclassified");
        try (var reopened = fixture.installer()) {
            reopened.recover();
        }

        assertArrayEquals(current, Files.readAllBytes(canonical));
        assertFalse(Files.exists(slot));
        assertEquals("unclassified", Files.readString(unknown));
        try (var paths = Files.walk(root.resolve("metadata-recovery"))) {
            var quarantined = paths.filter(Files::isRegularFile).toList();
            assertEquals(1, quarantined.size());
            assertEquals("{\"incomplete\":", Files.readString(quarantined.getFirst()));
        }
    }

    @Test
    void stoppedSaveQuarantinesReviewedLegacyMetadataWithoutChangingCanonicalRecords() throws IOException {
        var setup = withStableFirstInstall();
        Path save = setup.fixture().save();
        var index = setup.store().index(PrimaryLobbyOwnership.require(save));
        Path root = setup.root();
        var recovery = new PrimaryLobbyLegacyMetadata(root, setup.store());
        var cancellation = new IoCancellation();
        Path temporaryMetadata = root.resolve(".lobby-legacy.tmp");
        Files.writeString(temporaryMetadata, "original");
        var reviewed = recovery.inspect(index, cancellation).getFirst();
        assertEquals("original".length(), reviewed.evidence().length());

        var canonical = new java.util.HashMap<Path, byte[]>();
        for (String name : List.of("owner.json", "deployment-index.json", "installed.json", "last-stable.json")) {
            Path path = root.resolve(name);
            canonical.put(path, Files.readAllBytes(path));
        }

        Files.writeString(temporaryMetadata, "modified");
        assertThrows(IOException.class, () -> PrimaryLobbyOfflineTool.execute(
            "quarantine-abandoned", save, save, reviewed.reviewDigest()));
        assertTrue(Files.isRegularFile(temporaryMetadata));

        var current = recovery.inspect(index, cancellation).getFirst();
        PrimaryLobbyOfflineTool.execute("quarantine-abandoned", save, save, current.reviewDigest());

        assertFalse(Files.exists(temporaryMetadata));
        try (var operations = Files.list(root.resolve("offline-metadata-recovery"))) {
            Path archived = operations.findFirst().orElseThrow().resolve(temporaryMetadata.getFileName());
            assertEquals("modified", Files.readString(archived));
        }
        for (var entry : canonical.entrySet()) {
            assertArrayEquals(entry.getValue(), Files.readAllBytes(entry.getKey()), entry.getKey().toString());
        }
    }

    @Tag("recovery-process")
    @Test
    void separateProcessMetadataInterruptionKeepsTheIndexedPrior() throws Exception {
        var installed = withFirstInstall();
        PrimaryLobbyInstallerTest.crashInstaller(temporary, "metadata-transaction.json-staged");
        var current = installed.store().journal();
        Path slot = installed.store().transactionPath(current.id()).resolveSibling(".transaction.json.next");
        assertTrue(Files.isRegularFile(slot));
        assertEquals(PrimaryLobbyJournalStore.Phase.PREPARING, current.phase());

        try (var installer = installed.fixture().installer()) {
            installer.recover();
        }
        assertFalse(Files.exists(slot));
        assertEquals("first", installed.store().installed().identity().releaseId());
        assertEquals("first", Files.readString(installed.fixture().save().resolve("region/r.0.0.mca")));
    }

    @Test
    void aFullIndexFailsBeforeCreatingAnotherTransactionOrBundle() throws IOException {
        var installed = withFirstInstall();
        var owner = PrimaryLobbyOwnership.require(installed.fixture().save());
        var index = installed.store().index(owner);
        var receipt = installed.store().installed();
        var first = installed.store().transaction(owner, receipt.installationId()).progress();
        var ids = new java.util.ArrayList<>(index.knownInstallationIds());
        for (int slot = ids.size(); slot < 500; slot++) {
            var id = java.util.UUID.randomUUID();
            var candidate = new PrimaryLobbyReceipt(owner.ownerId(), id, receipt.identity(),
                receipt.primaryDimension(), receipt.verifiedBundleId());
            var journal = new PrimaryLobbyJournalStore.Journal(candidate, receipt, first.phase(), first.directories());
            Path path = installed.store().transactionPath(id);
            Files.createDirectories(path.getParent());
            PrimaryLobbyJournalStore.write(path, PrimaryLobbyTransactionRecord.class, PrimaryLobbyTransactionRecord.create(journal));
            ids.add(id);
        }
        var full = new PrimaryLobbyTransactionIndex(owner.ownerId(), index.indexId(), index.migrationEpoch(),
            index.revision() + 499, null, ids);
        PrimaryLobbyJournalStore.write(installed.root().resolve("deployment-index.json"), PrimaryLobbyTransactionIndex.class, full);

        try (var installer = installed.fixture().installer()) {
            var failure = assertThrows(PrimaryLobbyCapacityException.class, () -> installer.stage("second"));
            assertTrue(failure.getMessage().contains("500 transactions"));
        }
        assertEquals(full, installed.store().index(owner));
        assertEquals(receipt, installed.store().installed());
        try (var bundles = Files.list(installed.root().resolve("bundles"))) {
            assertEquals(List.of(installed.root().resolve("bundles").resolve(receipt.verifiedBundleId())), bundles.toList());
        }
    }

    private Installation withStableFirstInstall() throws IOException {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
        try (var installer = fixture.installer()) {
            assertNull(PrimaryLobbyInstallerTest.stabilize(installer, installer.install("first")).cleanupFailure());
        }
        Path root = PrimaryLobbyOwnership.directory(fixture.save());
        return new Installation(fixture, root, new PrimaryLobbyJournalStore(root));
    }

    private record Installation(PrimaryLobbyFixture fixture, Path root, PrimaryLobbyJournalStore store) {}

    private Installation withFirstInstall() throws IOException {
        var fixture = PrimaryLobbyFixture.enrolled(temporary);
        var root = PrimaryLobbyOwnership.directory(fixture.save());
        fixture.installFirst();
        return new Installation(fixture, root, new PrimaryLobbyJournalStore(root));
    }
}
