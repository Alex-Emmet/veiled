package net.methanium.veiled.infrastructure.world.preparation;

import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.NightRoomIndexBuilder;
import net.methanium.veiled.infrastructure.acoustic.geometry.RuntimeAcousticGeometry;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.spatial.NamedLocation;
import net.methanium.veiled.map.spatial.SpatialMetadata;

import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;

public final class ChunkPreparationGameTests {
    @GameTest
    public void lobbyPlansTerrainAcrossEdgesAndKeepsPortalChunksResident(GameTestHelper helper) {
        var preparation = new WorldPreparationService(1);
        var spawn = new PositionRegion(15.5, 80, 8.5, 0, 0, 1);
        var target = new PositionRegion(8.5, 80, 31.9, 0, 0, 1);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "coverage", "Coverage", "coverage",
            new CircularPlayArea(20, 20, 40), new VerticalPlayBounds(75, 90), spawn, List.of(), List.of(),
            GameConfigs.standard(), 1, null, null, 1, MapKind.LOBBY,
            new SpatialMetadata(List.of(new NamedLocation("edge", "test.edge", target)), List.of()));
        var portal = new BlockPos(40, 80, 8);
        var grid = new AcousticGrid(0, 47, 80, 80, 0, 31);
        var base = new AcousticTopology(grid, NightRoomIndexBuilder.buildAll(grid), List.of(), List.of());
        var topology = RuntimeAcousticGeometry.refresh(base, base, Set.of(portal),
            ignored -> Blocks.OAK_TRAPDOOR.defaultBlockState());

        var plan = preparation.planLobbyChunks(map, topology);
        helper.assertTrue(plan.validation().containsAll(Set.of(ChunkPos.pack(0, 1), ChunkPos.pack(0, 2))),
            "Named location must validate both sides of the seam");
        helper.assertTrue(plan.residency().containsAll(Set.of(ChunkPos.pack(0, 0), ChunkPos.pack(1, 0))),
            "Standing collision queries extend past the spawn's containing chunk");
        helper.assertTrue(plan.residency().contains(ChunkPos.pack(2, 0)), "The distant portal chunk must stay resident");
        helper.assertTrue(java.util.Collections.disjoint(plan.beforeAdmission(), plan.background()),
            "Background work must exclude required chunks");
        helper.succeed();
    }

    @GameTest
    public void lobbyAdmitsWithBlockedBackgroundAndRuntimeClosesTransferredTickets(GameTestHelper helper) {
        var preparation = new WorldPreparationService(1);
        var level = helper.getLevel();
        var plan = new LobbyChunkPlan(Set.of(1L), Set.of(2L), () -> Set.of(3L));
        var requests = new HashMap<Long, CompletableFuture<Object>>();
        var chunks = preparation.prepareLobby(level, plan, pos ->
            requests.computeIfAbsent(ChunkPos.pack(pos.x(), pos.z()), ignored -> new CompletableFuture<>()));
        requests.get(1L).complete(null);

        helper.startSequence().thenWaitUntil(() -> {
            helper.assertTrue(requests.containsKey(2L), "Residency request must follow validation");
            helper.assertFalse(chunks.requiredReady().isDone(), "Pending residency must prevent admission");
            requests.get(2L).complete(null);
        }).thenWaitUntil(() -> {
            helper.assertTrue(chunks.requiredReady().isDone(), "Await required chunk completion");
            var active = chunks.transferToRuntime();
            chunks.close();
            helper.assertTrue(preparation.ticketOwnerCount(level) == 1, "Transfer keeps only residency");
            active.tick("lobby-game-test");
            helper.assertTrue(requests.containsKey(3L), "Active runtime must start optional prefetch");
            helper.assertFalse(active.backgroundSettled().isDone(), "Blocked background has its own pending future");
            helper.assertTrue(chunks.requiredReady().isDone(), "Blocked background cannot unset required readiness");

            active.close();
            requests.get(3L).complete(null);
            helper.assertTrue(active.backgroundSettled().isCompletedExceptionally(), "Runtime must own background cancellation");
            helper.assertTrue(preparation.ticketOwnerCount(level) == 0, "Runtime close must release all ticket ownership");
        }).thenSucceed();
    }

    @GameTest
    public void lobbyRequiredFailureAndPreTransferCancellationReleaseAllTickets(GameTestHelper helper) {
        var preparation = new WorldPreparationService(1);
        var level = helper.getLevel();
        var plan = new LobbyChunkPlan(Set.of(1L), Set.of(), () -> {
            throw new AssertionError("A failed or cancelled lobby cannot start background work");
        });
        var failure = new CompletableFuture<Object>();
        var failed = preparation.prepareLobby(level, plan, ignored -> failure);
        failure.completeExceptionally(new IllegalStateException("Required terrain unavailable"));

        helper.startSequence().thenWaitUntil(() -> {
            helper.assertTrue(failed.requiredReady().isCompletedExceptionally(), "Required load failure must prevent readiness");
            failed.close();
            helper.assertTrue(preparation.ticketOwnerCount(level) == 0, "Failed required chunk must release its ticket");

            var open = new CompletableFuture<Object>();
            var cancelled = preparation.prepareLobby(level, plan, ignored -> open);
            cancelled.close();
            open.complete(null);
            helper.assertTrue(cancelled.requiredReady().isCompletedExceptionally(), "Cancellation must fence late required loads");
            helper.assertTrue(preparation.ticketOwnerCount(level) == 0, "Pre-transfer cancellation must release all tickets");
        }).thenSucceed();
    }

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
