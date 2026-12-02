package net.methanium.veiled.infrastructure.world.preparation;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.world.RuntimeBackendGameTestFixture;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.runtime.EditorWorldMutationTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;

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

    @GameTest(maxTicks = 3000)
    public void frozenCaptureReturnsCreditAfterEvictionAndPreservesOtherOwners(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        String id = "capture_" + UUID.randomUUID().toString().replace("-", "");
        var backend = RuntimeBackendGameTestFixture.backend(server, RuntimeBackendGameTestFixture.root(id));
        var level = backend.cloneWorld(new WorldSource.Generated("minecraft:overworld"), id);
        var fixture = fixture(helper, 1);
        var preparation = fixture.service();
        long first = ChunkPos.pack(31, 32);
        long second = ChunkPos.pack(32, 32);
        long independent = ChunkPos.pack(64, 64);
        var origin = new PositionRegion(512, 100, 520, 0, 0, 1);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id,
            new CircularPlayArea(origin.x(), origin.z(), 2), new VerticalPlayBounds(99, 101), origin,
            List.of(), List.of(), GameConfigs.standard(), 1, null);
        var marker = new BlockPos(511, 100, 520);
        var stand = new ArmorStand(level, 511.5, 101, 520.5);
        stand.setNoGravity(true);
        var tickProbe = new ArmorStand(level, 1024.5, 101, 1024.5);
        tickProbe.setNoGravity(true);
        level.setChunkForced(64, 64, true);
        level.addFreshEntity(tickProbe);
        var observed = new AtomicReference<ServerLevel>(level);
        var evictedWhileFrozen = new AtomicBoolean();
        ServerChunkEvents.CHUNK_UNLOAD.register((current, chunk) -> {
            if (current == observed.get() && chunk.getPos().pack() == first)
                evictedWhileFrozen.set(EditorWorldMutationTracker.protectedForSave(current));
        });
        var initial = preparation.prepareRequiredChunks(level, Set.of(first, independent));
        WorldPreparationService.AcousticCaptureChunkWindow[] capture = {null};
        int[] lastEntityTick = {0};
        helper.startSequence().thenWaitUntil(() -> {
            helper.assertTrue(initial.future().isDone(), "Waiting for source and independent chunks");
            initial.future().join();
            helper.assertTrue(tickProbe.tickCount > 0, "The independently forced chunk must tick before the freeze");
        }).thenExecute(() -> {
            level.getChunkSource().getChunkNow(31, 32).setBlockState(marker, Blocks.EMERALD_BLOCK.defaultBlockState(), 0);
            level.addFreshEntity(stand);
            lastEntityTick[0] = tickProbe.tickCount;
            EditorWorldMutationTracker.protect(level);
            capture[0] = preparation.prepareAcousticCapture(level, map);
        }).thenWaitUntil(() -> {
            helper.assertTrue(capture[0].ready(first), "Waiting for the first capture column");
        }).thenExecute(() -> {
            initial.future().join().releaseChunk(first);
            level.noSave = true;
            capture[0].copied(first);
        }).thenWaitUntil(() -> {
            helper.assertTrue(preparation.ticketOwnerCount(level) == 1, "Waiting for the capture ticket to be removed");
        }).thenExecute(() -> {
            helper.assertFalse(evictedWhileFrozen.get(), "Region-copy protection must suspend the unload pump");
            helper.assertFalse(capture[0].ready(second), "A removed ticket must not return the capture credit");
            level.noSave = false;
        }).thenWaitUntil(() -> {
            helper.assertTrue(capture[0].ready(second), "Waiting for the next capture column");
            helper.assertTrue(evictedWhileFrozen.get(), "The first column must unload during the freeze");
            helper.assertTrue(stand.getRemovalReason() == Entity.RemovalReason.UNLOADED_TO_CHUNK,
                "Its persisted entity must unload before returning the capture credit");
            helper.assertTrue(tickProbe.tickCount == lastEntityTick[0], "Chunk retirement must not tick entities");
            helper.assertFalse(level.setBlockAndUpdate(marker, Blocks.STONE.defaultBlockState()), "Editor mutation stays blocked");
            helper.assertTrue(level.getChunkSource().getChunkNow(64, 64) != null, "An independent lease must stay resident");
        }).thenExecute(() -> {
            capture[0].copied(second);
            capture[0].handle().cancel();
        }).thenWaitUntil(() -> {
            helper.assertTrue(capture[0].retirement().isDone(), "Waiting for capture retirement to settle");
        }).thenExecute(() -> {
            observed.set(null);
            EditorWorldMutationTracker.unprotect(level);
            helper.assertTrue(level.getBlockState(marker).is(Blocks.EMERALD_BLOCK), "Unloading must persist the dirty source block");
            level.setChunkForced(64, 64, false);
            initial.cancel();
        }).thenWaitUntil(() -> {
            helper.assertTrue(initial.settlement().isDone(), "Waiting for source lease release");
        }).thenExecute(() -> {
            backend.deleteWorld(id);
            backend.shutdown();
            fixture.finish(helper);
        });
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
    public void partialRetirementWaitsForReleaseAndSurvivesCancellation(GameTestHelper helper) {
        var owned = new java.util.LinkedHashSet<>(java.util.List.of(1L, 2L));
        var retired = new HashSet<Long>();
        boolean[] fail = {true};
        var lease = new PreparedChunkLease(helper.getLevel(), owned, 0, chunk -> {
            if (fail[0]) throw new IllegalStateException("Injected removal failure");
            retired.add(chunk);
        }, ignored -> {});
        var first = new CompletableFuture<Void>();
        lease.retireChunk(1L, () -> first.complete(null));
        lease.retire(1);
        helper.assertFalse(first.isDone(), "An encoded column still owns its ticket when removal fails");

        lease.release();
        fail[0] = false;
        lease.retire(1);
        helper.assertTrue(first.isDone() && retired.equals(Set.of(1L)),
            "Full release must acknowledge the same pending column after removing its ticket");
        helper.assertFalse(lease.releaseCompletion().isDone(), "The second column remains owned");
        lease.retire(2);
        helper.assertTrue(lease.releaseCompletion().isDone() && retired.equals(Set.of(1L, 2L)),
            "Remaining ownership settles within the shared allowance");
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
