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
    public void publicationBuildsNavigationAndMarkerFreeMatchVariant(GameTestHelper helper) {
        publicationVariant(helper, net.methanium.veiled.navigation.NavigationPublicationMode.REQUIRED, true);
    }
    @GameTest(maxTicks = 50000)
    public void disabledNavigationStillBuildsMarkerFreeMatchVariant(GameTestHelper helper) {
        publicationVariant(helper, net.methanium.veiled.navigation.NavigationPublicationMode.DISABLED, true);
    }
    @GameTest(maxTicks = 50000)
    public void disabledSharingStillPublishesRequiredNavigation(GameTestHelper helper) {
        publicationVariant(helper, net.methanium.veiled.navigation.NavigationPublicationMode.REQUIRED, false);
    }
    private void publicationVariant(GameTestHelper helper, net.methanium.veiled.navigation.NavigationPublicationMode mode, boolean sharing) {
        var server = helper.getLevel().getServer();
        String id = "variants_" + UUID.randomUUID().toString().replace("-", "");
        var root = FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/gametest/" + id);
        var artifacts = new AcousticArtifactStore(root.resolve("acoustics"));
        var templates = new WorldTemplateStore(root.resolve("templates"));
        var backend = new MinecraftDynamicDimensionBackend(server, new MinecraftServerLevelLifecycle(server), templates, root.resolve("runtime"));
        var defaults = new VeiledWorldConfig("minecraft:overworld", new PositionRegion(.5, 80, .5, 0, 0, 1), "minecraft:overworld");
        var host = new MinecraftWorldHost(server, backend, new VeiledWorldConfig(defaults.lobbyLevelId(), defaults.lobbySpawn(),
            defaults.newMapStemId(), defaults.acousticBudget(), defaults.preparationTimeouts(), defaults.acousticScanMode(),
            defaults.preparationLimits(), sharing, mode), artifacts);
        helper.onEachTick(host::tick);
        host.createNewEditorWorldAsync(id, UUID.randomUUID(), 3).thenCompose(editor -> host.prepareEditorWorld(editor)
            .thenCompose(ignored -> {
                var spawn = host.finishNewEditorWorld(editor);
                var marker = net.minecraft.core.BlockPos.containing(spawn.x() + 1, spawn.y(), spawn.z());
                var origin = net.minecraft.core.BlockPos.containing(spawn.x(), spawn.y(), spawn.z());
                for (var floor : net.minecraft.core.BlockPos.betweenClosed(origin.offset(-4, -1, -4), origin.offset(4, -1, 4)))
                    editor.level().setBlockAndUpdate(floor, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
                for (var border : net.minecraft.core.BlockPos.betweenClosed(marker.offset(0, 0, -4), marker.offset(0, 5, 4)))
                    editor.level().setBlockAndUpdate(border, net.methanium.veiled.block.VeiledBlocks.ROOM_BORDER.defaultBlockState());
                var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id,
                    new CircularPlayArea(spawn.x(), spawn.z(), 3),
                    new VerticalPlayBounds((int) spawn.y() - 1, (int) spawn.y() + 5), spawn, List.of(), List.of(),
                    net.methanium.veiled.config.GameConfigs.standard(), 1, null);
                return host.compileEditorAcoustics(editor, map, AcousticCompilationKey.publication(editor.runtimeId(), 0, 0))
                    .thenCompose(topology -> {
                         helper.assertTrue((topology.navigation() != null) == (mode != net.methanium.veiled.navigation.NavigationPublicationMode.DISABLED), "Publication mode controls detached compilation");
                        var committer = new MapRevisionCommitter(host, artifacts, new MapSaveTransactionStore(root.resolve("transactions")), server, ignoredId -> {});
                        return committer.commitPublishedAsync(editor, map, topology, () -> {});
                    }).thenCompose(nothing -> {
                        helper.assertTrue(templates.matchVariants().validate(id, 1, true).valid(), "Match variant must have a valid manifest");
                         helper.assertTrue(artifacts.navigationArtifacts().exists(id, 1) == (mode != net.methanium.veiled.navigation.NavigationPublicationMode.DISABLED), "Navigation durability follows publication mode independently of sharing");
                        helper.assertTrue(editor.level().getBlockState(marker).is(net.methanium.veiled.block.VeiledBlocks.ROOM_BORDER), "Editor markers must remain intact");
                         var metadata = MapDraft.from(map).build(2).withArtifactRevision(1);
                         return host.createMatchWorldAsync(metadata, MatchId.create()).thenCompose(runtime -> {
                             helper.assertTrue(runtime.definition().revision() == 2 && runtime.definition().artifactRevision() == 1,
                                 "Runtime clone lost the metadata-only artifact reference");
                            // Inspect the clone before prepareMatchWorld can run any compatibility cleanup.
                            return new WorldPreparationService().prepareMatch(runtime.level(), map).future().thenCompose(loaded -> {
                                try { helper.assertTrue(runtime.level().getBlockState(marker).isAir(), "Template clone must already omit markers before preparation"); }
                                finally { loaded.release(); }
                                return host.prepareMatchWorld(runtime);
                            });
                         }).thenCompose(prepared -> {
                             helper.assertTrue(prepared.world().level().getBlockState(marker).isAir(), "Match clone must omit editor markers");
                             var transfer = prepared.navigation();
                             helper.assertTrue((transfer != null) == (sharing && mode != net.methanium.veiled.navigation.NavigationPublicationMode.DISABLED), "Sharing controls runtime transfer only");
                             host.release(prepared.world());
                             artifacts.navigationArtifacts().delete(id, 1);
                              return host.createMatchWorldAsync(metadata, MatchId.create()).thenCompose(host::prepareMatchWorld).thenAccept(warm -> {
                                 helper.assertTrue(warm.navigation() == transfer, "Warm startup reuses the exact transfer without reading or encoding");
                                 host.release(warm.world()); host.release(editor);
                             });
                        });
                    });
            })).whenComplete((ignored, failure) -> helper.runAfterDelay(1, () -> {
                host.shutdown();
                if (failure == null) helper.succeed(); else helper.fail(failure.toString());
            }));
    }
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
