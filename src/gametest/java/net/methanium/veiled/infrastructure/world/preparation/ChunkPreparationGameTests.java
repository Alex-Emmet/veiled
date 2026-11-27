package net.methanium.veiled.infrastructure.world.preparation;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;

public final class ChunkPreparationGameTests {
    private record Fixture(WorldPreparationService service, WorldIoExecutor workers) {
        void finish(GameTestHelper helper) {
            var settled = service.close();
            helper.succeedWhen(() -> {
                helper.assertTrue(settled.isDone(), "Chunk requests, readers and tickets must settle");
                settled.join();
                workers.close();
            });
        }
    }

    private static Fixture fixture(GameTestHelper helper, int capacity) {
        var service = new WorldPreparationService(capacity);
        var workers = new WorldIoExecutor("Veiled-Chunk-Test", 8);
        service.configure(new PreparationLimits(capacity, 2, 2_000_000, 128, 2_000_000), workers);
        helper.onEachTick(() -> service.tick(helper.getLevel().getServer().getTickCount()));
        return new Fixture(service, workers);
    }

    private static CompletableFuture<Object> request(GameTestHelper helper,
            HashMap<Long, CompletableFuture<Object>> requests, long chunk, String message) {
        helper.assertTrue(requests.containsKey(chunk), message);
        return requests.get(chunk);
    }

    @GameTest
    public void lobbyAdmitsBeforeBackgroundAndRetainsOnlyItsResidency(GameTestHelper helper) {
        var fixture = fixture(helper, 1);
        var preparation = fixture.service();
        var requests = new HashMap<Long, CompletableFuture<Object>>();
        var chunks = preparation.prepareLobby(helper.getLevel(),
            new LobbyChunkPlan(Set.of(1L), Set.of(2L), Set.of(3L, 4L)),
            pos -> requests.computeIfAbsent(ChunkPos.pack(pos.x(), pos.z()), ignored -> new CompletableFuture<>()));
        LobbyChunkPreparation.Active[] active = {null};
        helper.startSequence().thenWaitUntil(() -> {
            request(helper, requests, 1L, "Validation page reaches the owner thread").complete(null);
        }).thenWaitUntil(() -> {
            helper.assertTrue(requests.containsKey(2L), "Residency follows validation");
            helper.assertFalse(chunks.requiredReady().isDone(), "Admission waits for residency");
            requests.get(2L).complete(null);
        }).thenWaitUntil(() -> {
            helper.assertTrue(chunks.requiredReady().isDone(), "Required chunks become ready");
        }).thenExecute(() -> {
            active[0] = chunks.transferToRuntime();
            chunks.close();
        }).thenWaitUntil(() -> {
            active[0].tick("lobby-test");
            helper.assertTrue(preparation.ticketOwnerCount(helper.getLevel()) <= 2,
                "Optional tickets are bounded by outstanding requests plus residency");
            helper.assertTrue(requests.containsKey(3L), "Active runtime starts optional warming");
            helper.assertFalse(active[0].backgroundSettled().isDone(), "Blocked warming is independent of admission");
            requests.get(3L).complete(null);
        }).thenWaitUntil(() -> {
            active[0].tick("lobby-test");
            helper.assertTrue(requests.containsKey(4L), "Warming continues after a completion");
            helper.assertTrue(preparation.ticketOwnerCount(helper.getLevel()) <= 2, "Completed optional tickets are released");
            active[0].close();
            requests.get(4L).complete(null);
        }).thenExecute(() -> fixture.finish(helper));
    }

