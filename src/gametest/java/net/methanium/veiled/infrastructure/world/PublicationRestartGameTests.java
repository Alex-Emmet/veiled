package net.methanium.veiled.infrastructure.world;

import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.persistence.MapDefinitionPublication;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapRevisionCommitter;
import net.methanium.veiled.map.persistence.MapSaveRecovery;
import net.methanium.veiled.map.persistence.MapSaveTransaction.NativeCheckpoint;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.map.persistence.MapStorageCoordinator;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.map.publication.PublicationCheckpoint;
import net.methanium.veiled.map.publication.PublicationOutcome;
import net.methanium.veiled.map.publication.PublicationProgress;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.server.runtime.MatchMapSourceAccess;

import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftDynamicDimensionBackend;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftServerLevelLifecycle;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.compilation.MapCompilationResult;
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
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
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
        boolean nativeDraft = requested.startsWith("NATIVE_");
        boolean beforeNativeCommit = requested.equals("NATIVE_CHECKPOINT_PREPARED");
        var checkpoint = nativeDraft ? PublicationCheckpoint.MAP_METADATA_COMMITTED : PublicationCheckpoint.valueOf(requested);
        Path root = FabricLoader.getInstance().getGameDir();
        Path sourceRoot = root.resolve("probe/path-source");
        var server = helper.getLevel().getServer();
        var templates = new WorldTemplateStore(root.resolve("probe/templates"));
        var artifacts = new AcousticArtifactStore(root.resolve("probe/acoustics"));
        var transactions = new MapSaveTransactionStore(root.resolve("probe/transactions"));
        var pathSource = nativeDraft ? PathSourceStorage.open(sourceRoot, 2, 4) : null;
        var maps = new MapRepository(new MapStore(root.resolve("probe/maps")), new MapValidationService(), pathSource);
        var backend = new MinecraftDynamicDimensionBackend(server, new MinecraftServerLevelLifecycle(server), templates,
            root.resolve("probe/runtime"));
        var marker = new BlockPos(0, 80, 0);
        if (System.getProperty("veiled.test.recoveryPhase").equals("crash")) {
            helper.onEachTick(backend::tick);
            ServerLevel source = backend.cloneWorld(new WorldSource.Generated("minecraft:overworld"), "source");
            source.getChunkSource().addTicketAndLoadWithRadius(TicketType.PLAYER_LOADING, new ChunkPos(0, 0), 2)
                .whenComplete((loaded, failure) -> helper.runAfterDelay(1, () -> {
                    if (failure != null) throw new IllegalStateException(failure);
                    source.setBlockAndUpdate(marker, Blocks.GOLD_BLOCK.defaultBlockState());
                    backend.publishTemplateRevision("recovery_probe", 1, "source");
                    var grid = new AcousticGrid(0, 0, 0, 0, 0, 0);
                    var topology = new AcousticTopology(grid, NightRoomIndexBuilder.buildAll(grid,
                        new PublishedAcousticGeometry(grid, List.of())), List.of(), List.of());
                    if (nativeDraft) {
                        maps.saveDraft(definition(1));
                    } else {
                        artifacts.save("recovery_probe", 1, topology);
                        maps.save(definition(1));
                    }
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
                    var storage = new MapStorageCoordinator();
                    var committer = new MapRevisionCommitter(worlds, artifacts, transactions, storage, server,
                        (reservation, mapId) -> CompletableFuture.completedFuture(false), reached -> {
                            if (!beforeNativeCommit && reached == checkpoint) crash(root, requested);
                        });
                    var target = nativeDraft ? nativeDraftDefinition() : definition(2);
                    Consumer<MapRepository.PersistedDefinition> install = receipt -> {
                        if (!server.isSameThread()) throw new AssertionError("Metadata installation left the server thread");
                        maps.installPersisted(receipt);
                    };
                    var commit = nativeDraft ? commitNativeDraft(committer, maps, target, install, root, beforeNativeCommit)
                        : committer.commitPublishedAsync(null, target, new MapCompilationResult(
                            topology, stagedNavigation(artifacts, target)), new MapRevisionCommitter.MetadataCommit(
                                () -> {}, () -> maps.persistDefinition(target, false), install));
                    commit.whenComplete((outcome, error) -> {
                        storage.close();
                        helper.fail(error == null ? "Publication did not reach " + requested + ": " + outcome : error.toString());
                    });
                }));
            return;
        }
        if (!Files.readString(root.resolve("crashed-at.txt")).equals(requested)) throw new AssertionError("Wrong crash checkpoint");
        var nativeCheckpoint = nativeDraft ? transactions.loadAll().getFirst().nativeCheckpoint() : null;
        if (nativeDraft && (nativeCheckpoint == null || nativeCheckpoint.definitionRevision() != 2)) {
            throw new AssertionError("Missing native checkpoint evidence");
        }
        if (beforeNativeCommit && !Files.isDirectory(sourceRoot.resolve("draft-checkpoints").resolve(nativeCheckpoint.stagingDirectory()))) {
            throw new AssertionError("Prepared native checkpoint lost its staged delta");
        }
        var recovery = new MapSaveRecovery(maps, templates, artifacts, transactions).recover();
        if (!recovery.blockedMaps().isEmpty()) throw new AssertionError("Recovery blocked: " + recovery.blockedMaps());
        boolean committed = !beforeNativeCommit && checkpoint.ordinal() >= PublicationCheckpoint.MAP_METADATA_COMMITTED.ordinal();
        long revision = committed ? 2 : 1;
        boolean published = committed && !nativeDraft;
        if (maps.requireEditable("recovery_probe").revision() != revision || !templates.validate("recovery_probe", revision, true).valid()
                || !transactions.loadAll().isEmpty() || templates.exists("recovery_probe", 2) != committed
                || artifacts.exists("recovery_probe", 2) != published
                || artifacts.navigationArtifacts().exists("recovery_probe", 2) != published
                || templates.matchVariants().exists("recovery_probe", 2) != published) throw new AssertionError("Invalid recovered filesystem state");
        if (nativeDraft) verifyNativeDraft(pathSource, sourceRoot, nativeCheckpoint, committed);
        if (published) {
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
                if (nativeDraft) maps.closePathSource().join();
                try { Files.writeString(root.resolve("recovery-verified.txt"), Long.toString(revision)); }
                catch (java.io.IOException error) { throw new IllegalStateException(error); }
                helper.succeed();
            }));
    }

    @GameTest(maxTicks = 1000)
    public void catalogueVerificationAfterRestart(GameTestHelper helper) throws Exception {
        if (System.getProperty("veiled.test.recoveryCheckpoint") != null) {
            helper.succeed();
            return;
        }

        Path root = FabricLoader.getInstance().getGameDir().resolve("catalogue-restart");
        Path sourceRoot = root.resolve("path-source");
        var healthy = definition("catalogue_healthy", 1);
        var broken = definition("catalogue_broken", 1);
        var repair = definition("catalogue_broken", 2);
        UUID brokenId;
        var writer = PathSourceStorage.openCatalogue(sourceRoot, 2, 4);
        try {
            publishDefinition(writer, healthy);
            brokenId = publishDefinition(writer, broken);
            var maps = new MapRepository(new MapStore(root.resolve("maps")), new MapValidationService(), writer);
            maps.saveDraft(repair);
            var manifest = writer.publications().committedManifest(brokenId).orElseThrow();
            var digest = manifest.artifacts().get(PublicationRepository.ArtifactKind.MAP_DEFINITION).blob().digest().hex();
            Files.delete(sourceRoot.resolve("database/publication-blobs/objects").resolve(digest));
        } finally {
            writer.close().join();
        }

        var source = PathSourceStorage.openCatalogue(sourceRoot, 2, 4);
        var maps = new MapRepository(new MapStore(root.resolve("maps")), new MapValidationService(), source);
        var io = new WorldIoExecutor("Veiled-Catalogue-Restart-Probe", 1);
        var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> {
                if (!method.getName().equals("submitArtifactJob")) throw new AssertionError(method.getName());
                return io.submit((java.util.concurrent.Callable<?>) arguments[1]);
            });
        var access = new MatchMapSourceAccess(maps, false, () -> null, () -> null, () -> worlds, () -> null, () -> null);
        long limit = helper.getTick() + 500;
        helper.onEachTick(() -> {
            try {
                long tick = helper.getTick();
                access.advancePublicationAvailability(tick, broken.id());
                var entry = maps.sourceCatalogueEntry(broken.id()).orElseThrow();
                if (entry.availability() != PathSourceStorage.Availability.UNAVAILABLE || maps.get(healthy.id()) == null) {
                    if (tick >= limit) throw new AssertionError("Catalogue verification did not settle");
                    return;
                }
                if (!helper.getLevel().getServer().isSameThread() || !healthy.equals(maps.get(healthy.id()))
                        || maps.get(broken.id()) != null || !entry.identity().operationId().equals(brokenId)
                        || entry.diagnostic().isBlank() || !repair.equals(maps.getEditable(broken.id()))) {
                    throw new AssertionError("Catalogue discovery, ownership or repair data differs after restart");
                }
            } catch (RuntimeException | AssertionError failure) {
                access.closePublicationAvailability().thenCompose(ignored -> io.drain()).thenCompose(ignored -> source.close());
                throw failure;
            }
            access.closePublicationAvailability().thenCompose(ignored -> io.drain()).thenCompose(ignored -> source.close()).join();
            helper.succeed();
        });
    }

    private static UUID publishDefinition(PathSourceStorage storage, MapDefinition map) throws Exception {
        var repository = storage.publications();
        var intent = new PublicationRepository.Intent(UUID.randomUUID(), UUID.randomUUID(), storage.ensureSource(map),
            new PublicationRepository.Digest("a".repeat(64)), Optional.empty(), PublicationRepository.Policy.CURRENT_DRAFT,
            Map.of(PublicationRepository.ArtifactKind.MAP_DEFINITION, MapDefinitionPublication.compatibility(map)));
        if (repository.begin(intent).state() != PublicationRepository.State.PENDING) {
            throw new AssertionError("Test publication was not admitted");
        }
        MapDefinitionPublication.install(repository, intent, map);
        if (!(repository.publish(intent) instanceof PublicationRepository.Confirmed receipt)
                || receipt.outcome().state() != PublicationRepository.State.COMMITTED) {
            throw new AssertionError("Test publication did not commit");
        }
        return intent.id();
    }

    private static CompletableFuture<PublicationOutcome> commitNativeDraft(
            MapRevisionCommitter committer, MapRepository maps, MapDefinition target,
            Consumer<MapRepository.PersistedDefinition> install, Path root, boolean beforeCommit) {
        var operation = UUID.randomUUID();
        var actor = UUID.randomUUID();
        var source = maps.pathSourceHead(target.id()).orElseThrow();
        var metadata = new MapRevisionCommitter.MetadataCommit(() -> {}, record -> maps.persistEditorDraft(target, source,
            operation, actor, new IoCancellation(), evidence -> {
                record.accept(evidence);
                if (beforeCommit) crash(root, "NATIVE_CHECKPOINT_PREPARED");
            }), install);
        return committer.commitDraftAsync(null, target, metadata, PublicationProgress.NONE, new PreparationTrace(operation));
    }

    private static void verifyNativeDraft(PathSourceStorage source, Path sourceRoot, NativeCheckpoint checkpoint, boolean committed)
            throws IOException {
        var head = source.head("recovery_probe").orElseThrow();
        if (!head.mapId().equals(checkpoint.expected().mapId()) || head.ordinal() != checkpoint.expected().ordinal() + (committed ? 1 : 0)) {
            throw new AssertionError("Recovered native source has the wrong head: " + head);
        }
        var expected = committed ? nativeDraftDefinition() : definition(1);
        try (var view = source.pin(head)) {
            var destination = LegacySourceReader.destinationId(expected.id(), "day-spawn", expected.daySpawn());
            if (!view.destination(destination).orElseThrow().target().target().equals(expected.daySpawn().target())) {
                throw new AssertionError("Recovered native source has the wrong destination");
            }
        }
        if (Files.exists(sourceRoot.resolve("draft-checkpoints").resolve(checkpoint.stagingDirectory()))) {
            throw new AssertionError("Native checkpoint staging was retained after recovery");
        }
    }

    private static MapDefinition nativeDraftDefinition() {
        var draft = MapDraft.from(definition(1));
        draft.setDaySpawn(new PositionRegion(9.5, 80, 8.5, 0, 0, 1));
        return draft.build(2);
    }

    private static void crash(Path root, String checkpoint) {
        try {
            DurableFiles.writeUtf8(root.resolve("crashed-at.txt"), checkpoint);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        Runtime.getRuntime().halt(73);
    }

    private static MapDefinition definition(long revision) {
        return definition("recovery_probe", revision);
    }

    private static MapDefinition definition(String id, long revision) {
        var position = new PositionRegion(8.5, 80, 8.5, 0, 0, 1);
        var draft = MapDraft.from(new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, "Recovery probe",
            id, new CircularPlayArea(8.5, 8.5, 4), position,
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
