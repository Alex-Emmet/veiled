package net.methanium.veiled.map.packageio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.hosting.catalogue.archive.PackageArchive;
import net.methanium.veiled.hosting.catalogue.archive.CartographyPreviewPages;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.archive.PackageManifest;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.json.VersionedCatalogueJson;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticClassifierTest;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTestGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyCodec;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticValidationReceipt;
import net.methanium.veiled.infrastructure.navigation.compilation.CapturedMapGeometry;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.methanium.veiled.infrastructure.navigation.storage.PinnedNavigationIdentity;
import net.methanium.veiled.infrastructure.navigation.storage.PublishedNavigationInput;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationReceipt;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.infrastructure.persistence.h2.H2SourceDatabase;
import net.methanium.veiled.infrastructure.persistence.h2.H2PathSourceRepository;
import net.methanium.veiled.infrastructure.world.ResolvedMatchSource;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.PublishedWorldSnapshot;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.fixtures.MapFixtures;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.persistence.MapDefinitionPublication;
import net.methanium.veiled.map.persistence.PanoramaStore;
import net.methanium.veiled.map.persistence.PathSourceRepository;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind;
import net.methanium.veiled.map.publication.PublicationRepository.Confirmed;
import net.methanium.veiled.map.publication.PublicationRepository.Intent;
import net.methanium.veiled.map.publication.PublicationRepository.Policy;
import net.methanium.veiled.map.publication.PublicationRepository.State;
import net.methanium.veiled.map.validation.PathSourceValidation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PublishedMapPackageTest {
    private static final int LIVE_POINTS = 2_052;
    private static final UUID LAST_POINT = new UUID(0, LIVE_POINTS);
    private static final UUID DELETED_POINT = new UUID(0, LIVE_POINTS + 1);
    @TempDir Path root;

    @Test
    void restoresACommittedPublicationThroughThePackageRegistryAfterClosingH2() throws Exception {
        roundTrip(false);
    }

    @Test
    void reopensNativeNavigationAboveTheLegacyLimitAndRejectsChangedSourceAndArtifactBytes() throws Exception {
        roundTrip(true);
    }

    private void roundTrip(boolean pinned) throws Exception {
        AcousticClassifierTest.loadActualClassificationTags();
        var house = new PositionRegion(9.5, 5, 8.5, 0, 0, .25);
        var seat = new PositionRegion(8.5, 5, 8.5, 0, 0, .25);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "portable", "Portable", "terrain",
            new CircularPlayArea(8.5, 8.5, 5), new VerticalPlayBounds(0, 12),
            new PositionRegion(7.5, 5, 8.5, 0, 0, .25), List.of(new PlayerSlot(house, seat)),
            List.of(new PositionRegion(8.5, 5, 9.5, 0, 0, .25)), GameConfigs.standard(), 7,
            new PositionRegion(8.5, 5, 8.5, 0, 0, 2), null, 4)
            .withCartography(MapFixtures.largeCartography());
        String template = map.worldTemplateId();
        long revision = map.artifactRevision();
        var staging = root.resolve("staging");
        var templates = new WorldTemplateStore(staging.resolve("templates"));
        var matchTemplates = templates.matchVariants();
        var sourceDimension = Files.createDirectories(staging.resolve("dimension/region")).getParent();
        var region = sourceDimension.resolve("region/r.0.0.mca");
        Files.writeString(region, "editor terrain");
        templates.publish(template, revision, sourceDimension, "minecraft:overworld");
        Files.writeString(region, "prepared terrain");
        matchTemplates.publish(template, revision, sourceDimension, "minecraft:overworld");

        var acoustics = new AcousticArtifactStore(staging.resolve("acoustics"));
        var navInput = NavigationValidationInput.from(map);
        var acousticGrid = new AcousticGrid(8, 10, 4, 6, 7, 9);
        AcousticTestGrid.set(acousticGrid, BlockPos.containing(house.x(), house.y(), house.z()), AcousticCellType.AIR);
        var cancellation = new IoCancellation();
        var worldSnapshot = PublicationReceiptBinding.digest("sampled-world");
        var operation = UUID.randomUUID();
        var mapId = UUID.randomUUID();
        Path exported;
        Path generation = Files.createDirectory(root.resolve("generation"));
        var configuration = new PackageExportConfiguration(root.resolve("export"), "build", "registry", false);
        var panoramas = new PanoramaStore(root.resolve("panoramas"));
        PathSourceRepository.Revision publishedSource;
        NavigationValidationReceipt expectedNavigation;
        try (var database = H2SourceDatabase.create(generation, 2); var topology = AcousticTestGrid.topology(acousticGrid)) {
            var repository = database.publications();
            var paths = database.repository();
            var empty = paths.createMap(mapId);
            publishedSource = pinned ? populateSource(paths, empty, map) : empty;
            var input = pinned ? new NavigationCompileSource(publishedSource, () -> paths.pin(publishedSource), false) : null;
            PinnedNavigationIdentity identity = null;
            if (pinned) {
                try (var view = paths.pin(publishedSource)) {
                    identity = PinnedNavigationIdentity.capture(view, map, cancellation::check);
                }
            }
            var geometry = new CapturedMapGeometry(map, Map.of(SectionPos.asLong(0, 0, 0), floor()));
            var binding = new AcousticValidationReceipt.Binding(operation, template, publishedSource.ordinal(), revision,
                PublicationReceiptBinding.digest("acoustics").hex(), true, true);

            try (var navigation = acoustics.navigationArtifacts().prepare(geometry, input, cancellation::check)) {
                expectedNavigation = navigation.receipt();
                int format = navigation.metadata().formatVersion();
                String movement = navigation.metadata().movementProfile();
                var navigationCompatibility = pinned
                    ? NavigationValidationReceipt.publicationCompatibility(format, movement, identity)
                    : NavigationValidationReceipt.publicationCompatibility(format, movement, navInput);
                var intent = new Intent(operation, UUID.randomUUID(), publishedSource, worldSnapshot, Optional.empty(), Policy.CURRENT_DRAFT,
                    Map.of(ArtifactKind.MAP_DEFINITION, MapDefinitionPublication.compatibility(map),
                        ArtifactKind.ACOUSTIC, AcousticArtifactStore.publicationCompatibility(AcousticTopologyCodec.FORMAT_VERSION, binding),
                        ArtifactKind.NAVIGATION, navigationCompatibility,
                        ArtifactKind.MATCH_TEMPLATE, PublishedWorldSnapshot.compatibility(template, revision, worldSnapshot)));
                repository.begin(intent);
                MapDefinitionPublication.install(repository, intent, map);
                acoustics.installPublication(repository, intent, topology, binding, cancellation);
                navigation.installPublication(repository, intent, revision);
                var snapshot = Files.createTempFile(staging, "world-", ".bin");
                PublishedWorldSnapshot.capture(snapshot, templates.revisionPath(template, revision),
                    matchTemplates.revisionPath(template, revision), template, revision, cancellation);
                var validator = PublishedWorldSnapshot.validator(template, revision, worldSnapshot, cancellation);
                var malformed = Files.createTempFile(staging, "invalid-world-", ".bin");
                Files.copy(snapshot, malformed, StandardCopyOption.REPLACE_EXISTING);
                Files.write(malformed, new byte[]{1}, StandardOpenOption.APPEND);
                assertThrows(IOException.class, () -> repository.install(intent, ArtifactKind.MATCH_TEMPLATE, malformed, validator));
                assertThrows(IOException.class, () ->
                    MapPackageExporter.export(map.id(), mapId, repository, panoramas, configuration, "test-game", () -> false));
                repository.install(intent, ArtifactKind.MATCH_TEMPLATE, snapshot, validator);
                assertEquals(State.COMMITTED, ((Confirmed) repository.publish(intent)).outcome().state());
            }
            if (pinned) {
                var unpublished = new PathSourceRepository.Delete(PathSourceRepository.Kind.POINT, new UUID(0, LIVE_POINTS - 1));
                apply(paths, publishedSource, List.of(unpublished));
            }
        }
        FileTreeOps.deleteTree(staging);

        try (var database = H2SourceDatabase.open(generation, 2)) {
            exported = MapPackageExporter.export(map.id(), mapId, database.publications(), database.repository()::pin,
                panoramas, configuration, "test-game", () -> false);
        }
        FileTreeOps.deleteTree(generation);

        var release = VersionedCatalogueJson.decodeRelease(StrictJson.read(exported.resolve("release.json"), 128 * 1024));
        var unpacked = Files.createDirectory(root.resolve("unpacked"));
        var manifest = PackageArchive.extract(exported.resolve(PackageArchive.filename(release)), unpacked, release,
            PackageLimits.DEFAULT, () -> false);
        assertEquals(pinned, manifest.hasPinnedNavigation());
        assertEquals(pinned, manifest.preview().paged());
        if (pinned) {
            var preview = CartographyPreviewPages.read(unpacked.resolve(release.preview().path()));
            assertTrue(preview.archive().bytes() > CartographyLimits.DOCUMENT_BYTES);
            assertEquals(map.cartography().basePageId(), preview.initialPageId());
        } else {
            assertTrue(release.preview().bytes() > CartographyLimits.DOCUMENT_BYTES);
        }
        var installed = root.resolve("installed");
        var packages = new InstalledPackageRegistry(installed);
        var expectedCompatibility = release.compatibility().withNavigationFormat(PagedNavigationFile.FORMAT_VERSION);
        packages.commit(unpacked, release, expectedCompatibility);
        try (var runtime = new ResolvedMatchSource(packages.acquire(release.selection(), expectedCompatibility))) {
            assertEquals(map, runtime.definition());
            var editor = runtime.templates().require(template, revision);
            assertEquals("editor terrain", Files.readString(editor.dimension().resolve("region/r.0.0.mca")));
            var match = runtime.templates().matchVariants().require(template, revision);
            assertEquals("prepared terrain", Files.readString(match.dimension().resolve("region/r.0.0.mca")));

            if (pinned) {
                assertNotNull(runtime.navigation());
                verifyNativeRuntime(runtime, expectedNavigation, publishedSource,
                    installed.resolve(release.selection().archiveSha256()), cancellation);
            } else {
                assertNull(runtime.navigation());
            }
        }
        if (pinned) {
            assertThrows(IOException.class, () -> packages.acquire(release.selection(), expectedCompatibility));
            rejectRepackedReceipt(exported, release, manifest, packages);
        }
    }

    private static PathSourceRepository.Revision populateSource(H2PathSourceRepository paths, PathSourceRepository.Revision revision,
            MapDefinition map) {
        for (int first = 1; first <= LIVE_POINTS + 1; first += 128) {
            var changes = new ArrayList<PathSourceRepository.Change>();
            for (int i = first; i < Math.min(first + 128, LIVE_POINTS + 2); i++) {
                var point = new PathPoint(new UUID(0, i), i == 1 ? 7.5 : 9.5, 5, 8.5);
                changes.add(new PathSourceRepository.Put(new PathSourceRepository.Point(point)));
            }
            revision = apply(paths, revision, changes);
        }
        var changes = new ArrayList<PathSourceRepository.Change>();
        var link = new PathLink(new UUID(1, 1), new UUID(0, 1), LAST_POINT, PathLink.Direction.FORWARD);
        changes.add(new PathSourceRepository.Put(new PathSourceRepository.Link(link)));
        for (var destination : LegacySourceReader.destinations(map)) changes.add(new PathSourceRepository.Put(destination));
        changes.add(new PathSourceRepository.Delete(PathSourceRepository.Kind.POINT, DELETED_POINT));
        return apply(paths, revision, changes);
    }

    private static PathSourceRepository.Revision apply(H2PathSourceRepository paths, PathSourceRepository.Revision revision,
            List<PathSourceRepository.Change> changes) {
        var edit = new PathSourceRepository.Edit(revision, UUID.randomUUID(), new UUID(2, 1), changes);
        return ((PathSourceRepository.Confirmed) paths.edit(edit, 128)).outcome().committed().orElseThrow();
    }

    private static void verifyNativeRuntime(ResolvedMatchSource runtime, NavigationValidationReceipt expected,
            PathSourceRepository.Revision revision, Path installed, IoCancellation cancellation) throws Exception {
        var store = runtime.acoustics().navigationArtifacts();
        var map = runtime.definition();
        String template = map.worldTemplateId();
        long artifactRevision = map.artifactRevision();
        PublishedNavigationInput navigation = runtime.navigation();
        navigation.source().read(cancellation::check, source -> {
            assertEquals(revision, source.revision());
            assertEquals(LIVE_POINTS, PathSourceValidation.validate(source, PathSourcePackage.PAGE, cancellation::check).points());
            assertTrue(source.point(LAST_POINT).isPresent());
            assertTrue(source.point(new UUID(0, LIVE_POINTS - 1)).isPresent());
            assertEquals(new PathSourceRepository.Tombstone(PathSourceRepository.Kind.POINT, DELETED_POINT),
                source.tombstones(-1, PathSourcePackage.PAGE).values().getFirst());
        });
        try (var opened = store.loadPublishedSource(template, artifactRevision, navigation, cancellation::check, runtime.retain())) {
            assertEquals(expected, opened.validationReceipt());
            assertTrue(opened.pagedFile().road(new RoadAssetKey.Point(LAST_POINT), cancellation::check) instanceof RoadIndex.Point);
        }
        var artifact = store.path(template, artifactRevision);
        long bytes = Files.size(artifact);
        Files.write(artifact, new byte[]{1}, StandardOpenOption.APPEND);
        assertEquals("Published navigation bytes differ from their receipt", assertThrows(IOException.class,
            () -> store.loadPublishedSource(template, artifactRevision, navigation, cancellation::check, runtime.retain())).getMessage());
        try (var channel = FileChannel.open(artifact, StandardOpenOption.WRITE)) {
            channel.truncate(bytes);
        }

        var receipt = installed.resolve(PackageManifest.NAVIGATION_RECEIPT_PATH);
        long receiptBytes = Files.size(receipt);
        Files.writeString(receipt, "\n", StandardOpenOption.APPEND);
        assertEquals("Playable navigation receipt changed after validation", assertThrows(IOException.class,
            () -> store.loadPublishedSource(template, artifactRevision, navigation, cancellation::check, runtime.retain())).getMessage());
        try (var channel = FileChannel.open(receipt, StandardOpenOption.WRITE)) {
            channel.truncate(receiptBytes);
        }

        Files.write(installed.resolve(PackageManifest.PINNED_SOURCE_PATH), new byte[]{1}, StandardOpenOption.APPEND);
        assertEquals("Path source package manifest does not match its rows", assertThrows(IOException.class,
            () -> store.loadPublishedSource(template, artifactRevision, navigation, cancellation::check, runtime.retain())).getMessage());
    }

    private void rejectRepackedReceipt(Path exported, MapRelease release, PackageManifest manifest,
            InstalledPackageRegistry packages) throws IOException {
        var limits = PackageLimits.DEFAULT;
        var tampered = Files.createDirectory(root.resolve("tampered"));
        PackageArchive.extract(exported.resolve(PackageArchive.filename(release)), tampered, release, limits, () -> false);
        var receiptPath = tampered.resolve(PackageManifest.NAVIGATION_RECEIPT_PATH);
        var receipt = StrictJson.read(receiptPath, 8_192);
        receipt.getAsJsonObject("navigation").getAsJsonObject("bindingDigest").addProperty("hex", "0".repeat(64));
        Files.writeString(receiptPath, receipt.toString());

        Files.delete(tampered.resolve(PackageManifest.INVENTORY_PATH));
        var inventory = PackageArchive.prepareInventory(tampered, limits, () -> {});
        var forged = new PackageManifest(manifest.format(), manifest.mapId(), manifest.metadataRevision(), manifest.artifactRevision(),
            manifest.worldTemplateId(), manifest.definitionPath(), manifest.readinessProfile(), manifest.compatibility(),
            List.of(), manifest.preview(), manifest.panorama(), inventory);
        Files.writeString(tampered.resolve("package.json"), VersionedCatalogueJson.packageJson(forged).toString());
        var archive = PackageArchive.writeStreamed(tampered, forged, root.resolve("tampered.vmp"), limits, () -> {});
        var selection = new InstalledMapSelection(archive.sha256(), forged.mapId(), forged.metadataRevision(),
            forged.worldTemplateId(), forged.artifactRevision());
        var repacked = new MapRelease(archive.sha256(), release.displayName(), "", release.capacity(), selection,
            archive.byteLength(), release.compatibility(), release.preview(), release.panorama(), release.wireVersion());
        assertEquals("Playable navigation publication receipt binding differs",
            assertThrows(IOException.class, () -> packages.commit(tampered, repacked, release.compatibility())).getMessage());
    }

    private static AcousticSectionSnapshot floor() {
        var cells = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) cells.set(x, 4, z, Blocks.STONE.defaultBlockState());
        }
        return new AcousticSectionSnapshot(cells);
    }
}
