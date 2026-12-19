package net.methanium.veiled.infrastructure.navigation.compilation;

import static net.methanium.veiled.infrastructure.navigation.compilation.PathCompilerFixtures.point;
import static net.methanium.veiled.infrastructure.navigation.compilation.PathCompilerFixtures.region;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticClassifierTest;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.infrastructure.navigation.storage.PinnedNavigationIdentity;
import net.methanium.veiled.infrastructure.navigation.storage.PublishedNavigationInput;
import net.methanium.veiled.infrastructure.world.template.PublishedWorldSnapshot;
import net.methanium.veiled.infrastructure.persistence.h2.H2PathSourceRepository;
import net.methanium.veiled.infrastructure.persistence.h2.H2SourceDatabase;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Cell;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Piece;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.persistence.ImmutableMapPublication;
import net.methanium.veiled.map.persistence.LegacyPathProjection;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind;
import net.methanium.veiled.map.publication.PublicationRepository.Blob;
import net.methanium.veiled.map.publication.PublicationRepository.Digest;
import net.methanium.veiled.map.publication.PublicationRepository.ValidatedArtifact;
import net.methanium.veiled.map.spatial.NamedLocation;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class PinnedPathNetworkCompilerTest {
    private static final Runnable CHECKPOINT = () -> {};

    @TempDir Path root;

    @BeforeAll static void bootstrap() {
        AcousticClassifierTest.loadActualClassificationTags();
    }

    @Test void anchorCleanupFailureReleasesTheHistoricalSourceAndCanBeRetried() throws Exception {
        var artifacts = root.resolve("artifacts");
        var store = new NavigationArtifactStore(artifacts);
        var captured = geometry(PathNetworkDefinition.EMPTY, region(8, 5, 8, .1, .1));
        try (var db = H2SourceDatabase.create(Files.createDirectory(root.resolve("source")), 2)) {
            var repository = db.repository();
            var revision = repository.createMap(UUID.randomUUID());
            apply(repository, revision, List.of(new Put(new Point(point(1, 5, 5, 5)))));
            var source = new NavigationCompileSource(revision, () -> repository.pin(revision), true);
            try (var indexed = store.indexSource(captured, source, () -> {})) {
                Path indexFile;
                try (var staging = Files.list(artifacts.resolve(".staging"))) {
                    indexFile = staging.findFirst().orElseThrow();
                }
                Files.move(indexFile, root.resolve("relocated-index"));
                var blocker = Files.writeString(Files.createDirectory(indexFile).resolve("child"), "blocks scratch deletion");
                try {
                    assertFalse(repository.retire(revision));
                    assertThrows(java.nio.file.DirectoryNotEmptyException.class, indexed::close);
                    assertTrue(repository.retire(revision));
                } finally {
                    Files.delete(blocker);
                }
                indexed.close();
                assertFalse(Files.exists(indexFile));
            }
        }
    }

    @Test void pinnedH2SourceAboveLegacyLimitSealsValidDeterministicRoadPages() throws Exception {
        int pointCount = PathNetworkDefinition.MAX_POINTS + 1;
        int degree = RoadIndex.RECORDS_PER_PAGE + 1;
        var start = point(1, 4.125, 5, 8.125);
        var end = point(2, 11.875, 5, 8.125);
        var target = region(end.x(), end.y(), end.z(), .1, .1);
        var destination = new UUID(2, 1);
        var key = DestinationKey.authored(new PositionRegion(target.target(), destination));
        var map = new UUID(2, 2);
        var captured = geometry(PathNetworkDefinition.EMPTY, target);
        var store = new NavigationArtifactStore(root.resolve("artifacts"));
        Runnable checkpoint = () -> {};
        try (var database = H2SourceDatabase.create(Files.createDirectory(root.resolve("source")), 1)) {
            var repository = database.repository();
            var head = repository.createMap(map);
            for (int first = 1; first <= pointCount; first += 128) {
                var batch = new ArrayList<Change>();
                for (int i = first; i < Math.min(first + 128, pointCount + 1); i++) {
                    var marker = i == 1 ? start : point(i, end.x(), end.y(), end.z());
                    batch.add(new Put(new Point(marker)));
                }
                head = apply(repository, head, batch);
            }

            var links = new ArrayList<Change>();
            for (int i = 0; i < degree; i++) {
                var link = new PathLink(new UUID(3, i), start.id(), new UUID(0, i + 2), PathLink.Direction.FORWARD);
                links.add(new Put(new Link(link)));
            }
            head = apply(repository, head, links.subList(0, 128));
            head = apply(repository, head, links.subList(128, links.size()));
            var pinned = apply(repository, head, List.of(new Put(new Destination(destination, DestinationKind.SPAWN, target)),
                new Put(new Policy(destination, Configuration.EXPLICIT)),
                new Put(new Approach(new UUID(4, 1), destination, start.id())),
                new Put(new Approach(new UUID(4, 2), destination, end.id()))));
            apply(repository, pinned, List.of(new Delete(Kind.POINT, new UUID(0, pointCount))));

            var source = new NavigationCompileSource(pinned, () -> repository.pin(pinned), false);
            try (var first = store.prepare(captured, source, checkpoint);
                    var second = store.prepare(captured, source, checkpoint);
                    var preview = first.readPathPreview(checkpoint)) {
                assertEquals(first.receipt().pathDefinitionDigest(), preview.manifest().sourceDigest());
                assertEquals(first.receipt().compilationFingerprint(), preview.manifest().semanticsDigest());
                var cell = Cell.containing(new Vec3(start.x(), start.y(), start.z()));
                Piece lastTerminal = null;
                boolean road = false;
                for (long sequence = 0;; sequence++) {
                    var page = preview.read(cell, sequence);
                    for (var piece : page.pieces()) {
                        if (new UUID(3, degree - 1).equals(piece.linkId())) road = true;
                        if (key.equals(piece.destination()) && piece.fromId().equals(start.id())) {
                            lastTerminal = piece;
                        }
                    }
                    if (!page.more()) break;
                }
                assertTrue(road);
                var endpoint = java.util.Objects.requireNonNull(lastTerminal).vertices().getLast();
                assertTrue(target.target().contains(endpoint.x, endpoint.y, endpoint.z));
                assertEquals(first.receipt(), second.receipt());
                assertEquals(PagedNavigationFile.ALL_APPROACHES_FORMAT, first.metadata().formatVersion());
                store.save("paths", captured.definition().artifactRevision(), first);
                try (var file = PagedNavigationFile.open(store.path("paths", captured.definition().artifactRevision()), checkpoint);
                        var lease = repository.pin(pinned)) {
                    file.validate(lease, root, checkpoint);
                    file.validatePaths(lease, first.receipt().pathDefinitionDigest(), first.receipt().compilationFingerprint(), root, checkpoint);
                    assertInstanceOf(RoadIndex.Point.class, file.road(new RoadAssetKey.Point(new UUID(0, pointCount)), checkpoint));
                    var pageZero = assertInstanceOf(RoadIndex.Outgoing.class, file.road(new RoadAssetKey.Outgoing(start.id(), 0), checkpoint));
                    var pageOne = assertInstanceOf(RoadIndex.Outgoing.class, file.road(new RoadAssetKey.Outgoing(start.id(), 1), checkpoint));
                    assertTrue(pageZero.more());
                    assertFalse(pageOne.more());
                    var last = pageOne.routes().getFirst();
                    assertEquals(new UUID(3, degree - 1), last.linkId());
                    assertTrue(last.pieces() > 1);
                    assertInstanceOf(RoadIndex.Absent.class, file.road(new RoadAssetKey.Outgoing(end.id(), 0), checkpoint));

                    var approach = assertInstanceOf(RoadIndex.Approach.class,
                        file.road(new RoadAssetKey.Approach(start.id(), key), checkpoint));
                    assertEquals(last.to(), approach.route().to());
                    assertTrue(approach.route().pieces() > 0);
                }
            }
        }
    }

    @Test void checkedLegacyProjectionKeepsFormatEightReceiptsReadable() throws Exception {
        var start = point(1, 7.125, 5, 8.125);
        var end = point(2, 9.125, 5, 8.125);
        var target = region(end.x(), end.y(), end.z(), .1, .1);
        var link = new PathLink(new UUID(0, 3), start.id(), end.id(), PathLink.Direction.FORWARD);
        var paths = new PathNetworkDefinition(List.of(start, end), List.of(link))
            .setBinding(DestinationKey.of(target), List.of(start.id()));
        var captured = geometry(paths, target);
        var store = new NavigationArtifactStore(root.resolve("artifacts"));
        Runnable checkpoint = () -> {};
        try (var database = H2SourceDatabase.create(Files.createDirectory(root.resolve("source")), 1)) {
            var repository = database.repository();
            var empty = repository.createMap(new UUID(7, 1));
            var destination = LegacySourceReader.destinations(captured.definition()).getFirst();
            var head = apply(repository, empty, List.of(new Put(new Point(start)), new Put(new Point(end)), new Put(new Link(link)),
                new Put(destination), new Put(new Policy(destination.id(), Configuration.EXPLICIT)),
                new Put(new Approach(new UUID(7, 2), destination.id(), start.id()))));
            var source = new NavigationCompileSource(head, () -> repository.pin(head), true);
            try (var legacy = store.prepare(captured, checkpoint);
                    var indexed = store.indexSource(captured, source, checkpoint);
                    var physical = store.preparePhysical(indexed, Runnable::run, Runnable::run, checkpoint).join();
                    var witnesses = store.compileWitnesses(indexed, physical, checkpoint);
                    var pinned = store.sealIndexed(indexed, physical, witnesses, checkpoint)) {
                assertEquals(legacy.receipt(), pinned.receipt());
                long revision = captured.definition().artifactRevision();
                store.save("paths", revision, pinned);
                var reloaded = store.validate("paths", revision, NavigationValidationInput.from(captured.definition()), checkpoint);
                assertEquals(pinned.metadata(), reloaded);
            }
        }
    }

    @Test void publishesEveryReachableAutomaticApproachEvenWithAnInsidePoint() throws Exception {
        var outside = point(1, 7.125, 5, 8.125);
        var inside = point(2, 9.125, 5, 8.125);
        var target = region(inside.x(), inside.y(), inside.z(), .1, .1);
        var captured = geometry(PathNetworkDefinition.EMPTY, target);
        var store = new NavigationArtifactStore(root.resolve("artifacts"));
        try (var database = H2SourceDatabase.create(Files.createDirectory(root.resolve("source")), 1)) {
            var repository = database.repository();
            var empty = repository.createMap(UUID.randomUUID());
            var destination = LegacySourceReader.destinations(captured.definition()).getFirst();
            var link = new PathLink(new UUID(8, 2), outside.id(), inside.id(), PathLink.Direction.FORWARD);
            var revision = apply(repository, empty, List.of(new Put(new Point(outside)), new Put(new Point(inside)),
                new Put(new Link(link)), new Put(destination)));
            var source = new NavigationCompileSource(revision, () -> repository.pin(revision), false);
            try (var staged = store.prepare(captured, source, CHECKPOINT)) {
                assertEquals(List.of(), staged.issues());
                store.save("paths", captured.definition().artifactRevision(), staged);
            }
            var key = DestinationKey.authored(new PositionRegion(target.target(), destination.id()));
            try (var artifact = PagedNavigationFile.open(store.path("paths", captured.definition().artifactRevision()), CHECKPOINT)) {
                var route = assertInstanceOf(RoadIndex.Approach.class,
                    artifact.road(new RoadAssetKey.Approach(outside.id(), key), CHECKPOINT)).route();
                assertTrue(route.pieces() > 0);
                assertEquals(new Vec3(outside.x(), outside.y(), outside.z()), route.from());
                assertTrue(target.target().contains(route.to().x, route.to().y, route.to().z));
                assertEquals(0, assertInstanceOf(RoadIndex.Approach.class,
                    artifact.road(new RoadAssetKey.Approach(inside.id(), key), CHECKPOINT)).route().cost());
            }
        }
    }

    @Test void selectedPublicationPreservesDistinctPoliciesAtTheSameRegion() throws Exception {
        var start = point(1, 7.125, 5, 8.125);
        var end = point(2, 9.125, 5, 8.125);
        var target = region(end.x(), end.y(), end.z(), .1, .1);
        var first = new PositionRegion(target.target(), new UUID(8, 10));
        var second = new PositionRegion(target.target(), new UUID(8, 11));
        var spatial = new SpatialMetadata(List.of(new NamedLocation("second", "Second", second)), List.of());
        var firstKey = DestinationKey.authored(first);
        var secondKey = DestinationKey.authored(second);
        var moved = region(target.x() + 1, target.y(), target.z(), target.radius(), target.target().verticalTolerance());
        assertNotEquals(firstKey, secondKey);
        assertNotEquals(firstKey, DestinationKey.authored(new PositionRegion(moved.target(), first.objectId())));
        var captured = geometry(PathNetworkDefinition.EMPTY, first, spatial);
        var definition = captured.definition();
        var store = new NavigationArtifactStore(root.resolve("artifacts"));
        Runnable checkpoint = () -> {};
        try (var database = H2SourceDatabase.create(Files.createDirectory(root.resolve("source")), 1)) {
            var repository = database.repository();
            var empty = repository.createMap(new UUID(8, 1));
            var destinations = LegacySourceReader.destinations(definition);
            var link = new PathLink(new UUID(8, 2), start.id(), end.id(), PathLink.Direction.FORWARD);
            var revision = apply(repository, empty, List.of(new Put(new Point(start)), new Put(new Point(end)),
                new Put(new Link(link)), new Put(destinations.getFirst()), new Put(destinations.getLast()),
                new Put(new Policy(first.objectId(), Configuration.EXPLICIT)),
                new Put(new Approach(new UUID(8, 12), first.objectId(), start.id())),
                new Put(new Policy(second.objectId(), Configuration.EXPLICIT)),
                new Put(new Approach(new UUID(8, 13), second.objectId(), end.id()))));
            PinnedNavigationIdentity identity;
            try (var pin = repository.pin(revision)) {
                LegacyPathProjection.requireDestinationMatches(pin, definition, checkpoint);
                assertThrows(IOException.class, () -> LegacyPathProjection.requireMatches(pin, definition, checkpoint));
                identity = PinnedNavigationIdentity.capture(pin, definition, checkpoint);
            }

            var world = PublicationReceiptBinding.digest("world");
            var operation = new UUID(8, 3);
            long artifactRevision = definition.artifactRevision();
            var publication = ImmutableMapPublication.begin(database.publications(), revision, definition, operation, new UUID(8, 4),
                world, PublishedWorldSnapshot.compatibility("paths", artifactRevision, world), identity);
            assertTrue(publication.intent().required().containsKey(ArtifactKind.NAVIGATION));
            var input = new NavigationCompileSource(revision, () -> repository.pin(revision), false, identity.hasAuthoredIntent());
            try (var staged = store.prepare(captured, input, checkpoint);
                    var preview = staged.readPathPreview(checkpoint)) {
                var cell = Cell.containing(new Vec3(end.x(), end.y(), end.z()));
                var terminals = preview.read(cell, 0).pieces().stream().filter(piece -> piece.destination() != null).toList();
                assertEquals(List.of(first.objectId(), second.objectId()),
                    terminals.stream().map(Piece::destinationId).distinct().sorted().toList());
                assertTrue(terminals.stream().filter(piece -> piece.destination().equals(firstKey))
                    .allMatch(piece -> piece.fromId().equals(start.id())));
                assertTrue(terminals.stream().filter(piece -> piece.destination().equals(secondKey))
                    .allMatch(piece -> piece.fromId().equals(end.id())));
                staged.installPublication(database.publications(), publication.intent(), artifactRevision);

                var blob = new Blob(new Digest(staged.receipt().contentHash()), staged.encodedBytes(), "application/vnd.veiled.navigation");
                var compatibility = publication.intent().compatibility(ArtifactKind.NAVIGATION);
                var evidence = PublicationReceiptBinding.digest(staged.receipt().compilationSemantics(), Long.toString(artifactRevision));
                var receipt = PublicationReceiptBinding.receipt(publication.intent(), ArtifactKind.NAVIGATION,
                    new ValidatedArtifact(blob, compatibility, evidence));
                var expected = PublishedNavigationInput.capture(definition, revision, receipt, repository::pin, checkpoint);

                store.save("paths", artifactRevision, staged);
                try (var loaded = store.loadPublishedSource("paths", artifactRevision, expected, checkpoint, null)) {
                    assertEquals(staged.receipt(), loaded.validationReceipt());
                    assertEquals(PagedNavigationFile.ALL_APPROACHES_FORMAT, loaded.metadata().formatVersion());
                    assertEquals(10, loaded.validationReceipt().validatorVersion());
                    var file = loaded.pagedFile();
                    assertApproach(file, first, firstKey, start.id(), end.id(), checkpoint);
                    assertApproach(file, second, secondKey, end.id(), start.id(), checkpoint);
                    var destination = new RoadAssetKey.Destination(secondKey);
                    var marker = assertInstanceOf(RoadIndex.Destination.class, file.road(destination, checkpoint));
                    var received = PagedNavigationFile.receiveRoad(file.header(), destination,
                        file.transferPath(destination, checkpoint), checkpoint);
                    assertEquals(marker, received);
                    var road = assertInstanceOf(RoadIndex.Outgoing.class,
                        file.road(new RoadAssetKey.Outgoing(start.id(), 0), checkpoint)).routes().getFirst();
                    var approach = assertInstanceOf(RoadIndex.Approach.class,
                        file.road(new RoadAssetKey.Approach(end.id(), secondKey), checkpoint)).route();
                    assertTrue(marker.rangedPolicy());
                    var policy = assertInstanceOf(RoadIndex.Policy.class,
                        file.road(new RoadAssetKey.Policy(secondKey, marker.policyPages() - 1), checkpoint));
                    assertEquals(new RoadIndex.DestinationHint(start.id(), road.cost() + approach.cost(), road.id(), false, end.id(), 0),
                        policy.hint(start.id()));
                    assertEquals(new RoadIndex.DestinationHint(end.id(), approach.cost(), approach.id(), true, null, -1),
                        policy.hint(end.id()));
                    assertInstanceOf(RoadIndex.Absent.class,
                        file.road(new RoadAssetKey.Destination(DestinationKey.of(target)), checkpoint));
                }
                assertThrows(InvalidNavigationArtifactException.class,
                    () -> PublishedNavigationInput.capture(definition, empty, receipt, repository::pin, checkpoint));
                var otherBlob = new Blob(PublicationReceiptBinding.digest("different bytes"), blob.byteLength(), blob.mediaKind());
                var otherReceipt = PublicationReceiptBinding.receipt(publication.intent(), ArtifactKind.NAVIGATION,
                    new ValidatedArtifact(otherBlob, compatibility, evidence));
                var otherInput = PublishedNavigationInput.capture(definition, revision, otherReceipt, repository::pin, checkpoint);
                assertThrows(InvalidNavigationArtifactException.class,
                    () -> store.loadPublishedSource("paths", artifactRevision, otherInput, checkpoint, null));
            }
        }
    }

    @Test void partialSourceFailureAndMismatchedPinLeaveNoStagedArtifact() throws Exception {
        var map = new UUID(5, 1);
        var captured = geometry(PathNetworkDefinition.EMPTY, null);
        var store = new NavigationArtifactStore(root.resolve("artifacts"));
        var closed = new AtomicInteger();
        try (var database = H2SourceDatabase.create(Files.createDirectory(root.resolve("source")), 1)) {
            var repository = database.repository();
            var empty = repository.createMap(map);
            var start = point(1, 7.125, 5, 8.125);
            var end = point(2, 9.125, 5, 8.125);
            var head = apply(repository, empty, List.of(
                new Put(new Point(start)),
                new Put(new Point(end)),
                new Put(new Link(new PathLink(new UUID(5, 2), start.id(), end.id(), PathLink.Direction.FORWARD)))));

            var stale = new NavigationCompileSource(head, () -> observe(repository.pin(empty), closed, ignored -> {}), false);
            assertThrows(IOException.class, () -> store.prepare(captured, stale, () -> {}));
            assertEquals(1, closed.get());

            var partial = new NavigationCompileSource(head, () -> observe(repository.pin(head), closed, method -> {
                if (method.equals("incidentLinks")) {
                    throw new RepositoryFailure("Injected incident read failure", new IOException("Source I/O failed"));
                }
            }), false);
            var failure = assertThrows(RepositoryFailure.class, () -> store.prepare(captured, partial, () -> {}));
            assertEquals("Injected incident read failure", failure.getMessage());
            assertEquals(2, closed.get());
            try (var entries = Files.list(root.resolve("artifacts/.staging"))) {
                assertEquals(0, entries.count());
            }
        }
    }

    @Test void cancellingDeliveryKeepsThePinWhileTheProductionWorkerReads() throws Exception {
        var captured = geometry(PathNetworkDefinition.EMPTY, null);
        var store = new NavigationArtifactStore(root.resolve("artifacts"));
        var reading = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var cancelled = new AtomicBoolean();
        var closed = new AtomicInteger();
        try (var database = H2SourceDatabase.create(Files.createDirectory(root.resolve("source")), 1);
                var worker = Executors.newSingleThreadExecutor()) {
            var repository = database.repository();
            var revision = repository.createMap(new UUID(6, 1));
            apply(repository, revision, List.of(new Put(new Point(point(1, 8.125, 5, 8.125)))));
            var source = new NavigationCompileSource(revision, () -> observe(repository.pin(revision), closed, method -> {
                if (!method.equals("points")) return;

                reading.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) throw new AssertionError("Timed out waiting for cancellation");
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(failure);
                }
            }), false);

            var settled = CompletableFuture.runAsync(() -> {
                try (var staged = store.prepare(captured, source, () -> {
                    if (cancelled.get()) throw new CancellationException();
                })) {
                    throw new AssertionError("Cancelled compile delivered an artifact");
                } catch (IOException failure) {
                    throw new CompletionException(failure);
                }
            }, worker);
            var delivery = settled.copy();
            try {
                assertTrue(reading.await(10, TimeUnit.SECONDS));
                assertTrue(delivery.cancel(false));
                cancelled.set(true);
                assertFalse(settled.isDone());
                assertEquals(0, closed.get());
                assertFalse(repository.retire(revision));
            } finally {
                release.countDown();
            }
            assertInstanceOf(CancellationException.class, assertThrows(CompletionException.class, settled::join).getCause());
            assertEquals(1, closed.get());
            assertTrue(repository.retire(revision));
        }
    }

    private static void assertApproach(PagedNavigationFile file, PositionRegion target, DestinationKey key, UUID approved,
            UUID other, Runnable checkpoint) throws IOException {
        var marker = new RoadAssetKey.Destination(key);
        var approach = new RoadAssetKey.Approach(approved, key);
        var readMarker = assertInstanceOf(RoadIndex.Destination.class,
            PagedNavigationFile.receiveRoad(file.header(), marker, file.transferPath(marker, checkpoint), checkpoint));
        var readApproach = assertInstanceOf(RoadIndex.Approach.class,
            PagedNavigationFile.receiveRoad(file.header(), approach, file.transferPath(approach, checkpoint), checkpoint));
        assertEquals(target, readMarker.target());
        assertEquals(target, readApproach.route().target());
        assertInstanceOf(RoadIndex.Absent.class, file.road(new RoadAssetKey.Approach(other, key), checkpoint));
    }

    private static View observe(View delegate, AtomicInteger closed, Consumer<String> beforeCall) {
        return (View) Proxy.newProxyInstance(View.class.getClassLoader(), new Class<?>[]{View.class}, (proxy, method, args) -> {
            if (method.getName().equals("close")) closed.incrementAndGet();
            beforeCall.accept(method.getName());
            try {
                return method.invoke(delegate, args);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            }
        });
    }

    private static Revision apply(H2PathSourceRepository repository, Revision head, List<Change> changes) {
        var result = assertInstanceOf(Confirmed.class,
            repository.edit(new Edit(head, UUID.randomUUID(), new UUID(9, 1), changes), 128));
        assertTrue(result.cleanupFailure().isEmpty());
        return result.outcome().committed().orElseThrow();
    }

    private static CapturedMapGeometry geometry(PathNetworkDefinition paths, PositionRegion target) {
        return geometry(paths, target, SpatialMetadata.EMPTY);
    }

    private static CapturedMapGeometry geometry(PathNetworkDefinition paths, PositionRegion target, SpatialMetadata spatial) {
        var floor = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) floor.set(x, 4, z, Blocks.STONE.defaultBlockState());
        }
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "paths", "Paths", "paths", new CircularPlayArea(8, 8, 5),
            new VerticalPlayBounds(0, 12), target, List.of(), List.of(), GameConfigs.standard(), 1,
            null, null, 1, MapKind.MATCH, spatial, null, paths);
        return new CapturedMapGeometry(map, Map.of(SectionPos.asLong(0, 0, 0), new AcousticSectionSnapshot(floor)));
    }
}
