package net.methanium.veiled.world;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.acoustic.*;
import net.methanium.veiled.game.MatchId;
import net.methanium.veiled.map.*;
import net.minecraft.gametest.framework.GameTestHelper;

public final class PublishedAcousticsGameTests {
    @GameTest(maxTicks = 50000)
    public void successiveMatchesReusePublishedTopologyWithoutCompilerJobs(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        String id = "reuse_" + UUID.randomUUID().toString().replace("-", "");
        var root = FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/gametest/" + id);
        var artifacts = new AcousticArtifactStore(root.resolve("acoustics"));
        var backend = new MinecraftDynamicDimensionBackend(server, new MinecraftServerLevelLifecycle(server),
            new WorldTemplateStore(root.resolve("templates")), root.resolve("runtime"));
        var origin = new PositionRegion(0.5, 80, 0.5, 0, 0, 1);
        var host = new MinecraftWorldHost(server, backend, new VeiledWorldConfig("minecraft:overworld", origin, "minecraft:overworld"), artifacts);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id, new CircularPlayArea(0, 0, 1),
            new VerticalPlayBounds(80, 80), origin, List.of(), List.of(), net.methanium.veiled.config.GameConfigs.standard(), 7, null);
        var grid = new AcousticGrid(-1, 1, 80, 80, -1, 1);
        artifacts.save(id, 7, new AcousticTopology(grid, NightRoomIndexBuilder.buildAll(grid), List.of(), List.of()));
        helper.onEachTick(host::tick);
        host.createNewEditorWorldAsync(id, UUID.randomUUID(), 1).thenCompose(editor ->
            host.prepareEditorWorld(editor).thenApply(ignored -> editor)).thenCompose(editor -> {
                host.publishEditorWorld(editor, map);
                host.release(editor);
                return host.createMatchWorldAsync(map, MatchId.create());
            }).thenCompose(host::prepareMatchWorld).thenCompose(first -> {
                var topology = first.acoustics().topology();
                helper.assertTrue(host.diagnostics().acousticJobs() == 0, "First match must not create compiler jobs");
                host.release(first.world());
                // A second disk read would now fail. The live server must retain the revision topology.
                artifacts.delete(id, 7);
                return host.createMatchWorldAsync(map, MatchId.create()).thenCompose(host::prepareMatchWorld).thenAccept(second -> {
                    helper.assertTrue(second.acoustics().topology() == topology, "Second match must reuse the loaded revision topology");
                    helper.assertTrue(host.diagnostics().acousticJobs() == 0, "Second match must not create compiler jobs");
                    host.release(second.world());
                });
            }).whenComplete((ignored, failure) -> helper.runAfterDelay(1, () -> {
                host.shutdown();
                if (failure != null) helper.fail(failure.toString());
                else helper.succeed();
            }));
    }
}
