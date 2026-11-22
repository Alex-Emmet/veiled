package net.methanium.veiled.server.lobby;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor.Submission;
import net.methanium.veiled.server.lobby.PublicLobbyCoordinator.FinalizationStatus;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyInstaller.StablePromotion;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyReceipt;
import net.methanium.veiled.server.lobby.bootstrap.StableLobbyIntentFixture;
import net.methanium.veiled.server.lobby.bootstrap.StableLobbyWriteIntent;
import org.junit.jupiter.api.Test;

class LobbyFinalizationControllerTest {
    @Test
    void retirementDiscardsAnIntentBeforeAdmission() {
        var fixture = new Fixture();
        fixture.accept();
        fixture.controller.sceneRetired();
        fixture.controller.dispatchDue(0);
        assertTrue(fixture.submissions.isEmpty());

        fixture.accept();
        fixture.work = rejected();
        fixture.controller.dispatchDue(0);
        fixture.controller.sceneRetired();
        fixture.controller.settleReturnedWrite();
        assertEquals(FinalizationStatus.PENDING, fixture.controller.status());
        assertFalse(fixture.controller.canReconcile());
    }

    @Test
    void retirementAfterAdmissionWaitsForWorkerAndAdoptsResult() {
        var fixture = Fixture.withAdmittedWrite();
        fixture.controller.sceneRetired();
        fixture.work.completion().complete(new StablePromotion(fixture.receipt, null));
        fixture.controller.settleReturnedWrite();
        assertEquals(FinalizationStatus.RUNNING, fixture.controller.status());
        assertEquals("previous", fixture.controller.stableRelease());
        assertFalse(fixture.controller.writerReturned());

        fixture.controller.beginShutdown();
        assertFalse(fixture.controller.pendingInstallationWrite().isDone());
        fixture.work.workerFinished().complete(null);
        assertTrue(fixture.controller.writerReturned());
        fixture.controller.settleReturnedWrite();
        assertEquals(FinalizationStatus.COMPLETE, fixture.controller.status());
        assertEquals("selected", fixture.controller.stableRelease());
    }

    @Test
    void cleanupDebtSurvivesRetirementAndRejectedReconciliation() {
        var fixture = Fixture.withAdmittedWrite();
        fixture.settle(new IOException("Cleanup still pending"));
        assertEquals("selected", fixture.controller.stableRelease());
        assertTrue(fixture.controller.cleanupPending());
        assertTrue(fixture.controller.canReconcile());
        assertFalse(fixture.controller.requestReconciliation(UUID.randomUUID()));

        fixture.work = rejected();
        assertTrue(fixture.controller.requestReconciliation(fixture.installationId));
        fixture.controller.sceneRetired();
        fixture.controller.settleReturnedWrite();
        assertTrue(fixture.controller.cleanupPending());
        assertEquals(FinalizationStatus.RETRY_WAIT, fixture.controller.status());

        fixture.work = new Submission<>(true, new CompletableFuture<>(), new CompletableFuture<>());
        assertTrue(fixture.controller.requestReconciliation(fixture.installationId));
        fixture.settle(null);
        assertEquals(FinalizationStatus.COMPLETE, fixture.controller.status());
        assertFalse(fixture.controller.cleanupPending());
        assertEquals(3, fixture.submissions.size());
        for (var intent : fixture.submissions) assertSame(fixture.submissions.getFirst(), intent);
    }

    @Test
    void aResultForAReplacedInstallationRequiresAttention() {
        var fixture = Fixture.withAdmittedWrite();
        fixture.installationId = UUID.randomUUID();
        fixture.settle(null);
        fixture.controller.sceneRetired();

        assertEquals(FinalizationStatus.ATTENTION_REQUIRED, fixture.controller.status());
        assertEquals("previous", fixture.controller.stableRelease());
        assertNotNull(fixture.controller.diagnostic());
        assertFalse(fixture.controller.canReconcile());
        assertTrue(fixture.controller.pendingInstallationWrite().isDone());
    }

    private static Submission<StablePromotion> rejected() {
        return new Submission<>(false, CompletableFuture.failedFuture(new RejectedExecutionException("Busy")),
            CompletableFuture.completedFuture(null));
    }

    private static final class Fixture implements StableInstallationPort {
        private UUID installationId = UUID.randomUUID();
        private final PrimaryLobbyReceipt receipt = new PrimaryLobbyReceipt(UUID.randomUUID(), installationId,
            new LobbyReleaseIdentity("selected", "lobby", 1, 1, "a".repeat(64)),
            PrimaryLobbyReceipt.DIMENSION, "a".repeat(64));
        private final List<StableLobbyWriteIntent> submissions = new ArrayList<>();
        private Submission<StablePromotion> work = new Submission<>(true, new CompletableFuture<>(), new CompletableFuture<>());
        private final LobbyFinalizationController controller = new LobbyFinalizationController(this, () -> 0, () -> {}, "previous");

        static Fixture withAdmittedWrite() {
            var fixture = new Fixture();
            fixture.accept();
            fixture.controller.dispatchDue(0);
            return fixture;
        }

        void accept() {
            controller.accept(new LobbyHealthCheckpoint(installationId, 1, LobbyHealthCheckpoint.POLICY_REVISION,
                100, 100, StableLobbyIntentFixture.hostContract()), 1);
        }

        void settle(IOException cleanupFailure) {
            work.completion().complete(new StablePromotion(receipt, cleanupFailure));
            work.workerFinished().complete(null);
            controller.settleReturnedWrite();
        }

        @Override public UUID installationId() { return installationId; }

        @Override public StableLobbyWriteIntent accept(LobbyHealthCheckpoint checkpoint, long generation) {
            return StableLobbyIntentFixture.forInstallation(receipt, checkpoint);
        }

        @Override public Submission<StablePromotion> submit(StableLobbyWriteIntent intent) {
            submissions.add(intent);
            return work;
        }
    }
}
