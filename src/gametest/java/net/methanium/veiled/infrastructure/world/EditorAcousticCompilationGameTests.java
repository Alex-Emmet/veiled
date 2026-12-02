package net.methanium.veiled.infrastructure.world;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionRegion;

import net.methanium.veiled.infrastructure.world.preparation.MinecraftWorldHost;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftDynamicDimensionBackend;

import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationBudget;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;

public final class EditorAcousticCompilationGameTests {
    @GameTest(maxTicks = 50000)
    public void inspectionDeduplicatesLoadsCachesAndCancelsOnRuntimeRelease(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        String id = "inspect_" + UUID.randomUUID().toString().replace("-", "");
        Path root = RuntimeBackendGameTestFixture.root(id);
        var backend = RuntimeBackendGameTestFixture.backend(server, root);
        var origin = new PositionRegion(0.5, 80, 0.5, 0, 0, 1);
        var host = new MinecraftWorldHost(server, backend,
            new VeiledWorldConfig("minecraft:overworld", origin, "minecraft:overworld", new AcousticCompilationBudget(2, 2_000_000)));
        helper.onEachTick(host::tick);
        host.createNewEditorWorldAsync(id, UUID.randomUUID(), 2)
            .thenCompose(runtime -> host.prepareEditorWorld(runtime).thenApply(ignored -> runtime))
            .whenComplete((runtime, failure) -> helper.runAfterDelay(1, () -> {
                try {
                    if (failure != null) throw new IllegalStateException("Editor preparation failed", failure);
                    var spawn = host.finishNewEditorWorld(runtime);
                    int y = BlockPos.containing(spawn.x(), spawn.y(), spawn.z()).getY();
                    var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id,
                        new CircularPlayArea(spawn.x(), spawn.z(), 36), new VerticalPlayBounds(y - 1, y + 1), spawn,
                        List.of(), List.of(), net.methanium.veiled.config.model.GameConfigs.standard(), 1, null);
                    var key = AcousticCompilationKey.editor(runtime.runtimeId(), 0, 0);
                    var first = host.inspectEditorAcoustics(runtime, map, key);
                    helper.assertFalse(first.isDone(), "Inspection must wait for chunk loading and normal ticks");
                    var second = host.inspectEditorAcoustics(runtime, map, key);
                    var cancelled = host.inspectEditorAcoustics(runtime, map, key);
                    cancelled.cancel(false);
                    helper.assertFalse(second.isCancelled(), "Cancelling one caller must not cancel another inspection");
                    first.whenComplete((topology, inspectionFailure) -> helper.runAfterDelay(1, () -> {
                        try {
                            if (inspectionFailure != null) throw new IllegalStateException("Inspection failed", inspectionFailure);
                            helper.assertTrue(second.isDone() && second.getNow(null) == topology, "Repeated inspections must share the compiled topology");
                            var cached = host.inspectEditorAcoustics(runtime, map, key);
                            helper.assertTrue(cached.isDone() && cached.getNow(null) == topology, "Unchanged map must use the cached topology");
                            helper.assertTrue(host.diagnostics().acousticCache() == 1 && host.diagnostics().acousticJobs() == 0,
                                "Completed inspection must retain one topology and no jobs");
                            helper.assertTrue(runtime.level().getChunkSource().hasActiveTickets(),
                                "Temporary inspection release must preserve the editor's normal preparation ticket");
                            var changed = host.inspectEditorAcoustics(runtime, map, AcousticCompilationKey.editor(runtime.runtimeId(), 0, 1));
                            host.release(runtime);
                            helper.getLevel().getServer().managedBlock(changed::isDone);
                            helper.assertTrue(changed.isCompletedExceptionally(), "Runtime release must cancel inspection even while chunks load");
                             helper.assertTrue(host.diagnostics().acousticCache() == 0 && host.diagnostics().acousticJobs() == 0,
                                 "Runtime release must clear all acoustic ownership");
                             host.shutdown();
                            helper.succeed();
                        } catch (Throwable error) {
                            helper.fail(error.toString());
                        }
                    }));
                } catch (Throwable error) {
                    helper.fail(error.toString());
                }
            }));
    }
}
