package net.methanium.veiled.map.persistence;

import static net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.MinecraftTestBootstrap;
import net.methanium.veiled.hosting.catalogue.archive.PackageArchive;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.json.VersionedCatalogueJson;
import net.methanium.veiled.infrastructure.acoustic.compilation.MapCompilationResult;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticBounds;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticPageKey;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyPage;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticClassifierTest;
import net.methanium.veiled.infrastructure.acoustic.geometry.PagedAcousticFile;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticValidationReceipt;
import net.methanium.veiled.infrastructure.navigation.compilation.CapturedMapGeometry;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.methanium.veiled.infrastructure.navigation.storage.PinnedNavigationIdentity;
import net.methanium.veiled.infrastructure.persistence.h2.H2SourceDatabase;
import net.methanium.veiled.infrastructure.world.PublishedMatchSource;
import net.methanium.veiled.infrastructure.world.ResolvedMatchSource;
import net.methanium.veiled.infrastructure.world.api.PublicationWorlds;
import net.methanium.veiled.infrastructure.world.compilation.RuntimePreparationPublication;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.PublishedWorldSnapshot;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.map.fixtures.MapFixtures;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.packageio.InstalledPackageRegistry;
import net.methanium.veiled.map.packageio.MapPackageExporter;
import net.methanium.veiled.map.packageio.MapPackageValidator;
import net.methanium.veiled.map.packageio.PackageExportConfiguration;
import net.methanium.veiled.map.publication.OpticalPublication;
import net.methanium.veiled.map.publication.PublicationFaultInjector;
import net.methanium.veiled.map.publication.PublicationOutcome;
import net.methanium.veiled.map.publication.PublicationProducts;
import net.methanium.veiled.map.publication.PublicationProgress;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import net.methanium.veiled.map.publication.PublicationRepository.*;
import net.methanium.veiled.map.publication.PublicationRequirements;
import net.methanium.veiled.map.publication.PublishedMapFiles;
import net.methanium.veiled.map.publication.PublishedOpticalEvidence;
import net.methanium.veiled.map.validation.MapOpticalPaletteValidator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class MapDefinitionProductBindingsTest extends MinecraftTestBootstrap {
    @TempDir Path directory;

    @Test
    void metadataOnlyReuseWritesTheTargetReceiptsIntoThePublishedDefinition() throws Exception {
        verifyMetadataReuse(false);
    }

    @Test
    void metadataOnlyReuseKeepsOpticalEvidenceBoundToTheSameWorld() throws Exception {
        verifyMetadataReuse(true);
    }

    private void verifyMetadataReuse(boolean withOptical) throws Exception {
        var map = MapFixtures.map("reuse", 7);
        var draft = net.methanium.veiled.map.authoring.MapDraft.from(map);
        draft.setDisplayName("Renamed");
        var renamed = draft.build(8).withArtifactRevision(7);
        var worldSnapshot = PublicationReceiptBinding.digest("world");
        var collector = new MapOpticalPaletteValidator(map.playArea(), map.verticalBounds().minY(), map.verticalBounds().maxY());
        collector.beginSection(0, 64, 0);
        var emitter = new BlockPos(1, 0, 1);
        for (var pos : BlockPos.betweenClosed(0, 0, 0, 15, 15, 15)) {
            var block = pos.equals(emitter) ? Blocks.GLOWSTONE : Blocks.AIR;
            collector.accept(pos.getX(), pos.getY(), pos.getZ(), block.defaultBlockState());
        }
        collector.finishSection(ByteBuffer.wrap(new byte[] {1}));
        var optical = withOptical ? collector.report().staticEvidence() : null;
        try (var db = H2SourceDatabase.create(Files.createDirectory(directory.resolve("database")), 3)) {
            var source = db.repository().createMap(UUID.randomUUID());
            var repository = db.publications();
            try (var pinned = db.repository().pin(source)) {
                var navigation = PinnedNavigationIdentity.capture(
                    pinned, map, () -> {});
                var previous = ImmutableMapPublication.begin(repository, source, map, UUID.randomUUID(), UUID.randomUUID(),
                    worldSnapshot, PublishedWorldSnapshot.compatibility(map.worldTemplateId(), 7, worldSnapshot), navigation);
                var intent = previous.intent();
                for (var entry : intent.required().entrySet()) {
                    if (entry.getKey() == MAP_DEFINITION) continue;
                    repository.install(intent, entry.getKey(), path -> Files.writeString(path, entry.getKey().name()), path -> {
                        var digest = new Digest(PackageHashes.sha256(path));
                        String mediaKind = entry.getKey() == RUNTIME_PREP ? "application/vnd.veiled.runtime-preparation" : "application/test";
                        return new ValidatedArtifact(new Blob(digest, Files.size(path), mediaKind), entry.getValue(), digest);
                    });
                }
                MapDefinitionPublication.installOptical(repository, intent, map, null, Map.of(), optical);
                assertEquals(State.COMMITTED, assertInstanceOf(Confirmed.class, previous.commit()).outcome().state());

                var plan = PublicationPlanner.plan(repository, source, renamed, navigation).orElseThrow();
                assertNull(plan.sealedWorldIdentity());
                var next = ImmutableMapPublication.beginReuse(repository, plan, UUID.randomUUID(), UUID.randomUUID());
                next.installReused();
                next.installDefinition(null, new PreparationTrace(next.intent().id()), 0);
                assertEquals(State.COMMITTED, assertInstanceOf(Confirmed.class, next.commit()).outcome().state());
                try (var lease = repository.leasePublication(next.intent().id());
                        var opened = MapDefinitionPublication.open(lease, map.id())) {
                    assertEquals(renamed, opened.definition());
                    var manifest = lease.checked().manifest();
                    int format = withOptical ? MapDefinitionEnvelope.OPTICAL_FORMAT : MapDefinitionEnvelope.BOUND_FORMAT;
                    assertEquals(format, manifest.artifacts().get(MAP_DEFINITION).compatibility().formatVersion());
                    assertEquals(withOptical ? PublishedOpticalEvidence.Status.AVAILABLE : PublishedOpticalEvidence.Status.UNPUBLISHED,
                        opened.optical().status());
                    assertEquals(optical, opened.optical().capture());
                    assertEquals(manifest.artifacts().get(ACOUSTIC), opened.products().require(ACOUSTIC).receipt());
                    assertEquals(7, opened.products().require(ACOUSTIC).encodedRevision());
                }
            }
        }
    }

    @Test
    void nativeSourceMaterializesTheBoundRevisionsAndLegacyExportRejectsThem() throws Exception {
        var map = MapFixtures.map("mixed", 7);
        String template = map.worldTemplateId();
        long worldRevision = 3;
        long acousticRevision = 5;
        var cancellation = new IoCancellation();
        var worldSnapshot = PublicationReceiptBinding.digest("world");
        var templates = new WorldTemplateStore(directory.resolve("templates"));
        var world = stageWorld(templates, template, worldRevision, cancellation);
        var operation = UUID.randomUUID();
        var mapId = UUID.randomUUID();
        var acousticBinding = new AcousticValidationReceipt.Binding(operation, template, 0, acousticRevision,
            PublicationReceiptBinding.digest("acoustics").hex(), false, true);
        var acoustics = new AcousticArtifactStore(directory.resolve("acoustics"));
        var descriptor = new PagedAcousticFile.Descriptor(template, acousticRevision,
            new AcousticBounds(0, 16, 0, 16, 0, 16), 0, 0, false, true);
        var acoustic = acoustics.stagePaged(acousticBinding, descriptor, java.util.Collections.emptyIterator(), cancellation);
        var definitionContract = MapDefinitionPublication.compatibility(map, MapDefinitionEnvelope.BOUND_FORMAT);
        try (var db = H2SourceDatabase.create(Files.createDirectory(directory.resolve("database")), 2)) {
            var source = db.repository().createMap(mapId);
            var repository = db.publications();
            var intent = new Intent(operation, UUID.randomUUID(), source, worldSnapshot, Optional.empty(), Policy.CURRENT_DRAFT,
                Map.of(MAP_DEFINITION, definitionContract,
                    MATCH_TEMPLATE, PublishedWorldSnapshot.compatibility(template, worldRevision, worldSnapshot),
                    ACOUSTIC, AcousticArtifactStore.publicationCompatibility(PagedAcousticFile.FORMAT_VERSION, acousticBinding)));
            repository.begin(intent);
            var worldValidator = PublishedWorldSnapshot.validator(template, worldRevision, worldSnapshot, cancellation);
            repository.install(intent, MATCH_TEMPLATE, world, worldValidator);
            acoustics.installPublication(repository, intent, acoustic, acousticBinding, cancellation);
            var worldReceipt = PublicationReceiptBinding.receipt(intent, MATCH_TEMPLATE, worldValidator.verify(world));
            var acousticBlob = new Blob(new Digest(PackageHashes.sha256(acoustic)), Files.size(acoustic), "application/vnd.veiled.acoustic");
            var acousticReceipt = PublicationReceiptBinding.receipt(intent, ACOUSTIC,
                new ValidatedArtifact(acousticBlob, intent.compatibility(ACOUSTIC), PublicationReceiptBinding.digest("false", "true")));
            var bindings = bindings(worldRevision, acousticRevision, template, worldReceipt, acousticReceipt);
            repository.install(intent, MAP_DEFINITION, file -> writeEnvelope(file, map, bindings), file -> {
                var digest = new Digest(PackageHashes.sha256(file));
                return new ValidatedArtifact(new Blob(digest, Files.size(file), "application/vnd.veiled.map-definition"),
                    definitionContract, digest);
            });
            assertEquals(State.COMMITTED, assertInstanceOf(Confirmed.class, repository.publish(intent)).outcome().state());

            var manifest = repository.committedManifest(operation).orElseThrow();
            assertEquals(template, MapDefinitionPublication.readTemplateReference(repository, manifest, map.id()));
            try (var lease = repository.leasePublication(operation);
                    var checked = MapDefinitionPublication.open(lease, map.id())) {
                assertEquals(acousticRevision, checked.products().require(ACOUSTIC).encodedRevision());
                assertEquals(PublishedOpticalEvidence.UNPUBLISHED, checked.optical());
            }
            var damaged = bindings.clone();
            damaged[Integer.BYTES + Short.BYTES + MATCH_TEMPLATE.name().length()] ^= 1;
            assertThrows(IOException.class, () -> PublicationProducts.resolve(manifest, map, damaged));

            var selected = new PublishedMatchSource(map, mapId, operation, repository);
            try (var resolved = selected.materialize(directory.resolve("native"), cancellation,
                    ignored -> fail("Unexpected materialization cleanup"));
                    var topology = resolved.acoustics().load(template, acousticRevision, cancellation)) {
                assertEquals(7, resolved.definition().artifactRevision());
                assertEquals(worldRevision, resolved.products().require(MATCH_TEMPLATE).encodedRevision());
                assertTrue(resolved.hasMatchTemplate());
                assertTrue(topology.requiresMatchTemplate());
                assertFalse(Files.exists(resolved.acoustics().path(template, map.artifactRevision())));
            }

            try (var scratch = PackageScratch.track(directory)) {
                var rejected = directory.resolve("legacy");
                assertThrows(IOException.class, () -> PublishedMapFiles.materializeMatch(repository, manifest, map.id(),
                    rejected.resolve("map.json"), rejected.resolve("worlds"), scratch, cancellation));
                assertFalse(Files.exists(rejected.resolve("worlds")));
            }
        }
    }

    @Test
    void rebuildsNavigationAndReusesCompatibleRuntimePreparation() throws Exception {
        publishWithRuntimePreparation(false, false);
    }

    @Test
    void rebuildsNavigationAndOutdatedRuntimePreparation() throws Exception {
        publishWithRuntimePreparation(true, false);
    }

    @Test
    void cancellationBeforeCommitRetainsThePreviousRuntimePreparation() throws Exception {
        publishWithRuntimePreparation(true, true);
    }

    private void publishWithRuntimePreparation(boolean staleRuntimeContract, boolean cancelBeforeCommit) throws Exception {
        AcousticClassifierTest.loadActualClassificationTags();
        var map = MapFixtures.portableArena("mixed", "Mixed", 4);
        var candidate = net.methanium.veiled.map.authoring.MapDraft.from(map).build(5).withArtifactRevision(4);
        var cancellation = new IoCancellation();
        var snapshot = PublicationReceiptBinding.digest("world");
        var templates = new WorldTemplateStore(directory.resolve("templates"));
        var world = stageWorld(templates, map.worldTemplateId(), map.artifactRevision(), cancellation);
        var retainedIdentity = sealedIdentity(templates, map, map.artifactRevision(), cancellation);
        stageWorld(templates, map.worldTemplateId(), candidate.revision(), cancellation);
        var equalIdentity = sealedIdentity(templates, map, candidate.revision(), cancellation);
        stageWorld(templates, map.worldTemplateId(), candidate.revision() + 1, "changed terrain", cancellation);
        var differentIdentity = sealedIdentity(templates, map, candidate.revision() + 1, cancellation);
        var acoustics = new AcousticArtifactStore(directory.resolve("acoustics"));
        var floor = MapFixtures.portableArenaFloor();
        var sections = Map.of(SectionPos.asLong(0, 0, 0), floor);
        var collector = new MapOpticalPaletteValidator(map.playArea(), map.verticalBounds().minY(), map.verticalBounds().maxY());
        collector.beginSection(0, 0, 0);
        floor.forEachState(collector::accept);
        collector.finishSection(ByteBuffer.wrap(new byte[] {1}));
        var optical = collector.report().staticEvidence();
        assertNotNull(optical);
        var db = directory.resolve("database");
        var config = new PackageExportConfiguration(directory.resolve("export"), "build", "registry", false);
        var panoramas = new PanoramaStore(directory.resolve("panoramas"));
        Path exported;
        try (var database = H2SourceDatabase.create(Files.createDirectory(db), 2);
                var captured = MapFixtures.portableArenaAcoustics(map)) {
            var topology = captured.requiringNavigation().requiringMatchTemplate();
            var repo = database.publications();
            var paths = database.repository();
            var empty = paths.createMap(UUID.randomUUID());
            var changes = new java.util.ArrayList<PathSourceRepository.Change>();
            LegacySourceReader.destinations(map).forEach(destination -> changes.add(new PathSourceRepository.Put(destination)));
            changes.add(new PathSourceRepository.Put(new PathSourceRepository.Point(new PathPoint(new UUID(0, 1), 7.5, 5, 8.5))));
            var original = assertInstanceOf(PathSourceRepository.Confirmed.class,
                paths.edit(new PathSourceRepository.Edit(empty, UUID.randomUUID(), UUID.randomUUID(), changes), changes.size()))
                .outcome().committed().orElseThrow();

            try (var view = paths.pin(original)) {
                var old = ImmutableMapPublication.begin(repo, original, map, UUID.randomUUID(), UUID.randomUUID(), snapshot,
                    PublishedWorldSnapshot.sealedCompatibility(map.worldTemplateId(), map.artifactRevision(), snapshot),
                    PinnedNavigationIdentity.capture(view, map, cancellation::check));
                var previous = old.intent();
                if (staleRuntimeContract) {
                    old.cancel();
                    var required = new java.util.EnumMap<>(previous.required());
                    var runtime = previous.compatibility(RUNTIME_PREP);
                    required.put(RUNTIME_PREP, new Compatibility(runtime.formatVersion(), runtime.compilerIdentity(),
                        PublicationReceiptBinding.digest("older runtime input"), runtime.validatorIdentity()));
                    previous = new Intent(UUID.randomUUID(), previous.actor(), original, snapshot, previous.expectedHead(),
                        previous.policy(), required, previous.optional());
                    assertEquals(State.PENDING, repo.begin(previous).state());
                }
                var binding = MapSaveTransaction.acousticBinding(map, previous.id(), original.ordinal(),
                    new PublicationRequirements(true, true, true));
                var input = new NavigationCompileSource(original, () -> paths.pin(original), false, true);
                repo.install(previous, MATCH_TEMPLATE, world,
                    PublishedWorldSnapshot.sealedValidator(map.worldTemplateId(), map.artifactRevision(), snapshot, retainedIdentity, cancellation));
                Path acoustic = stageAcousticRoom(acoustics, map, binding, cancellation);
                acoustics.installPublication(repo, previous, acoustic, binding, cancellation);
                try (var paged = new AcousticTopology(PagedAcousticFile.open(acoustic, map.worldTemplateId(),
                        map.artifactRevision(), cancellation::check), acoustic)) {
                    if (staleRuntimeContract) {
                        var contract = previous.compatibility(RUNTIME_PREP);
                        repo.install(previous, RUNTIME_PREP, path -> Files.writeString(path, "older runtime plan"), path -> {
                            var digest = new Digest(PackageHashes.sha256(path));
                            return new ValidatedArtifact(new Blob(digest, Files.size(path), "application/vnd.veiled.runtime-preparation"),
                                contract, digest);
                        });
                    } else {
                        RuntimePreparationPublication.install(repo, previous, map, paged);
                    }
                } finally {
                    acoustics.discardStaging(binding);
                }
                try (var navigation = acoustics.navigationArtifacts().prepare(new CapturedMapGeometry(map, sections), input, cancellation::check)) {
                    navigation.installPublication(repo, previous, map.artifactRevision());
                }
                OpticalPublication.install(repo, previous, map, repo.installedArtifacts(previous).get(MATCH_TEMPLATE), optical);
                MapDefinitionPublication.install(repo, previous, map);
                assertEquals(State.COMMITTED, assertInstanceOf(Confirmed.class, repo.publish(previous)).outcome().state());
            }

            var edit = new PathSourceRepository.Put(new PathSourceRepository.Point(new PathPoint(new UUID(0, 2), 8.5, 5, 8.5)));
            var changed = assertInstanceOf(PathSourceRepository.Confirmed.class,
                paths.edit(new PathSourceRepository.Edit(original, UUID.randomUUID(), UUID.randomUUID(), List.of(edit)), 1))
                .outcome().committed().orElseThrow();
            var old = repo.head(original.mapId()).orElseThrow().manifest();
            try (var view = paths.pin(changed)) {
                var identity = PinnedNavigationIdentity.capture(view, candidate, cancellation::check);
                var plan = PublicationPlanner.plan(repo, changed, candidate, identity).orElseThrow();
                assertEquals(staleRuntimeContract ? java.util.Set.of(MATCH_TEMPLATE, ACOUSTIC, OPTICAL)
                    : java.util.Set.of(MATCH_TEMPLATE, ACOUSTIC, RUNTIME_PREP, OPTICAL), plan.reused());
                assertTrue(plan.rebuildsNavigation());
                assertTrue(plan.matchesSealedWorld(equalIdentity));
                assertFalse(plan.matchesSealedWorld(differentIdentity));
                var target = ImmutableMapPublication.beginReuse(repo, plan, UUID.randomUUID(), UUID.randomUUID());
                var input = new NavigationCompileSource(changed, () -> paths.pin(changed), false, true);
                var geometry = new CapturedMapGeometry(target.compilationDefinition(), sections);
                var worlds = (PublicationWorlds) Proxy.newProxyInstance(PublicationWorlds.class.getClassLoader(),
                    new Class<?>[]{PublicationWorlds.class}, (proxy, method, arguments) -> {
                        if (method.getName().equals("submitArtifact")) return MapFixtures.submitArtifact(arguments);
                        throw new AssertionError(method.getName());
                    });
                try (var storage = new MapStorageCoordinator();
                        var navigation = acoustics.navigationArtifacts().prepare(geometry, input, cancellation::check)) {
                    var committer = new MapRevisionCommitter(worlds, acoustics, new MapSaveTransactionStore(directory.resolve("transactions")),
                        storage, Runnable::run, (reservation, definition) -> fail("Reconciliation called"), PublicationFaultInjector.NONE);
                    var owner = new MapRevisionCommitter.MetadataCommit(() -> {
                        if (cancelBeforeCommit) {
                            var installed = assertDoesNotThrow(() -> repo.installedArtifacts(target.intent()));
                            assertEquals(target.intent().compatibility(RUNTIME_PREP), installed.get(RUNTIME_PREP).compatibility());
                            throw new CancellationException("Publication cancelled before expected-head commit");
                        }
                    }, () -> fail("Legacy persistence called"), receipt -> {
                        assertFalse(cancelBeforeCommit);
                        assertEquals(candidate, receipt.definition());
                    });
                    var products = new MapCompilationResult(topology, navigation);
                    var outcome = committer.commitImmutableAsync(null, target, products, owner, PublicationProgress.NONE,
                        new PreparationTrace(target.intent().id())).get(30, TimeUnit.SECONDS);
                    if (cancelBeforeCommit) {
                        var failure = assertInstanceOf(PublicationOutcome.NotCommitted.class, outcome).failure();
                        assertInstanceOf(CancellationException.class, net.methanium.veiled.server.diagnostic.FailureCauses.unwrap(failure));
                        assertEquals(State.CANCELLED, repo.outcome(target.intent()).orElseThrow().state());
                        assertEquals(old, repo.head(original.mapId()).orElseThrow().manifest());
                        return;
                    }
                    assertInstanceOf(PublicationOutcome.Committed.class, outcome);
                }

                var mixed = repo.committedManifest(target.intent().id()).orElseThrow();
                for (var kind : plan.reused()) {
                    assertEquals(old.artifacts().get(kind).blob(), mixed.artifacts().get(kind).blob());
                    assertNotEquals(old.artifacts().get(kind).bindingDigest(), mixed.artifacts().get(kind).bindingDigest());
                }
                assertNotEquals(old.artifacts().get(NAVIGATION).blob(), mixed.artifacts().get(NAVIGATION).blob());
                try (var lease = repo.leasePublication(target.intent().id());
                        var definition = MapDefinitionPublication.open(lease, map.id())) {
                    assertEquals(4, definition.products().require(OPTICAL).encodedRevision());
                    assertEquals(optical, definition.optical().capture());
                }
                if (staleRuntimeContract) {
                    assertNotEquals(old.artifacts().get(RUNTIME_PREP).blob(), mixed.artifacts().get(RUNTIME_PREP).blob());
                    assertEquals(target.intent().compatibility(RUNTIME_PREP), mixed.artifacts().get(RUNTIME_PREP).compatibility());
                }
            }
            exported = MapPackageExporter.export(map.id(), original.mapId(), repo, paths::pin, panoramas, config, "test-game", () -> false);
        }

        var release = VersionedCatalogueJson.decodeRelease(StrictJson.read(exported.resolve("release.json"), 128 * 1024));
        var unpacked = Files.createDirectory(directory.resolve("unpacked"));
        var manifest = PackageArchive.extract(exported.resolve(PackageArchive.filename(release)), unpacked, release,
            PackageLimits.DEFAULT, () -> false);
        assertEquals(4, manifest.artifactRevision());
        assertEquals(5, manifest.encodedNavigationRevision());
        var legacyHost = release.compatibility().withProductRevisionFormat(null);
        assertEquals("Incompatible host profile",
            assertThrows(IOException.class, () -> MapPackageValidator.validate(unpacked, release, legacyHost)).getMessage());
        var packages = new InstalledPackageRegistry(directory.resolve("installed"));
        packages.commit(unpacked, release, release.compatibility());
        try (var resolved = new ResolvedMatchSource(packages.acquire(release.selection(), release.compatibility()));
                var navigation = resolved.acoustics().navigationArtifacts().loadPublishedSource(map.worldTemplateId(),
                    resolved.encodedRevision(NAVIGATION), resolved.navigation(), cancellation::check, null);
                var topology = resolved.acoustics().load(map.worldTemplateId(), resolved.encodedRevision(ACOUSTIC), cancellation)) {
            assertEquals(candidate, resolved.definition());
            assertEquals(5, resolved.encodedRevision(NAVIGATION));
            assertTrue(resolved.hasMatchTemplate());
            assertNotNull(navigation.pagedFile());
            assertNotNull(resolved.runtimePreparation(topology, cancellation));
            assertNull(resolved.opticalHints());
        }
    }

    private static Path stageAcousticRoom(AcousticArtifactStore acoustics, MapDefinition map,
            AcousticValidationReceipt.Binding binding, IoCancellation cancellation) throws IOException {
        var house = map.playerSlots().getFirst().house();
        var position = BlockPos.containing(house.x(), house.y(), house.z());
        var cells = new AcousticCellType[AcousticPageKey.CELL_COUNT];
        var rooms = new long[AcousticPageKey.CELL_COUNT];
        Arrays.fill(cells, AcousticCellType.SOLID);
        Arrays.fill(rooms, AcousticTopologyPage.NO_ROOM);
        int cell = AcousticPageKey.localCell(position);
        cells[cell] = AcousticCellType.AIR;
        rooms[cell] = cell;
        var page = new AcousticTopologyPage(AcousticPageKey.containing(position), cells, rooms, List.of());
        var descriptor = new PagedAcousticFile.Descriptor(binding.templateId(), binding.artifactRevision(),
            new AcousticBounds(0, 15, 0, 15, 0, 15), 1, 1, true, true);
        return acoustics.stagePaged(binding, descriptor, List.of(page).iterator(), cancellation);
    }

    private static Digest sealedIdentity(WorldTemplateStore templates, MapDefinition map, long revision,
            IoCancellation cancellation) throws IOException {
        return PublishedWorldSnapshot.sealedEditorIdentity(templates.revisionPath(map.worldTemplateId(), revision),
            map.worldTemplateId(), revision, cancellation);
    }

    private Path stageWorld(WorldTemplateStore templates, String template, long revision, IoCancellation cancellation) throws IOException {
        return stageWorld(templates, template, revision, "terrain", cancellation);
    }

    private Path stageWorld(WorldTemplateStore templates, String template, long revision, String terrain, IoCancellation cancellation)
            throws IOException {
        var source = Files.createDirectories(directory.resolve("dimension/region")).getParent();
        Files.writeString(source.resolve("region/r.0.0.mca"), terrain);
        templates.publish(template, revision, source, "minecraft:overworld");
        templates.matchVariants().publish(template, revision, source, "minecraft:overworld");
        var archive = Files.createTempFile(directory, "world-", ".bin");
        PublishedWorldSnapshot.capture(archive, templates.revisionPath(template, revision),
            templates.matchVariants().revisionPath(template, revision), template, revision, cancellation);
        return archive;
    }

    private static byte[] bindings(long worldRevision, long acousticRevision, String template, Receipt world, Receipt acoustic)
            throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(bytes)) {
            output.writeInt(2);
            writeBinding(output, MATCH_TEMPLATE, world, template, worldRevision);
            writeBinding(output, ACOUSTIC, acoustic, template, acousticRevision);
        }
        return bytes.toByteArray();
    }

    private static void writeBinding(DataOutputStream output, ArtifactKind kind, Receipt receipt, String template, long revision)
            throws IOException {
        output.writeUTF(kind.name());
        output.write(HexFormat.of().parseHex(receipt.bindingDigest().hex()));
        output.writeUTF(template);
        output.writeLong(revision);
    }

    private static void writeEnvelope(Path file, MapDefinition map, byte[] bindings) throws IOException {
        byte[] json = MapJson.create().toJson(map).getBytes(StandardCharsets.UTF_8);
        try (var output = new DataOutputStream(Files.newOutputStream(file))) {
            output.writeInt(0x564D4446);
            output.writeInt(MapDefinitionEnvelope.BOUND_FORMAT);
            output.writeInt(json.length);
            output.write(json);
            output.writeInt(bindings.length);
            output.write(bindings);
        }
    }
}
