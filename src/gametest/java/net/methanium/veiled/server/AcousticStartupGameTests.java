package net.methanium.veiled.server;

import net.methanium.veiled.game.session.state.*;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;

public final class AcousticStartupGameTests {
    @GameTest(environment = "veiled-gametest:isolated_acoustic_startup", maxTicks = 50000)
    public void unresolvedPreparationTimesOutAndReleasesItsRuntimeAndTickets(GameTestHelper helper) {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        String id = "timeout_" + UUID.randomUUID().toString().replace("-", "");
        var origin = new PositionRegion(0, 80, 0, 0, 0, 1);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id, new CircularPlayArea(0, 0, 1),
            new net.methanium.veiled.map.model.geometry.VerticalPlayBounds(80, 80), origin, List.of(), List.of(),
            net.methanium.veiled.config.model.GameConfigs.standard(), 1, null);
        var grid = new net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid(-1, 1, 80, 80, -1, 1);
        manager.acousticArtifacts.save(id, 1, new net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology(grid,
            net.methanium.veiled.infrastructure.acoustic.geometry.NightRoomIndexBuilder.buildAll(grid), List.of(), List.of()));
        MapWorldTestFixture.prepare(manager, id, UUID.randomUUID(), 1).thenCompose(editor -> {
                manager.worldHost.publishEditorWorld(editor, map);
                manager.worldHost.release(editor);
                return manager.worldHost.createMatchWorldAsync(map, MatchId.create());
            }).whenComplete((runtime, failure) -> helper.runAfterDelay(1, () -> {
                if (failure != null) { helper.fail(failure.toString()); return; }
                try {
                    int baseline = manager.worldHost.diagnostics().preparationLeases();
                    int baselineJobs = manager.worldHost.diagnostics().acousticJobs();
                    var never = new java.util.concurrent.CompletableFuture<net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime>();
                    var worlds = (net.methanium.veiled.infrastructure.world.WorldHost) java.lang.reflect.Proxy.newProxyInstance(
                        net.methanium.veiled.infrastructure.world.WorldHost.class.getClassLoader(), new Class<?>[]{net.methanium.veiled.infrastructure.world.WorldHost.class},
                        (proxy, method, arguments) -> switch (method.getName()) {
                            case "openMatchWorld" -> MapWorldTestFixture.offeredMatch(runtime);
                            case "prepareMatchWorld" -> {
                                manager.worldHost.prepareMatchWorld(runtime);
                                yield never;
                            }
                            // Cancelling the real preparation stops its chunk queue; otherwise release waits for issued chunk work to settle.
                            case "cancelPreparation" -> {
                                manager.worldHost.cancelPreparation(runtime);
                                yield null;
                            }
                            default -> throw new UnsupportedOperationException(method.getName());
                        });
                    long tick = manager.server.getTickCount();
                    var clock = new java.util.concurrent.atomic.AtomicLong();
                    var pending = new MatchStartupCoordinator.PendingMatchStart(MatchId.create(), null, tick, clock::get);
                    pending.prepare(worlds, map, null, () -> false, Runnable::run, ignored -> {
                        throw new AssertionError("Unresolved preparation created a session");
                    }, () -> tick);
                    manager.matchRuntime.replacePendingForFixture(pending);
                    helper.assertTrue(manager.worldHost.diagnostics().preparationLeases() == baseline + 1,
                        "Pending chunk work must be registered immediately");
                    clock.set(java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(manager.worldHost.preparationTimeouts().chunkLoadMillis()) + 1);
                    manager.startup.finishPendingMatchStart(tick);
                    helper.assertTrue(manager.matchRuntime.pending() == null && manager.matchRuntime.active() == null,
                        "Timeout must clear pending and active matches");
                    helper.succeedWhen(() -> {
                        helper.assertTrue(manager.server.getLevel(runtime.level().dimension()) == null, "Timeout must release its runtime");
                        helper.assertTrue(manager.worldHost.diagnostics().preparationLeases() <= baseline, "Timeout must release preparation handles");
                        helper.assertTrue(manager.worldHost.diagnostics().acousticJobs() <= baselineJobs,
                            "Timeout must not retain acoustic jobs beyond those owned by concurrent tests");
                    });
                } catch (Throwable error) { helper.fail(error.toString()); }
            }));
    }

    @GameTest(environment = "veiled-gametest:isolated_acoustic_startup", maxTicks = 50000)
    public void invalidHouseRejectsSessionAndReleasesFailedMatchClone(GameTestHelper helper) {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        String id = "invalid_acoustic_" + UUID.randomUUID().toString().replace("-", "");
        MapWorldTestFixture.prepare(manager, id, UUID.randomUUID(), 3)
            .whenComplete((editor, failure) -> helper.runAfterDelay(1, () -> {
                try {
                    if (failure != null) throw new IllegalStateException("Editor preparation failed", failure);
                    var spawn = manager.worldHost.finishNewEditorWorld(editor);
                    var blocked = new PositionRegion(spawn.x(), spawn.y() - 1, spawn.z(), 0, 0, 1);
                    editor.level().setBlockAndUpdate(BlockPos.containing(blocked.x(), blocked.y(), blocked.z()), Blocks.STONE.defaultBlockState());
                    var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id,
                        new CircularPlayArea(spawn.x(), spawn.z(), 3), spawn, List.of(new PlayerSlot(blocked, spawn)), List.of(spawn),
                        net.methanium.veiled.config.model.GameConfigs.standard(), 1);
                    manager.worldHost.compileEditorAcoustics(editor, map,
                        net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey.editor(editor.runtimeId(), 0, 0))
                        .thenAccept(topology -> {
                    manager.acousticArtifacts.save(map.worldTemplateId(), map.revision(), topology.topology());
                    manager.worldHost.publishEditorWorld(editor, map);
                    manager.worldHost.release(editor);
                    var pending = new MatchStartupCoordinator.PendingMatchStart(MatchId.create());
                    pending.prepare(manager.worldHost, map, () -> false, helper.getLevel().getServer(), ignored -> {
                        throw new AssertionError("Session was constructed before house validation succeeded");
                    });
                    pending.ready().whenComplete((ignored, preparationFailure) -> helper.runAfterDelay(1, () -> {
                        try {
                            pending.drainProgress(manager.server.getTickCount());
                            var cause = preparationFailure instanceof java.util.concurrent.CompletionException wrapped
                                ? wrapped.getCause() : preparationFailure;
                            helper.assertTrue(cause instanceof net.methanium.veiled.map.validation.MapCompilationException invalid
                                    && invalid.issues().stream().anyMatch(issue -> issue.code().equals("map.acoustic.house_room_invalid")),
                                "Solid house anchor must fail acoustic validation: " + cause);
                            helper.assertTrue(pending.progress().stage() == net.methanium.veiled.infrastructure.world.preparation.MatchPreparationStage.VALIDATING_ACOUSTICS,
                                "Expected acoustic validation failure, got " + pending.progress().stage());
                            helper.assertTrue(pending.session() == null && manager.session() == null, "Failed preparation must not start a session");
                            helper.assertTrue(pending.runtime() != null, "Cleanup must retain the cloned runtime");
                            var cleanup = manager.shutdown.cleanupFailedStart(pending.matchId(), pending.session(), pending.runtime(),
                                manager.server.getTickCount(), null);
                            if (cleanup != null) throw cleanup;
                            helper.succeedWhen(() -> {
                                helper.assertTrue(manager.server.getLevel(pending.runtime().level().dimension()) == null,
                                    "Failed match clone must be detached and released");
                                helper.assertTrue(manager.shutdown.pendingFailedStartCleanup == null,
                                    "Successful rollback must not retain a cleanup entry");
                            });
                        } catch (Throwable error) { helper.fail(error.getMessage()); }
                    }));
                    }).exceptionally(compileFailure -> { helper.fail(compileFailure.toString()); return null; });
                } catch (Throwable error) { helper.fail(error.getMessage()); }
            }));
    }
}
