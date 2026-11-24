package net.methanium.veiled.infrastructure.world;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.persistence.MapRevisionCommitter;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;

import net.methanium.veiled.infrastructure.world.preparation.MinecraftWorldHost;
import net.methanium.veiled.infrastructure.world.preparation.WorldPreparationService;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftDynamicDimensionBackend;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftServerLevelLifecycle;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;

import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.NightRoomIndexBuilder;

import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.game.session.state.MatchId;
import net.minecraft.gametest.framework.GameTestHelper;

public final class PublishedAcousticsGameTests {
    @GameTest(maxTicks = 50000)
    public void lobbyPublicationSealsAndLoadsWithoutMatchState(GameTestHelper helper) {
        publicationVariant(helper, net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode.DISABLED, true, true);
    }
    @GameTest(maxTicks = 50000)
    public void publicationBuildsNavigationAndMarkerFreeMatchVariant(GameTestHelper helper) {
        publicationVariant(helper, net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode.REQUIRED, true);
    }
    @GameTest(maxTicks = 50000)
    public void disabledNavigationStillBuildsMarkerFreeMatchVariant(GameTestHelper helper) {
        publicationVariant(helper, net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode.DISABLED, true);
    }
    @GameTest(maxTicks = 50000)
    public void disabledSharingStillPublishesRequiredNavigation(GameTestHelper helper) {
        publicationVariant(helper, net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode.REQUIRED, false);
    }
    private void publicationVariant(GameTestHelper helper, net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode mode, boolean sharing) {
        publicationVariant(helper, mode, sharing, false);
    }
    private void publicationVariant(GameTestHelper helper, net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode mode, boolean sharing, boolean lobby) {
        var server = helper.getLevel().getServer();
        String id = "variants_" + UUID.randomUUID().toString().replace("-", "");
        var root = RuntimeBackendGameTestFixture.root(id);
        var artifacts = new AcousticArtifactStore(root.resolve("acoustics"));
        var templates = new WorldTemplateStore(root.resolve("templates"));
        var backend = new MinecraftDynamicDimensionBackend(server, new MinecraftServerLevelLifecycle(server), templates, root.resolve("runtime"));
        var defaults = new VeiledWorldConfig("minecraft:overworld", new PositionRegion(.5, 80, .5, 0, 0, 1), "minecraft:overworld");
        var host = new MinecraftWorldHost(server, backend, new VeiledWorldConfig(defaults.lobbyLevelId(), defaults.lobbySpawn(),
            defaults.newMapStemId(), defaults.acousticBudget(), defaults.preparationTimeouts(), defaults.acousticScanMode(),
            defaults.preparationLimits(), sharing, mode).withArtifactRetentionBytes(32L * 1024 * 1024), artifacts);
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
                     new VerticalPlayBounds((int) Math.floor(spawn.y() - (lobby ? spawn.target().verticalTolerance() : 1)), (int) spawn.y() + 5), spawn, List.of(), List.of(),
                     net.methanium.veiled.config.model.GameConfigs.standard(), 1, null, null, 1,
                     lobby ? MapKind.LOBBY : MapKind.MATCH, net.methanium.veiled.map.spatial.SpatialMetadata.EMPTY);
                return host.compileEditorAcoustics(editor, map, AcousticCompilationKey.publication(editor.runtimeId(), 0, 0))
                    .thenCompose(topology -> {
                          helper.assertTrue(topology.hasNavigationOutput() == (lobby || mode != net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode.DISABLED), "Lobby publication requires navigation even when match navigation is disabled");
                        var storage = new net.methanium.veiled.map.persistence.MapStorageCoordinator();
                        var committer = new MapRevisionCommitter(host, artifacts, new MapSaveTransactionStore(root.resolve("transactions")), storage, server,
                            (reservation, mapId) -> java.util.concurrent.CompletableFuture.completedFuture(false),
                            net.methanium.veiled.map.publication.PublicationFaultInjector.NONE);
                        return committer.commitPublishedAsync(editor, map, topology, testMetadata(map, () -> {}))
                            .thenAccept(MapRevisionCommitter::requireComplete).whenComplete((completionValue, failure) -> storage.close());
                    }).thenCompose(nothing -> {
                        helper.assertTrue(templates.matchVariants().validate(id, 1, true).valid(), "Match variant must have a valid manifest");
                          helper.assertTrue(artifacts.navigationArtifacts().exists(id, 1) == (lobby || mode != net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode.DISABLED), "Navigation durability follows publication profile independently of sharing");
                         helper.assertTrue(editor.level().getBlockState(marker).is(net.methanium.veiled.block.VeiledBlocks.ROOM_BORDER), "Editor markers must remain intact");
                         if (lobby) {
                             var releases = new net.methanium.veiled.server.lobby.LobbyReleaseStore(root.resolve("releases"), root, templates, artifacts, host.artifactPins());
                             var lobbyHost = new net.methanium.veiled.server.lobby.PrimaryLobbyHostContract(
                                 net.methanium.veiled.infrastructure.world.runtime.Minecraft263PrimaryLobbyAdapter.CONTRACT,
                                 net.methanium.veiled.hosting.HostCompatibility.current(List.of("minecraft:overworld")),
                                 "minecraft:overworld", -64, 384);
                             var content = net.methanium.veiled.server.lobby.content.HostContentSnapshot.capture(server);
                             return host.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_ARTIFACT_WRITE,
                                 () -> {
                                     var sealed = releases.seal("candidate", map, lobbyHost, content);
                                     if (!releases.read("candidate").equals(sealed)) throw new AssertionError("Release did not retain its exact embedded definition");
                                     var before = releases.readDocument("candidate").identity();
                                     releases.seal("candidate", map, lobbyHost, content);
                                     if (!releases.readDocument("candidate").identity().equals(before)) {
                                         throw new AssertionError("An equivalent seal changed the manifest identity");
                                     }
                                     var navigation = artifacts.navigationArtifacts().path(id, 1);
                                     var bytes = java.nio.file.Files.readAllBytes(navigation);
                                     try {
                                         java.nio.file.Files.write(navigation, new byte[]{1}, java.nio.file.StandardOpenOption.APPEND);
                                         try {
                                             releases.verify(sealed);
                                             throw new AssertionError("Modified release artifacts were accepted");
                                         } catch (java.io.IOException | IllegalStateException expected) {}
                                         try {
                                             net.methanium.veiled.server.lobby.LobbyReleaseStore.verifyFiles(root, sealed);
                                             throw new AssertionError("Tampered lobby files passed portable verification");
                                         } catch (java.io.IOException expected) {}
                                     } finally { java.nio.file.Files.write(navigation, bytes); }
                                     releases.verify(sealed);
                                     checkPortableInventory(root, releases, sealed);
                                     return sealed;
                                 }).thenComposeAsync(release -> {
                                     helper.assertTrue(host.artifactPins().pinned(id, 1), "Sealed release must retain compiled artifacts");
                                     var context = net.methanium.veiled.spatial.SpatialContextId.create();
                                     var lease = net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(server).open(context);
                                     return host.createLobbyWorldAsync(map, context).thenCompose(runtime -> host.prepareLobbyWorld(runtime, release, lease.sink()))
                                         .thenAccept(prepared -> {
                                             helper.assertTrue(prepared.navigation() != null, "Lobby must load its required graph");
                                             helper.assertTrue(prepared.world().level().getBlockState(marker).isAir(), "Lobby runtime must omit authoring markers");
                                             helper.assertTrue(prepared.world().purpose() == WorldPurpose.LOBBY, "Lobby must not use a match lease");
                                             host.releasePreparation(prepared.world());
                                             host.release(prepared.world()); host.release(editor);
                                         }).whenComplete((completed, failure) -> lease.close());
                                 }, server);
                         }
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
                             helper.assertTrue(prepared.acoustics().topology().paged(), "Match runtime must open the published acoustic pages");
                             var transfer = prepared.navigation();
                             helper.assertTrue((transfer != null) == (sharing && mode != net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode.DISABLED), "Sharing controls runtime transfer only");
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
        var root = RuntimeBackendGameTestFixture.root(id);
        var artifacts = new AcousticArtifactStore(root.resolve("acoustics"));
        var backend = RuntimeBackendGameTestFixture.backend(server, root);
        var origin = new PositionRegion(0.5, 80, 0.5, 0, 0, 1);
        var host = new MinecraftWorldHost(server, backend, new VeiledWorldConfig("minecraft:overworld", origin, "minecraft:overworld").withArtifactRetentionBytes(4096), artifacts);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id, new CircularPlayArea(0, 0, 1),
            new VerticalPlayBounds(80, 80), origin, List.of(), List.of(), net.methanium.veiled.config.model.GameConfigs.standard(), 7, null);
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

