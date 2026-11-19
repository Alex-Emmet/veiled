package net.methanium.veiled.infrastructure.world.preparation;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PositionRegion;

import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

public final class ChunkPreparationGameTests {
    @GameTest
    public void activationRetainsBackgroundOwnershipAndShutdownStopsLateCallbacks(GameTestHelper helper) {
        var preparation = new WorldPreparationService(1);
        var requests = new HashMap<Long, CompletableFuture<Object>>();
        var plan = new MatchChunkPlan(java.util.Set.of(1L), java.util.Set.of(2L), java.util.Set.of(3L, 4L));
        var chunks = preparation.prepareMatchStaged(helper.getLevel(), plan, pos -> {
            var future = new CompletableFuture<Object>(); requests.put(net.minecraft.world.level.ChunkPos.pack(pos.x(), pos.z()), future); return future;
        });
        requests.get(1L).complete(null);
        int[] step = {0};
        helper.onEachTick(() -> {
            switch (step[0]) {
                case 0 -> {
                    if (!chunks.readiness().initialReady().isDone() || !requests.containsKey(2L)) return;
                    helper.assertFalse(chunks.readiness().phaseReady().isDone(), "Phase barrier still waits");
                    step[0]++; requests.get(2L).complete(null);
                }
                case 1 -> {
                    if (!chunks.readiness().phaseReady().isDone() || !requests.containsKey(3L)) return;
                    chunks.readiness().phaseReady().join(); chunks.transferToRuntime();
                    helper.assertFalse(chunks.readiness().allReady().isDone(), "Activation does not require background");
                    helper.assertTrue(preparation.ticketOwnerCount(helper.getLevel()) == 3, "Active runtime retains issued tickets");
                    step[0]++; requests.get(3L).complete(null);
                }
                case 2 -> {
                    if (!requests.containsKey(4L)) return;
                    step[0]++; chunks.cancel(); requests.get(4L).complete(null);
                }
                case 3 -> {
                    helper.assertTrue(preparation.ticketOwnerCount(helper.getLevel()) == 0, "Shutdown releases all ticket owners");
                    helper.assertTrue(chunks.readiness().allReady().isCompletedExceptionally(), "Late callbacks cannot revive cancellation");
                    helper.succeed();
                }
            }
        });
    }
    @GameTest
    public void everyRequiredChunkHasItsOwnReadinessFuture(GameTestHelper helper) {
        var preparation = new WorldPreparationService(128);
        var spawn = new PositionRegion(0, 80, 0, 0, 0, 1);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "coverage", "Coverage", "coverage",
            new CircularPlayArea(0, 0, 64), spawn, List.of(), List.of(), net.methanium.veiled.config.model.GameConfigs.standard(), 1);
        var required = preparation.matchChunks(map);
        var requests = new HashMap<Long, CompletableFuture<Object>>();
        var handle = preparation.loadChunks(helper.getLevel(), required, pos -> {
            var future = new CompletableFuture<Object>();
            if (requests.put(net.minecraft.world.level.ChunkPos.pack(pos.x(), pos.z()), future) != null) throw new AssertionError("Duplicate preparation request");
            return future;
        });
        helper.assertTrue(requests.keySet().equals(required), "Every required chunk must receive a preparation request");
        helper.assertTrue(handle.requiredChunks() == required.size(), "Handle must report exact required count");
        var unresolved = requests.values().iterator().next();
        requests.values().stream().filter(future -> future != unresolved).forEach(future -> future.complete(null));
        helper.assertFalse(handle.future().isDone(), "One unfinished required chunk must prevent readiness");
        var server = helper.getLevel().getServer();
        var barrier = new CompletableFuture<Integer>();
        server.schedule(new net.minecraft.server.TickTask(server.getTickCount(), () -> {
            int completedBeforeLast = handle.completedChunks();
            unresolved.complete(null);
            server.schedule(new net.minecraft.server.TickTask(server.getTickCount(), () -> barrier.complete(completedBeforeLast)));
        }));
        helper.succeedWhen(() -> {
            helper.assertTrue(barrier.isDone(), "Server queue must process the readiness callbacks");
            helper.assertTrue(barrier.join() == required.size() - 1, "Progress must count available chunks only");
            helper.assertTrue(handle.future().isDone(), "Last required chunk must complete preparation on the server queue");
            helper.assertTrue(handle.future().join().radius() == 0, "Exact chunks need radius-zero tickets");
            handle.cancel();
            handle.cancel();
            helper.assertTrue(preparation.ticketOwnerCount(helper.getLevel()) == 0, "Completed lease must release all owners");
        });
    }

    @GameTest
    public void failureAndCancellationReleaseTicketsEvenWhenOtherChunksNeverComplete(GameTestHelper helper) {
        var preparation = new WorldPreparationService();
        var required = java.util.Set.of(net.minecraft.world.level.ChunkPos.pack(0, 0), net.minecraft.world.level.ChunkPos.pack(1, 0));
        var unresolved = new CompletableFuture<>();
        var failed = new CompletableFuture<>();
        var handle = preparation.loadChunks(helper.getLevel(), required, pos -> pos.x() == 0 ? failed : unresolved);
        failed.completeExceptionally(new IllegalStateException("Chunk failed"));
        helper.runAfterDelay(1, () -> {
            helper.assertTrue(handle.future().isCompletedExceptionally(), "Failure must not wait for unfinished chunks");
            helper.assertTrue(preparation.ticketOwnerCount(helper.getLevel()) == 0, "Failure must release every ticket owner");
            var cancelled = preparation.loadChunks(helper.getLevel(), required, pos -> new CompletableFuture<>());
            cancelled.cancel();
            helper.assertTrue(cancelled.future().isCancelled(), "Cancellation must stop readiness");
            helper.assertTrue(preparation.ticketOwnerCount(helper.getLevel()) == 0, "Cancellation must release every owner");
            helper.succeed();
        });
    }
}