    @GameTest
    public void activationPreservesEntranceRequirementsAndLateCallbacksCannotReviveCancellation(GameTestHelper helper) {
        var fixture = fixture(helper, 1);
        var preparation = fixture.service();
        var requests = new HashMap<Long, CompletableFuture<Object>>();
        var chunks = preparation.prepareMatchStaged(helper.getLevel(),
            new MatchChunkPlan(Set.of(1L), Set.of(2L), Set.of(3L, 4L)), pos ->
                requests.computeIfAbsent(ChunkPos.pack(pos.x(), pos.z()), ignored -> new CompletableFuture<>()));
        var entranceReady = new CompletableFuture<Object>();
        var entrance = preparation.loadChunks(helper.getLevel(), Set.of(1L), ignored -> entranceReady);
        chunks.require(entrance);
        helper.startSequence().thenWaitUntil(() -> {
            request(helper, requests, 1L, "Initial page reaches the owner thread").complete(null);
        }).thenWaitUntil(() -> {
            helper.assertTrue(chunks.readiness().initialReady().isDone(), "Initial readiness is independent of entrance ownership");
            helper.assertTrue(requests.containsKey(2L), "Phase request was issued");
            requests.get(2L).complete(null);
        }).thenWaitUntil(() -> {
            helper.assertTrue(requests.containsKey(3L), "Background can warm while entrance is pending");
            helper.assertFalse(chunks.readiness().phaseReady().isDone(), "An overlapping entrance lease remains an independent requirement");
            entranceReady.complete(null);
        }).thenWaitUntil(() -> {
            helper.assertTrue(chunks.readiness().phaseReady().isDone(), "Entrance completion permits activation");
        }).thenExecute(() -> {
            chunks.transferToRuntime();
            helper.assertFalse(chunks.readiness().allReady().isDone(), "Activation does not wait for background warming");
            requests.get(3L).complete(null);
        }).thenWaitUntil(() -> {
            helper.assertTrue(requests.containsKey(4L), "Warming continues after a completion");
            helper.assertTrue(preparation.ticketOwnerCount(helper.getLevel()) == 4,
                "The finished background chunk releases its lease while staging and entrance ownership stay resident");
        }).thenExecute(() -> {
            chunks.cancel();
            requests.get(4L).complete(null);
            helper.assertTrue(chunks.readiness().phaseReady().isDone(), "Cancellation preserves the completed barrier");
            helper.assertTrue(chunks.readiness().allReady().isCompletedExceptionally(), "Cancellation settles the unfinished barrier");
        }).thenExecute(() -> fixture.finish(helper));
    }

    @GameTest
    public void releaseCursorRetriesFailuresWithoutLosingOwnership(GameTestHelper helper) {
        var owned = new HashSet<>(Set.of(1L, 2L, 3L));
        boolean[] fail = {true};
        var lease = new PreparedChunkLease(helper.getLevel(), owned, 0, ignored -> {
            if (fail[0]) throw new IllegalStateException("Injected removal failure");
        }, ignored -> {});
        lease.release();
        lease.retire(1);
        helper.assertTrue(owned.size() == 3, "Failed removal keeps its owned key");
        helper.assertFalse(lease.releaseCompletion().isDone(), "Removal failure keeps the receipt pending");
        fail[0] = false;
        lease.retire(1);
        helper.assertTrue(owned.size() == 2, "One tick removes at most its allowance");
        lease.retire(1);
        lease.retire(1);
        lease.retire(1);
        helper.assertTrue(lease.releaseCompletion().isDone(), "A later tick completes the retained retry");
        helper.succeed();
    }

    @GameTest
    public void failureAndCancellationReleaseOverlappingOwners(GameTestHelper helper) {
        var fixture = fixture(helper, 2);
        var preparation = fixture.service();
        var failedRequest = new CompletableFuture<Object>();
        var pendingRequest = new CompletableFuture<Object>();
        var failed = preparation.loadChunks(helper.getLevel(), Set.of(1L), ignored -> failedRequest);
        var pending = preparation.loadChunks(helper.getLevel(), Set.of(1L), ignored -> pendingRequest);
        failedRequest.completeExceptionally(new IllegalStateException("Required terrain unavailable"));
        helper.startSequence().thenWaitUntil(() -> {
            helper.assertTrue(failed.future().isCompletedExceptionally(), "Required failure prevents readiness");
            helper.assertTrue(preparation.ticketOwnerCount(helper.getLevel()) == 1,
                "Releasing one owner preserves an overlapping lease");
        }).thenExecute(() -> {
            pending.cancel();
            pendingRequest.complete(null);
            helper.assertTrue(pending.future().isCancelled(), "Cancellation fences late completion");
        }).thenExecute(() -> fixture.finish(helper));
    }
}
