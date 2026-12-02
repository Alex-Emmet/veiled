package net.methanium.veiled.map;

import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.authoring.MapEditorService;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.runtime.MapEditorWorldController;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.fixtures.OperatorElevation;
import net.methanium.veiled.infrastructure.world.api.RuntimeCreation;

import java.lang.reflect.Proxy;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.server.runtime.ServerNextTickQueue;
import net.methanium.veiled.server.runtime.ServerNextTickQueueFixture;
import net.methanium.veiled.infrastructure.world.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;

public final class WorkspacePreparationGameTests {
    @GameTest
    public void nextTickLimitsRetainQueuedWorkAndSettleDiscardedOwnership(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var queue = ServerNextTickQueueFixture.withFixedClock();
        var executed = new java.util.ArrayList<Integer>();
        var discarded = new AtomicInteger();
        queue.schedule(server, () -> {
            executed.add(0);
            queue.schedule(server, () -> executed.add(17));
        });
        for (int index = 1; index <= 16; index++) {
            int task = index;
            queue.schedule(server, () -> executed.add(task));
        }
        queue.runScheduled(server);
        helper.assertTrue(executed.equals(java.util.stream.IntStream.range(0, 16).boxed().toList()),
            "One tick must drain only the first budgeted tasks");
        queue.runScheduled(server);
        helper.assertTrue(executed.get(16) == 16 && executed.get(17) == 17,
            "Deferred tasks must retain FIFO order");

        for (int index = 0; index < 256; index++) {
            queue.schedule(server, ServerNextTickQueue.Kind.EDITOR_PREPARATION, () -> {}, discarded::incrementAndGet);
        }
        boolean rejected = false;
        try {
            queue.schedule(server, () -> {});
        } catch (java.util.concurrent.RejectedExecutionException full) {
            rejected = true;
        }
        helper.assertTrue(rejected && queue.clear(server) == 256 && discarded.get() == 256,
            "Shutdown must settle work retained at the admission limit");
        helper.succeed();
    }

    @GameTest
    public void departingCreatorDoesNotCancelAnotherEditorsPreparation(GameTestHelper helper) {
        var first = helper.makeMockServerPlayerInLevel();
        var second = helper.makeMockServerPlayerInLevel();
        var server = helper.getLevel().getServer();
        var operator = new OperatorElevation();
        operator.grant(server, second);
        String id = "waiting_" + UUID.randomUUID().toString().replace("-", "");
        var repository = new MapRepository(new MapStore(FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/gametest/" + id)), new MapValidationService());
        var point = helper.absolutePos(BlockPos.ZERO);
        var spawn = new PositionRegion(point.getX(), point.getY(), point.getZ(), 0, 0, 1);
        var definition = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id,
            new CircularPlayArea(spawn.x(), spawn.z(), 2), spawn, java.util.List.of(), java.util.List.of(),
            net.methanium.veiled.config.model.GameConfigs.standard(), 1);
        repository.saveDraft(definition);
        var runtimes = new EditorRuntimeRegistry();
        var maps = new MapAdministrationService(new MapEditorService(repository, runtimes), () -> true);
        var created = new CompletableFuture<RuntimeMap>();
        var creationSettled = created.handle((runtime, failure) -> (Void) null);
        RuntimeCreation creation = new RuntimeCreation() {
            @Override public String runtimeId() { return id; }
            @Override public CompletableFuture<RuntimeMap> result() { return created.copy(); }
            @Override public RuntimeMap take() { return created.join(); }
            @Override public void cancel() { created.cancel(false); }
            @Override public CompletableFuture<Void> workersFinished() { return creationSettled.copy(); }
            @Override public CompletableFuture<Void> quiesced() { return creationSettled.copy(); }
            @Override public CompletableFuture<Void> settled() { return creationSettled.copy(); }
        };
        var leases = new AtomicInteger();
        var releases = new AtomicInteger();
        var leaseOwner = new AtomicReference<UUID>();
        var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> switch (method.getName()) {
                case "templateState" -> WorldState.AVAILABLE;
                case "openEditorWorld" -> {
                    leases.incrementAndGet();
                    leaseOwner.set((UUID) arguments[1]);
                    yield creation;
                }
                case "prepareEditorWorld" -> CompletableFuture.completedFuture(null);
                case "releasePreparation" -> null;
                case "lobby", "recoveryLocation" -> new WorldLocation(helper.getLevel(), spawn);
                case "leaveScene" -> null;
                case "enterLobby" -> { net.methanium.veiled.server.connection.MinecraftPlayerAdapter.teleport((net.minecraft.server.level.ServerPlayer) arguments[0], helper.getLevel(), spawn); yield null; }
                case "advanceRelease" -> { releases.incrementAndGet(); yield true; }
                default -> throw new UnsupportedOperationException(method.getName());
            });
        var queue = ServerNextTickQueueFixture.withFixedClock();
        var controller = new MapEditorWorldController(server, queue, maps, repository, worlds, null, runtimes);
        controller.open(first, id);
        controller.open(second, id);
        helper.assertTrue(leases.get() == 1, "Waiting editors must share one pending lease");
        controller.deferDisconnected(first.getUUID());
        helper.assertTrue(controller.hasPendingPreparation(second.getUUID()), "Second editor must remain waiting");
        helper.assertFalse(controller.hasPendingPreparation(first.getUUID()), "Departing editor must leave only their request");
        var runtime = new RuntimeMap(definition, id, helper.getLevel(), WorldPurpose.EDIT);
        created.complete(runtime);
        helper.runAfterDelay(2, () -> {
            try {
                queue.runScheduled(server);
                controller.tick();
                helper.assertTrue(runtimes.get(second.getUUID()) == runtime, "Waiting participant must receive the prepared runtime");
                helper.assertTrue(maps.workspaceFor(second.getUUID()).id().equals(leaseOwner.get()), "Template lease owner must be the stable workspace ID");
                helper.assertFalse(maps.hasActiveSession(first.getUUID()), "Departing creator must not be attached");
                helper.assertTrue(releases.get() == 0, "Creator departure must not release the shared preparation");
                controller.cancel(second);
                helper.assertTrue(releases.get() == 1, "Final departure must release exactly once");
                helper.succeed();
            } finally {
                operator.restore(server);
                maps.abandonStaleSession(first.getUUID());
                maps.abandonStaleSession(second.getUUID());
                first.discard(); second.discard();
            }
        });
    }
}
