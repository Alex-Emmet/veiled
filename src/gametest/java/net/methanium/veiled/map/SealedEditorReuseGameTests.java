package net.methanium.veiled.map;

import static net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind.*;

import com.mojang.authlib.GameProfile;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.fixtures.LobbyTestConnection;
import net.methanium.veiled.infrastructure.world.PublishedArenaFixture;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage;
import net.methanium.veiled.infrastructure.world.RuntimeBackendGameTestFixture;
import net.methanium.veiled.infrastructure.world.VeiledWorldConfig;
import net.methanium.veiled.infrastructure.world.preparation.MinecraftWorldHost;
import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.authoring.MapEditorService;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapRevisionCommitter;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.map.persistence.MapStorageCoordinator;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.persistence.PathSourceRepository;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.map.publication.PublicationFaultInjector;
import net.methanium.veiled.map.publication.PublicationRepository.Manifest;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.runtime.EditorWorldMutationTracker;
import net.methanium.veiled.map.runtime.MapEditorWorldController;
import net.methanium.veiled.server.runtime.ServerNextTickQueue;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;

public final class SealedEditorReuseGameTests {
    @GameTest(maxTicks = 50000)
    public void editorSaveReusesAStableWorldAndRebuildsAfterAChunkEdit(GameTestHelper helper) throws Exception {
        var server = helper.getLevel().getServer();
        var connection = LobbyTestConnection.join(server, new GameProfile(UUID.randomUUID(), "SealedEditor"));
        var player = connection.player();
        var mapId = "reuse_" + UUID.randomUUID().toString().replace("-", "");
        var root = RuntimeBackendGameTestFixture.root(mapId);
        var acoustics = new AcousticArtifactStore(root.resolve("acoustics"));
        var backend = RuntimeBackendGameTestFixture.backend(server, root);
        var config = new VeiledWorldConfig("minecraft:overworld", new PositionRegion(.5, 80, .5, 0, 0, 1), "minecraft:overworld");
        var worlds = new MinecraftWorldHost(server, backend, config, acoustics);
        var pathSources = PathSourceStorage.open(root.resolve("path-source"), 2, 4);
        var maps = new MapRepository(new MapStore(root.resolve("maps")), new MapValidationService(), pathSources);
        var runtimes = new EditorRuntimeRegistry();
        var administration = new MapAdministrationService(new MapEditorService(maps, runtimes), () -> true);
        var storage = new MapStorageCoordinator();
        var committer = new MapRevisionCommitter(worlds, acoustics, new MapSaveTransactionStore(root.resolve("transactions")),
            storage, server, (reservation, map) -> CompletableFuture.completedFuture(false), PublicationFaultInjector.NONE);
        var controller = new MapEditorWorldController(server, new ServerNextTickQueue(), administration, maps, worlds, committer, runtimes);
        helper.onEachTick(() -> {
            worlds.tick(administration::advanceWorldValidation);
            controller.tick();
        });

        worlds.createNewEditorWorldAsync(mapId, UUID.randomUUID(), 5)
            .thenCompose(editor -> worlds.prepareEditorWorld(editor).thenApply(ignored -> editor))
            .thenCompose(editor -> {
                var spawn = worlds.finishNewEditorWorld(editor);
                var arena = PublishedArenaFixture.build(editor.level(), spawn, mapId, "Sealed arena");
                var draft = MapDraft.from(arena.definition());
                var point = new PathPoint(UUID.randomUUID(), spawn.x(), spawn.y(), spawn.z());
                draft.setPaths(draft.paths().addPoint(point));
                runtimes.bind(player.getUUID(), editor);
                administration.create(player, draft);
                worlds.releasePreparation(editor);
                EditorWorldMutationTracker.protect(editor.level());

                var firstSave = CompletableFuture.completedFuture(null)
                    .thenCompose(ignored -> controller.checkpoint(player, administration.prepareDraftSave(player)));
                return firstSave.thenCompose(ignored -> {
                    var before = head(maps, mapId);
                    var added = new PathPoint(UUID.randomUUID(), spawn.x() + 1, spawn.y(), spawn.z());
                    var edit = new PathSourceRepository.Edit(before.intent().source(), UUID.randomUUID(), player.getUUID(),
                        List.of(new PathSourceRepository.Put(new PathSourceRepository.Point(added))));
                    var applied = maps.editPathSource(mapId, edit, 1);
                    return applied.workerFinished().thenCompose(settled -> applied.completion()).thenComposeAsync(attempt -> {
                        var result = (PathSourceRepository.Confirmed) attempt;
                        helper.assertTrue(result.outcome().committed().isPresent(), "Path edit did not commit");
                        administration.setDisplayName(player, "Sealed arena with more paths");
                        return controller.checkpoint(player, administration.prepareDraftSave(player));
                    }, server).thenCompose(addedPath -> {
                        var after = head(maps, mapId);
                        for (var kind : List.of(MATCH_TEMPLATE, ACOUSTIC, RUNTIME_PREP)) {
                            helper.assertTrue(before.artifacts().get(kind).blob().equals(after.artifacts().get(kind).blob()),
                                "The second editor save rebuilt " + kind);
                        }
                        helper.assertFalse(before.artifacts().get(NAVIGATION).blob().equals(after.artifacts().get(NAVIGATION).blob()),
                            "The second editor save kept the old navigation");

                        long worldRevision = runtimes.worldRevision(editor);
                        // A direct chunk write bypasses the editor's Level mutation hook.
                        editor.level().getChunkAt(arena.marker()).setBlockState(arena.marker(), Blocks.DIAMOND_BLOCK.defaultBlockState(), 0);
                        helper.assertTrue(runtimes.worldRevision(editor) == worldRevision, "Fixture must leave the tracked revision unchanged");
                        administration.setDisplayName(player, "Changed sealed arena");
                        return controller.checkpoint(player, administration.prepareDraftSave(player)).thenRun(() -> {
                            var changed = head(maps, mapId);
                            var beforeWorld = after.artifacts().get(MATCH_TEMPLATE);
                            var changedWorld = changed.artifacts().get(MATCH_TEMPLATE);
                            helper.assertFalse(beforeWorld.validationResult().equals(changedWorld.validationResult()),
                                "The third editor save kept the old sealed inventory despite the chunk edit");
                            var published = maps.require(mapId);
                            helper.assertTrue(published.artifactRevision() == published.revision(),
                                "The changed world did not publish at the new artifact revision");
                        });
                    });
                }).whenCompleteAsync((ignored, failure) -> {
                    EditorWorldMutationTracker.unprotect(editor.level());
                    administration.cancel(player);
                    runtimes.remove(player.getUUID(), editor);
                    worlds.release(editor);
                }, server);
            }).whenComplete((ignored, failure) -> helper.runAfterDelay(1, () -> {
                connection.close();
                storage.close();
                worlds.shutdown();
                maps.closePathSource().join();
                if (failure != null) helper.fail(failure.toString());
                else helper.succeed();
            }));
    }

    private static Manifest head(MapRepository maps, String mapId) {
        try {
            var selected = maps.sourcePublication(mapId).orElseThrow();
            return maps.publications().orElseThrow().committedManifest(selected.operationId()).orElseThrow();
        } catch (SQLException failure) {
            throw new java.util.concurrent.CompletionException(failure);
        }
    }
}
