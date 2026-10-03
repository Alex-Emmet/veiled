package net.methanium.veiled.world;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.acoustic.*;
import net.methanium.veiled.map.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;

public final class EditorAcousticCompilationGameTests {
    @GameTest(maxTicks = 50000)
    public void inspectionDeduplicatesLoadsCachesAndCancelsOnRuntimeRelease(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        String id = "inspect_" + UUID.randomUUID().toString().replace("-", "");
        Path root = FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/gametest/" + id);
        var backend = new MinecraftDynamicDimensionBackend(server, new MinecraftServerLevelLifecycle(server),
            new WorldTemplateStore(root.resolve("templates")), root.resolve("runtime"));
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
                        new CircularPlayArea(spawn.x(), spawn.z(), 2), new VerticalPlayBounds(y - 1, y + 1), spawn,
                        List.of(), List.of(), net.methanium.veiled.config.GameConfigs.standard(), 1, null);
                    var key = AcousticCompilationKey.editor(runtime.runtimeId(), 0, 0);
                    var first = host.inspectEditorAcoustics(runtime, map, key);
                    helper.assertFalse(first.isDone(), "Inspection must wait for chunk loading and normal ticks");
                    helper.assertTrue(first == host.inspectEditorAcoustics(runtime, map, key), "Repeated inspection must reuse its preparation future");
                    first.whenComplete((topology, inspectionFailure) -> helper.runAfterDelay(1, () -> {
                        try {
                            if (inspectionFailure != null) throw new IllegalStateException("Inspection failed", inspectionFailure);
                            var cached = host.inspectEditorAcoustics(runtime, map, key);
                            helper.assertTrue(cached.isDone() && cached.getNow(null) == topology, "Unchanged map must use the cached topology");
                            helper.assertTrue(host.diagnostics().acousticCache() == 1 && host.diagnostics().acousticJobs() == 0,
                                "Completed inspection must retain one topology and no jobs");
                            helper.assertTrue(runtime.level().getChunkSource().hasActiveTickets(),
                                "Temporary inspection release must preserve the editor's normal preparation ticket");
                            var changed = host.inspectEditorAcoustics(runtime, map, AcousticCompilationKey.editor(runtime.runtimeId(), 0, 1));
                            host.release(runtime);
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
