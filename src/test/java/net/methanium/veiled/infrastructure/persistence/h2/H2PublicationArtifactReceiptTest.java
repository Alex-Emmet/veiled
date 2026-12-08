package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.infrastructure.persistence.h2.H2PublicationRepositoryTest.confirmed;
import static net.methanium.veiled.infrastructure.persistence.h2.H2PublicationRepositoryTest.id;
import static net.methanium.veiled.map.publication.PublicationRepository.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.compilation.MapCompilationResult;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticBounds;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.PagedAcousticFile;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticValidationReceipt;
import net.methanium.veiled.infrastructure.navigation.compilation.CapturedMapGeometry;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationReceipt;
import net.methanium.veiled.infrastructure.world.PublishedMatchSource;
import net.methanium.veiled.infrastructure.world.api.PublicationWorlds;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.PublishedWorldSnapshot;
import net.methanium.veiled.infrastructure.world.template.TemplateManifest;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.persistence.MapDefinitionPublication;
import net.methanium.veiled.map.persistence.ImmutableMapPublication;
import net.methanium.veiled.map.persistence.PublicationPlanner;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapRevisionCommitter;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.map.persistence.MapStorageCoordinator;
import net.methanium.veiled.map.fixtures.MapFixtures;
import net.methanium.veiled.map.publication.OpticalPublication;
import net.methanium.veiled.map.publication.PublicationFaultInjector;
import net.methanium.veiled.map.publication.PublicationOutcome;
import net.methanium.veiled.map.publication.PublicationProducts;
import net.methanium.veiled.map.publication.PublicationProgress;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import net.methanium.veiled.map.publication.PublishedOpticalEvidence;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class H2PublicationArtifactReceiptTest {
    @TempDir Path directory;

    @Test
    void sealsOpticalEvidenceAgainstTheWorldReceiptAndFallsBackIfTheBlobIsMissing() throws Exception {
        net.methanium.veiled.infrastructure.acoustic.geometry.AcousticClassifierTest.loadActualClassificationTags();
        var fixture = MapFixtures.portableOpticalArena();
        var map = fixture.map();
        var evidence = fixture.evidence();

        var snapshot = PublicationReceiptBinding.digest("world snapshot");
        var sealed = PublicationReceiptBinding.digest("sealed editor");
        var worldContract = PublishedWorldSnapshot.sealedCompatibility(map.worldTemplateId(), map.artifactRevision(), snapshot);
        var opticalContract = OpticalPublication.compatibility(map, snapshot);
        var root = Files.createDirectory(directory.resolve("db"));
        try (var db = H2SourceDatabase.create(root, 2)) {
            var source = db.repository().createMap(id(30));
            var repo = db.publications();
            var intent = new Intent(id(31), id(32), source, snapshot, Optional.empty(), Policy.CURRENT_DRAFT,
                Map.of(ArtifactKind.MATCH_TEMPLATE, worldContract), Map.of(ArtifactKind.OPTICAL, opticalContract));
            repo.begin(intent);
            repo.install(intent, ArtifactKind.MATCH_TEMPLATE, owned -> Files.writeString(owned, "sealed world bytes"),
                persisted -> new ValidatedArtifact(new Blob(new Digest(PackageHashes.sha256(persisted)), Files.size(persisted),
                    PublishedWorldSnapshot.MEDIA_KIND), worldContract, sealed));
            var worldReceipt = repo.installedArtifacts(intent).get(ArtifactKind.MATCH_TEMPLATE);
            OpticalPublication.install(repo, intent, map, worldReceipt, evidence);
            assertEquals(State.COMMITTED, confirmed(repo.publish(intent)).state());

            var manifest = repo.head(source.mapId()).orElseThrow().manifest();
            var opticalReceipt = manifest.artifacts().get(ArtifactKind.OPTICAL);
            var optical = new PublicationProducts.ProductRef(ArtifactKind.OPTICAL, opticalReceipt, map.worldTemplateId(), map.artifactRevision());
            var world = new PublicationProducts.ProductRef(ArtifactKind.MATCH_TEMPLATE, worldReceipt, map.worldTemplateId(), map.artifactRevision());
            var products = Map.of(ArtifactKind.OPTICAL, optical, ArtifactKind.MATCH_TEMPLATE, world);
            byte[] bindings = PublicationProducts.bind(manifest.artifacts(), products);
            PublicationProducts.resolve(manifest, map, bindings).requireIdentities(products);
            assertThrows(IOException.class, () -> PublicationProducts.resolve(manifest, map, null));
            try (var lease = repo.leasePublication(intent.id())) {
                assertEquals(evidence, OpticalPublication.read(optical, world, map, snapshot,
                    () -> lease.open(ArtifactKind.OPTICAL)).capture());
                assertEquals(PublishedOpticalEvidence.Status.INCOMPATIBLE,
                    OpticalPublication.read(optical, world, map, PublicationReceiptBinding.digest("different world"),
                        () -> lease.open(ArtifactKind.OPTICAL)).status());
                var otherSeal = new Receipt(worldReceipt.blob(), worldReceipt.compatibility(),
                    PublicationReceiptBinding.digest("different sealed editor"), worldReceipt.bindingDigest());
                var otherWorld = new PublicationProducts.ProductRef(ArtifactKind.MATCH_TEMPLATE, otherSeal,
                    map.worldTemplateId(), map.artifactRevision());
                assertEquals(PublishedOpticalEvidence.Status.INCOMPATIBLE,
                    OpticalPublication.read(optical, otherWorld, map, snapshot, () -> lease.open(ArtifactKind.OPTICAL)).status());
            }
            Files.delete(new PublicationFiles(root.resolve("publication-blobs")).path(opticalReceipt.blob().digest()));
            try (var lease = repo.leasePublication(intent.id())) {
                assertEquals(PublishedOpticalEvidence.Status.INCOMPATIBLE,
                    OpticalPublication.read(optical, world, map, snapshot, () -> lease.open(ArtifactKind.OPTICAL)).status());
            }
        }
    }

    @Test
    void publishesRealValidatedAcousticsAndNavigationFromOneIntent() throws Exception {
        net.methanium.veiled.infrastructure.acoustic.geometry.AcousticClassifierTest.loadActualClassificationTags();
        var geometry = geometry();
        var map = geometry.definition();
        var input = NavigationValidationInput.from(map);
        var binding = new AcousticValidationReceipt.Binding(id(10), map.worldTemplateId(), 0, map.artifactRevision(),
            PublicationReceiptBinding.digest("acoustic dependencies").hex(), true, false);
        var acoustics = new AcousticArtifactStore(directory.resolve("acoustics"));
        var navigation = new NavigationArtifactStore(directory.resolve("navigation"));
        var cancellation = new IoCancellation();
        var descriptor = new PagedAcousticFile.Descriptor(binding.templateId(), binding.artifactRevision(),
            new AcousticBounds(0, 16, 0, 12, 0, 16), 0, 0, true, false);
        Path stagedAcoustics = acoustics.stagePaged(binding, descriptor, Collections.emptyIterator(), cancellation);
        try (var db = H2SourceDatabase.create(Files.createDirectory(directory.resolve("db")), 2);
                var stagedNavigation = navigation.prepare(geometry, () -> {})) {
            var source = db.repository().createMap(id(1));
            var intent = new Intent(binding.publicationId(), id(2), source, PublicationReceiptBinding.digest("world"), Optional.empty(),
                Policy.CURRENT_DRAFT, Map.of(
                    ArtifactKind.ACOUSTIC, AcousticArtifactStore.publicationCompatibility(PagedAcousticFile.FORMAT_VERSION, binding),
                    ArtifactKind.MAP_DEFINITION, MapDefinitionPublication.compatibility(map),
                    ArtifactKind.NAVIGATION, NavigationValidationReceipt.publicationCompatibility(PagedNavigationFile.SHARDED_ROUTED_FORMAT,
                        NavigationGraph.STANDARD_PLAYER, input)));
            var repo = db.publications();
            repo.begin(intent);
            assertThrows(IOException.class, () -> acoustics.installPublication(repo, intent,
                Files.writeString(directory.resolve("wrong.bin"), "not acoustic"), binding, cancellation));
            acoustics.installPublication(repo, intent, stagedAcoustics, binding, cancellation);
            assertThrows(IllegalArgumentException.class,
                () -> stagedNavigation.installPublication(repo, intent, map.artifactRevision() + 1, input));
            stagedNavigation.installPublication(repo, intent, map.artifactRevision(), input);
            MapDefinitionPublication.install(repo, intent, map);
            assertEquals(State.COMMITTED, confirmed(repo.publish(intent)).state());

            var published = repo.head(source.mapId()).orElseThrow();
            assertTrue(published.unavailableReason().isEmpty());
            var acousticBlob = published.manifest().artifacts().get(ArtifactKind.ACOUSTIC).blob();
            assertEquals(net.methanium.veiled.hosting.catalogue.archive.PackageHashes.sha256(stagedAcoustics), acousticBlob.digest().hex());
            var navigationBlob = published.manifest().artifacts().get(ArtifactKind.NAVIGATION).blob();
            assertEquals(stagedNavigation.receipt().contentHash(), navigationBlob.digest().hex());
            var definitionBlob = published.manifest().artifacts().get(ArtifactKind.MAP_DEFINITION).blob();
            var decoded = directory.resolve("published-map.json");
            try (var stream = repo.open(definitionBlob)) {
                Files.copy(stream, decoded);
            }
            assertEquals(map, MapDefinitionPublication.decode(decoded, map.id()));
            try (var definition = MapDefinitionPublication.open(repo, published, map.id())) {
                assertEquals(map, definition.definition());
            }
        } finally {
            acoustics.discardStaging(binding);
        }
    }

    @Test
    void committerPreparesDefinitionWhileWorldIsPendingAndAdoptsOnlyTheH2Release() throws Exception {
        net.methanium.veiled.infrastructure.acoustic.geometry.AcousticClassifierTest.loadActualClassificationTags();
        var captured = geometry();
        var map = captured.definition();
        var world = PublicationReceiptBinding.digest("world");
        var cancellation = new IoCancellation();
        var acoustics = new AcousticArtifactStore(directory.resolve("acoustics"));
        var binding = new AcousticValidationReceipt.Binding(id(13), map.worldTemplateId(), map.revision(), map.artifactRevision(), "", true, true);
        var encoded = acoustics.stagePagedCompilation(binding, map, new AcousticBounds(0, 16, 0, 12, 0, 16),
            key -> captured.sections().get(SectionPos.asLong(key.x(), key.y(), key.z())), cancellation);
        var editorTree = template("editor", map);
        var matchTree = template("match", map);
        try (var db = H2SourceDatabase.create(Files.createDirectory(directory.resolve("db")), 3);
                var storage = new MapStorageCoordinator();
                var artifacts = new net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor("Publication-test-artifacts", 8);
                var paged = PagedAcousticFile.open(encoded, map.worldTemplateId(), map.artifactRevision(), cancellation::check);
                var navigation = new NavigationArtifactStore(directory.resolve("navigation")).prepare(captured, cancellation::check)) {
            var source = db.repository().createMap(id(1));
            var repo = db.publications();
            var previous = H2PublicationRepositoryTest.intent(12, source, null, Policy.CURRENT_DRAFT);
            H2PublicationRepositoryTest.prepare(repo, previous,
                Files.writeString(directory.resolve("previous.bin"), "previous payload"));
            assertEquals(State.COMMITTED, confirmed(repo.publish(previous)).state());
            var previousBlob = repo.head(source.mapId()).orElseThrow().manifest().artifacts().get(ArtifactKind.ACOUSTIC).blob();
            var files = new PublicationFiles(directory.resolve("db/publication-blobs"));
            var previousFile = files.path(previousBlob.digest());
            Files.writeString(previousFile, "damaged payload!");

            var definitionInstalled = new CompletableFuture<Void>();
            var tracked = (net.methanium.veiled.map.publication.PublicationRepository) java.lang.reflect.Proxy.newProxyInstance(
                net.methanium.veiled.map.publication.PublicationRepository.class.getClassLoader(),
                new Class<?>[]{net.methanium.veiled.map.publication.PublicationRepository.class}, (proxy, method, arguments) -> {
                    assertNotEquals("head", method.getName(), "Publication admission verified the previous payload");
                    Object value;
                    try { value = method.invoke(repo, arguments); }
                    catch (java.lang.reflect.InvocationTargetException failure) { throw failure.getCause(); }
                    if (method.getName().equals("install") && arguments[1] == ArtifactKind.MAP_DEFINITION)
                        definitionInstalled.complete(null);
                    return value;
                });
            var publication = ImmutableMapPublication.begin(tracked, source, map, binding.publicationId(), id(2), world,
                PublishedWorldSnapshot.compatibility(map.worldTemplateId(), map.artifactRevision(), world));
            assertEquals(Optional.of(previous.id()), publication.intent().expectedHead());
            var worldFinished = new CompletableFuture<Void>();
            var worlds = (PublicationWorlds) java.lang.reflect.Proxy.newProxyInstance(PublicationWorlds.class.getClassLoader(),
                new Class<?>[]{PublicationWorlds.class}, (proxy, method, arguments) -> {
                    if (method.getName().equals("submitArtifact")) {
                        var submitted = artifacts.submit((java.util.concurrent.Callable<?>) arguments[1]);
                        return submitted.workerFinished().thenCompose(ignored -> submitted.completion());
                    }
                    if (method.getName().equals("installPublishedWorldAsync")) {
                        assertEquals(Optional.of(previous.id()), repo.headId(source.mapId()));
                        assertSame(PublicationProgress.NONE, arguments[5]);
                        return worldFinished;
                    }
                    throw new AssertionError(method.getName());
                });
            var adopted = new AtomicReference<MapRepository.PersistedDefinition>();
            var committer = new MapRevisionCommitter(worlds, acoustics, new MapSaveTransactionStore(directory.resolve("transactions")),
                storage, Runnable::run, (reservation, id) -> CompletableFuture.completedFuture(false), PublicationFaultInjector.NONE);
            var owner = new MapRevisionCommitter.MetadataCommit(() -> {}, () -> {
                throw new AssertionError("Legacy metadata persistence was called");
            }, adopted::set);
            var products = new MapCompilationResult(new AcousticTopology(paged, encoded), navigation);
            var progress = new java.util.concurrent.CopyOnWriteArrayList<net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase>();
            var completion = committer.commitImmutableAsync(null, publication, products, owner, progress::add,
                new PreparationTrace(binding.publicationId()));
            definitionInstalled.get(30, TimeUnit.SECONDS);
            assertFalse(completion.isDone());
            assertNull(adopted.get());
            assertTrue(storage.busy());
            assertEquals(Optional.of(previous.id()), repo.headId(source.mapId()));
            assertEquals(List.of(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.PREPARING_TRANSACTION), progress);
            repo.install(publication.intent(), ArtifactKind.MATCH_TEMPLATE,
                owned -> PublishedWorldSnapshot.capture(owned, editorTree, matchTree, map.worldTemplateId(),
                    map.artifactRevision(), cancellation),
                PublishedWorldSnapshot.validator(map.worldTemplateId(), map.artifactRevision(), world, cancellation));
            worldFinished.complete(null);
            var result = completion.get(30, TimeUnit.SECONDS);
            assertInstanceOf(PublicationOutcome.Committed.class, result, result::toString);
            assertEquals(map, adopted.get().definition());
            assertEquals(List.of(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.PREPARING_TRANSACTION,
                net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.COMMITTING), progress);
            assertFalse(storage.busy());
            var head = repo.head(source.mapId()).orElseThrow();
            assertEquals(publication.intent(), head.manifest().intent());
            assertEquals(Set.of(ArtifactKind.ACOUSTIC, ArtifactKind.NAVIGATION, ArtifactKind.MATCH_TEMPLATE,
                ArtifactKind.MAP_DEFINITION, ArtifactKind.RUNTIME_PREP), head.manifest().artifacts().keySet());
            assertTrue(head.unavailableReason().isEmpty());

            var selected = new PublishedMatchSource(map, source.mapId(), binding.publicationId(), repo);
            assertTrue(selected.hasMatchArtifacts());
            var template = head.manifest().artifacts().get(ArtifactKind.MATCH_TEMPLATE).blob();
            Files.writeString(files.path(template.digest()), "damaged template");
            assertEquals(head.manifest(), repo.committedManifest(binding.publicationId()).orElseThrow());
            assertThrows(IOException.class, selected::hasMatchArtifacts);
        } finally {
            acoustics.discardStaging(binding);
        }
    }

    @Test
    void exactPlanRetainsCompiledRevisionsAndRebuildsDefinitionMetadata() throws Exception {
        var map = geometry().definition();
        var candidate = new MapDefinition(map.schemaVersion(), map.id(), "Renamed", map.worldTemplateId(), map.playArea(),
            map.verticalBounds(), map.daySpawn(), map.playerSlots(), map.executionPositions(), map.gameDefaults(), map.revision() + 1,
            map.meetingArea(), map.cartography(), map.artifactRevision(), map.kind(), map.spatial(), map.panorama(), map.paths(),
            map.boundaryCompilerVersion());
        try (var db = H2SourceDatabase.create(Files.createDirectory(directory.resolve("db")), 3)) {
            var source = db.repository().createMap(id(1));
            var repo = db.publications();
            try (var pinned = db.repository().pin(source)) {
                var navigation = net.methanium.veiled.infrastructure.navigation.storage.PinnedNavigationIdentity.capture(pinned, map, () -> {});
                var previous = ImmutableMapPublication.begin(repo, source, map, id(10), id(2), PublicationReceiptBinding.digest("world"),
                    PublishedWorldSnapshot.compatibility(map.worldTemplateId(), map.artifactRevision(), PublicationReceiptBinding.digest("world")), navigation);
                var products = EnumSet.copyOf(previous.intent().required().keySet());
                products.addAll(previous.intent().optional().keySet());
                products.remove(ArtifactKind.MAP_DEFINITION);
                for (var kind : products) {
                    repo.install(previous.intent(), kind, path -> Files.writeString(path, kind.name()), persisted -> {
                        var digest = new Digest(net.methanium.veiled.hosting.catalogue.archive.PackageHashes.sha256(persisted));
                        String mediaKind = kind == ArtifactKind.ACOUSTIC ? "application/vnd.veiled.acoustic" : "application/test";
                        return new ValidatedArtifact(new Blob(digest, Files.size(persisted), mediaKind),
                            previous.intent().compatibility(kind), digest);
                    });
                }
                MapDefinitionPublication.install(repo, previous.intent(), map);
                repo.publish(previous.intent());
                var plan = PublicationPlanner.plan(repo, source, candidate, navigation).orElseThrow();
                assertInstanceOf(PublicationPlanner.ProductDecision.Rebuild.class, plan.products().get(ArtifactKind.MAP_DEFINITION));
                assertInstanceOf(PublicationPlanner.ProductDecision.Reuse.class, plan.products().get(ArtifactKind.NAVIGATION));
                assertInstanceOf(PublicationPlanner.ProductDecision.Rebuild.class, plan.products().get(ArtifactKind.RUNTIME_PREP));
                assertFalse(plan.rebuildsNavigation());
                assertEquals(map.artifactRevision(), plan.definition().artifactRevision());
                assertEquals(previous.intent().worldSnapshot(), plan.worldSnapshot());
                assertTrue(PublicationPlanner.plan(repo, source, candidate.withArtifactRevision(candidate.revision()), navigation).isEmpty());
                var changed = new net.methanium.veiled.infrastructure.navigation.storage.PinnedNavigationIdentity(navigation.pathDigest(),
                    navigation.destinationDigest(), PublicationReceiptBinding.digest("changed boundary").hex(),
                    navigation.hasAuthoredIntent(), navigation.formatVersion());
                assertTrue(PublicationPlanner.plan(repo, source, candidate, changed).isEmpty());
            }
        }
    }

    private Path template(String directoryName, MapDefinition map) throws Exception {
        var root = Files.createDirectory(directory.resolve(directoryName));
        var region = Files.createDirectories(root.resolve("dimension/region"));
        Files.writeString(region.resolve("r.0.0.mca"), directoryName);
        Files.writeString(root.resolve("stem"), "minecraft:overworld");
        TemplateManifest.write(root, map.worldTemplateId(), map.artifactRevision(), "minecraft:overworld");
        return root;
    }

    private static CapturedMapGeometry geometry() {
        var palette = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
        var floor = Blocks.STONE.defaultBlockState();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) palette.set(x, 4, z, floor);
        }
        for (int x = 6; x <= 10; x++) {
            for (int z = 6; z <= 10; z++) {
                palette.set(x, 8, z, floor);
                if (x != 6 && x != 10 && z != 6 && z != 10) continue;
                for (int y = 5; y < 8; y++) palette.set(x, y, z, floor);
            }
        }
        var marker = new PositionRegion(8, 5, 8, 0, 0, 1);
        var area = new PositionRegion(8, 5, 8, 0, 0, 4);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "receipt", "Receipt", "receipt", new CircularPlayArea(8, 8, 6),
            new VerticalPlayBounds(0, 12), marker, List.of(new PlayerSlot(marker, marker)), List.of(marker), GameConfigs.standard(), 1,
            area, null, 1, MapKind.MATCH, SpatialMetadata.EMPTY, null, PathNetworkDefinition.EMPTY);
        return new CapturedMapGeometry(map, Map.of(SectionPos.asLong(0, 0, 0), new AcousticSectionSnapshot(palette)));
    }
}
