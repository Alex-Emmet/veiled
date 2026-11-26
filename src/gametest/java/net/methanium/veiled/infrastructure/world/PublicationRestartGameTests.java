package net.methanium.veiled.infrastructure.world;

import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapRevisionCommitter;
import net.methanium.veiled.map.persistence.MapSaveRecovery;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.map.publication.PublicationCheckpoint;

import net.methanium.veiled.infrastructure.world.runtime.MinecraftDynamicDimensionBackend;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftServerLevelLifecycle;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.navigation.compilation.CapturedMapGeometry;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.NightRoomIndexBuilder;
import net.methanium.veiled.infrastructure.acoustic.geometry.PublishedAcousticGeometry;

import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;

/** Opt-in subprocess test. The first process deliberately bypasses every shutdown hook. */
public final class PublicationRestartGameTests {
    @GameTest(maxTicks = 50000)
    public void restartPublication(GameTestHelper helper) throws Exception {
        String requested = System.getProperty("veiled.test.recoveryCheckpoint");
        if (requested == null) { helper.succeed(); return; }
        var checkpoint = PublicationCheckpoint.valueOf(requested);
        Path root = FabricLoader.getInstance().getGameDir();
        var server = helper.getLevel().getServer();
        var templates = new WorldTemplateStore(root.resolve("probe/templates"));
        var artifacts = new AcousticArtifactStore(root.resolve("probe/acoustics"));
        var transactions = new MapSaveTransactionStore(root.resolve("probe/transactions"));
        var maps = new MapRepository(new MapStore(root.resolve("probe/maps")), new MapValidationService());
        var backend = new MinecraftDynamicDimensionBackend(server, new MinecraftServerLevelLifecycle(server), templates,
            root.resolve("probe/runtime"));
        var marker = new BlockPos(0, 80, 0);
        if (System.getProperty("veiled.test.recoveryPhase").equals("crash")) {
            ServerLevel source = backend.cloneWorld(new WorldSource.Generated("minecraft:overworld"), "source");
            source.getChunkSource().addTicketAndLoadWithRadius(TicketType.PLAYER_LOADING, new ChunkPos(0, 0), 2)
                .whenComplete((loaded, failure) -> helper.runAfterDelay(1, () -> {
                    if (failure != null) throw new IllegalStateException(failure);
                    source.setBlockAndUpdate(marker, Blocks.GOLD_BLOCK.defaultBlockState());
                    backend.publishTemplateRevision("recovery_probe", 1, "source");
                    var grid = new AcousticGrid(0, 0, 0, 0, 0, 0);
                    var topology = new AcousticTopology(grid, NightRoomIndexBuilder.buildAll(grid,
                        new PublishedAcousticGeometry(grid, List.of())), List.of(), List.of());
                    artifacts.save("recovery_probe", 1, topology);
                    maps.save(definition(1));
                    source.setBlockAndUpdate(marker, Blocks.DIAMOND_BLOCK.defaultBlockState());
                    var artifactIo = new WorldIoExecutor("Veiled-Recovery-Probe-Artifact", 8);
                    var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
                        (proxy, method, arguments) -> {
                            if (method.getName().equals("publishEditorWorldAsync")) return backend.publishTemplateRevisionAsync("recovery_probe", 2, "source");
                            else if (method.getName().equals("publishMatchTemplateAsync")) return backend.publishMatchTemplateAsync("recovery_probe", 2, "source");
                            else if (method.getName().equals("submitArtifact")) {
                                @SuppressWarnings("unchecked") var operation = (java.util.concurrent.Callable<Object>) arguments[1];
                                return artifactIo.supplyTimed((net.methanium.veiled.debug.performance.PerformanceStage) arguments[0], operation);
                            }
                            else if (!method.getName().equals("publishCompiledAcoustics")) throw new AssertionError(method.getName());
                            return null;
                        });
                    var storage = new net.methanium.veiled.map.persistence.MapStorageCoordinator();
                    var target = definition(2);
                    var stagedNavigation = stagedNavigation(artifacts, target);
                    new MapRevisionCommitter(worlds, artifacts, transactions, storage, server,
                        (reservation, mapId) -> java.util.concurrent.CompletableFuture.completedFuture(false), reached -> {
                            if (reached != checkpoint) return;
                            try {
                                Files.writeString(root.resolve("crashed-at.txt"), reached.name());
                                DurableFiles.forceFile(root.resolve("crashed-at.txt"));
                                DurableFiles.forceDirectory(root);
                            } catch (java.io.IOException error) { throw new IllegalStateException(error); }
                            Runtime.getRuntime().halt(73);
                        }).commitPublishedAsync(null, target, new net.methanium.veiled.infrastructure.acoustic.compilation.MapCompilationResult(topology, stagedNavigation),
                            new MapRevisionCommitter.MetadataCommit(
                                () -> {}, () -> maps.persistDefinition(target, false), receipt -> {
                                    if (!server.isSameThread()) throw new AssertionError("Metadata installation left the server thread");
                                    maps.installPersisted(receipt);
                                })).whenComplete((ignored, error) -> {
                                storage.close();
                                helper.fail(error == null ? "Publication did not reach " + checkpoint : error.toString());
                            });
                }));
            return;
        }
        if (!Files.readString(root.resolve("crashed-at.txt")).equals(checkpoint.name())) throw new AssertionError("Wrong crash checkpoint");
        new MapSaveRecovery(maps, templates, artifacts, transactions).recover();
        long revision = checkpoint.ordinal() >= PublicationCheckpoint.MAP_METADATA_COMMITTED.ordinal() ? 2 : 1;
        if (maps.require("recovery_probe").revision() != revision || !templates.validate("recovery_probe", revision, true).valid()
                || !transactions.loadAll().isEmpty() || templates.exists("recovery_probe", 2) != (revision == 2)
                || artifacts.exists("recovery_probe", 2) != (revision == 2)
                || artifacts.navigationArtifacts().exists("recovery_probe", 2) != (revision == 2)
                || templates.matchVariants().exists("recovery_probe", 2) != (revision == 2)) throw new AssertionError("Invalid recovered filesystem state");
        if (revision == 2) {
            var recovered = maps.require("recovery_probe");
            if (!recovered.paths().equals(definition(2).paths()))
                throw new AssertionError("Recovered map lost its authored paths");
            var navigation = artifacts.navigationArtifacts().validate(recovered.worldTemplateId(), 2,
                NavigationValidationInput.from(recovered), () -> {});
            if (navigation.formatVersion() != PagedNavigationFile.SHARDED_ROUTED_FORMAT)
                throw new AssertionError("Recovered wrong navigation format");
        }
        ServerLevel restored = backend.cloneWorld(new WorldSource.Template("recovery_probe", revision), "restored");
        if (Files.exists(root.resolve("probe/runtime/source"))) throw new AssertionError("Interrupted runtime was not reclaimed");
        restored.getChunkSource().addTicketAndLoadWithRadius(TicketType.PLAYER_LOADING, new ChunkPos(0, 0), 2)
            .whenComplete((loaded, failure) -> helper.runAfterDelay(1, () -> {
                if (failure != null) throw new IllegalStateException(failure);
                if (!restored.getBlockState(marker).is(revision == 2 ? Blocks.DIAMOND_BLOCK : Blocks.GOLD_BLOCK))
                    throw new AssertionError("Recovered live world has the wrong revision");
                backend.deleteWorld("restored");
                if (server.getLevel(restored.dimension()) != null) throw new AssertionError("Recovered world remained registered");
                for (var level : server.getAllLevels()) if (level == restored) throw new AssertionError("Recovered world remained enumerated");
                backend.cloneWorld(new WorldSource.Template("recovery_probe", revision), "restored");
                backend.deleteWorld("restored");
                backend.shutdown();
                try { Files.writeString(root.resolve("recovery-verified.txt"), Long.toString(revision)); }
                catch (java.io.IOException error) { throw new IllegalStateException(error); }
                helper.succeed();
            }));
    }

    private static MapDefinition definition(long revision) {
        var position = new PositionRegion(8.5, 80, 8.5, 0, 0, 1);
        var draft = MapDraft.from(new MapDefinition(MapDefinition.CURRENT_SCHEMA, "recovery_probe", "Recovery probe",
            "recovery_probe", new CircularPlayArea(8.5, 8.5, 4), position,
            List.of(new PlayerSlot(position, position)), List.of(position),
            net.methanium.veiled.config.model.GameConfigs.standard(), revision, position));
        if (revision == 2) {
            var first = new PathPoint(new UUID(0, 1), 6.125, 80, 8.5);
            var second = new PathPoint(new UUID(0, 2), 8.5, 80, 8.5);
            draft.setPaths(new PathNetworkDefinition(List.of(first, second),
                List.of(new PathLink(new UUID(0, 3), first.id(), second.id(), PathLink.Direction.BOTH))));
        }
        return draft.build(revision);
    }

    private static net.methanium.veiled.infrastructure.navigation.storage.StagedNavigationArtifact stagedNavigation(
            AcousticArtifactStore artifacts, MapDefinition definition) {
        try {
            return artifacts.navigationArtifacts().prepare(navigationGeometry(definition), () -> {});
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static CapturedMapGeometry navigationGeometry(MapDefinition definition) {
        var floor = new PalettedContainer<>(Blocks.STONE.defaultBlockState(), Strategy.createForBlockStates(net.minecraft.world.level.block.Block.BLOCK_STATE_REGISTRY));
        var air = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(
            net.minecraft.world.level.block.Block.BLOCK_STATE_REGISTRY));
        return new CapturedMapGeometry(definition, Map.of(SectionPos.asLong(0, 4, 0), new AcousticSectionSnapshot(floor),
            SectionPos.asLong(0, 5, 0), new AcousticSectionSnapshot(air)));
    }
}