    private static net.methanium.veiled.map.persistence.MapRevisionCommitter.MetadataCommit testMetadata(
            net.methanium.veiled.map.model.MapDefinition definition, Runnable commit) {
        return new net.methanium.veiled.map.persistence.MapRevisionCommitter.MetadataCommit(
            () -> {}, () -> { commit.run(); return new net.methanium.veiled.map.persistence.MapRepository.PersistedDefinition(definition, false); }, ignored -> {});
    }

    // Lobby inventories serialize canonical slash paths and verify files through the portable resolver.
    private static void checkPortableInventory(java.nio.file.Path root, net.methanium.veiled.server.lobby.LobbyReleaseStore releases,
            net.methanium.veiled.server.lobby.LobbyRelease sealed) throws java.io.IOException {
        var paths = sealed.artifacts().stream().map(net.methanium.veiled.server.lobby.LobbyRelease.Artifact::path).toList();
        if (!paths.equals(paths.stream().sorted().toList()) || paths.stream().anyMatch(path -> path.indexOf('\\') >= 0
                || !path.equals(net.methanium.veiled.hosting.catalogue.archive.PackagePaths.requireCanonical(path))))
            throw new AssertionError("Lobby inventory paths must be sorted canonical portable strings");
        net.methanium.veiled.server.lobby.LobbyReleaseStore.verifyFiles(root, sealed);
        var manifest = new String(releases.readManifest("candidate"), java.nio.charset.StandardCharsets.UTF_8);
        var foreign = manifest.replace(paths.getFirst(), paths.getFirst().replace("/", "\\\\"));
        try {
            net.methanium.veiled.server.lobby.LobbyReleaseStore.decodeManifest("candidate",
                foreign.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            throw new AssertionError("Foreign-separator lobby metadata was accepted");
        } catch (java.io.IOException expected) {}
        if (!java.util.Arrays.equals(releases.readManifest("candidate"), manifest.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
            throw new AssertionError("Verification rewrote sealed lobby metadata");
    }
}
