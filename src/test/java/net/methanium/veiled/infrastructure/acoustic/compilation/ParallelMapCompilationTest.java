package net.methanium.veiled.infrastructure.acoustic.compilation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticBounds;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticClassifierTest;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.path.AuthoredJourneyCursor;
import net.methanium.veiled.infrastructure.navigation.path.AuthoredJourneyPlanner;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.PathCatalogue;
import net.methanium.veiled.infrastructure.navigation.path.PathGraphAccess;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.infrastructure.navigation.path.RoadTail;
import net.methanium.veiled.infrastructure.navigation.path.RouteGuarantee;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode;
import net.methanium.veiled.infrastructure.navigation.search.NavigationDeadline;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.methanium.veiled.infrastructure.persistence.h2.H2SourceDatabase;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace;
import net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler.CaptureCredits;
import net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler.PartitionWindow;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.AuthoredNavigation;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.persistence.PathSourceRepository;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.methanium.veiled.map.validation.MapCompilationException;
import net.methanium.veiled.map.validation.PathIssueSubject;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class ParallelMapCompilationTest {
    @TempDir Path directory;
    private final MapDefinition map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "Test", "test",
        new CircularPlayArea(15.5, 5, 6), new VerticalPlayBounds(0, 3), null, List.of(), List.of(),
        GameConfigs.standard(), 1, null);

    @BeforeAll static void bootstrap() { AcousticClassifierTest.loadActualClassificationTags(); }

    @Test void stagesPinnedStrictPassagesAndTerminatesBeforePublication() throws Exception {
        var fixture = new Fixture("strict-staged");
        try (var db = H2SourceDatabase.create(Files.createDirectory(directory.resolve("strict-source")), 1);
                var worker = java.util.concurrent.Executors.newSingleThreadExecutor();
                var io = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var requirements = new java.util.ArrayList<>(requiredPointDomain());
            requirements.addAll(entryFixtures());
            var source = strictSource(db.repository(), true, false, requirements);
            var job = fixture.startIndexed(worker, io, new PartitionWindow(worker, io, 2, 1), source);
            job.finished().get(30, java.util.concurrent.TimeUnit.SECONDS);
            try (var products = job.result().join().result()) {
                var staged = products.stagedNavigation().orElseThrow();
                assertEquals(PagedNavigationFile.INDEXED_CORRIDOR_ENVELOPE_FORMAT, staged.metadata().formatVersion());
                assertTrue(staged.issues().stream().anyMatch(issue -> issue.severity() == IssueSeverity.WARNING
                    && issue.code().equals("map.paths.missing_approach")));
                assertThrows(IOException.class,
                    () -> fixture.store.navigationArtifacts().save(map.worldTemplateId(), map.artifactRevision(), staged));
                assertFalse(Files.exists(fixture.store.navigationArtifacts().path(map.worldTemplateId(), map.artifactRevision())));

                Path path;
                try (var files = Files.list(fixture.root.resolve("navigation/.staging"))) {
                    path = files.filter(Files::isRegularFile).findFirst().orElseThrow();
                }
                try (var artifact = PagedNavigationFile.open(path, () -> {})) {
                    var outgoing = assertInstanceOf(RoadIndex.Outgoing.class,
                        artifact.road(new RoadAssetKey.Outgoing(id(1), 0), () -> {}));
                    var joinKey = new RoadAssetKey.EntryJoin(id(33));
                    var join = assertInstanceOf(RoadIndex.EntryJoin.class, PagedNavigationFile.receiveRoad(
                        artifact.header(), joinKey, artifact.transferPath(joinKey, () -> {}), () -> {}));
                    assertEquals(outgoing.routes().getFirst().id(), join.passage());
                    assertEquals(new Vec3(14, 1, 5.5), join.origin());
                    assertEquals(id(31), join.region());
                    assertInstanceOf(RoadIndex.Absent.class, artifact.road(new RoadAssetKey.EntryJoin(id(34)), () -> {}));
                    verifyEntryCursor(artifact, join.origin(), outgoing.routes().getFirst().from());
                    var geometry = assertInstanceOf(RoadIndex.Geometry.class,
                        artifact.road(new RoadAssetKey.Geometry(outgoing.routes().getFirst().id(), 0), () -> {}));
                    assertEquals(List.of(id(8)), geometry.corridorWitnesses().stream().flatMap(witness ->
                        witness.transition().crossings().stream()).map(RoadIndex.CorridorCrossing::waypoint).toList());

                    var approach = assertInstanceOf(RoadIndex.Approach.class,
                        artifact.road(new RoadAssetKey.Approach(id(2), DestinationKey.authored(strictTarget())), () -> {}));
                    var finalRun = assertInstanceOf(RoadIndex.Geometry.class,
                        artifact.road(new RoadAssetKey.Geometry(approach.route().id(), 0), () -> {}));
                    assertFalse(finalRun.pieces().isEmpty());
                    assertEquals(finalRun.pieces().size(), finalRun.corridorWitnesses().size());
                    assertTrue(finalRun.corridorWitnesses().stream().allMatch(witness -> witness.transition().corridor().equals(id(9))));
                    assertEquals(new Vec3(17.5625, 1, 5.5), finalRun.corridor().to());
                    assertNotEquals(finalRun.corridor().to(), approach.route().to());
                    verifyTerminalCursor(artifact, approach.route());
                    verifyStagedAttachments(artifact, outgoing.routes().getFirst(), geometry.pieces().getFirst().to());
                    verifyTailReuse(artifact, join.origin(), outgoing.routes().getFirst(), geometry.pieces().getFirst().to());
                }
            }
        }
        assertNoStaging(fixture);
    }

    private static List<PathSourceRepository.Value> entryFixtures() {
        var start = new AuthoredNavigation.ShapeLocation(id(1), id(8), 0);
        var end = new AuthoredNavigation.ShapeLocation(id(1), id(8), .25);
        return List.of(
            new AuthoredNavigation.EntryRegion(id(31), new AuthoredNavigation.Position(13, 1, 5.1),
                new AuthoredNavigation.Position(15, 3, 5.9)),
            new AuthoredNavigation.EntryRegion(id(32), new AuthoredNavigation.Position(13, 1, 5.25),
                new AuthoredNavigation.Position(15, 3, 5.75)),
            new AuthoredNavigation.EntryBinding(id(33), id(31), id(11), AuthoredNavigation.Direction.FORWARD, start, end),
            new AuthoredNavigation.EntryBinding(id(34), id(32), id(11), AuthoredNavigation.Direction.FORWARD, start, end));
    }

    private static void verifyTerminalCursor(PagedNavigationFile artifact, RoadIndex.Descriptor approach) throws IOException {
        var assets = staged(artifact);
        var window = assertInstanceOf(AuthoredJourneyPlanner.Result.Ready.class, planFrom(assets, approach.from())).window();
        assertEquals(strictTarget().target(), window.terminalTarget());
        var cursor = new AuthoredJourneyCursor(window, 0, 0, new AuthoredJourneyCursor.Pose(approach.from(), true), 4);
        var supports = new java.util.ArrayList<Vec3>();
        AuthoredJourneyCursor.Movement movement = (from, to, traversal, portals, supported, floor) -> {
            if (supported && floor != null) supports.add(floor);
            return AuthoredJourneyCursor.Verification.PERMITTED;
        };
        cursor.observe(0, 1, new AuthoredJourneyCursor.Pose(approach.to(), false));
        assertEquals(AuthoredJourneyCursor.State.TRACKING, cursor.advance(64, movement));
        assertTrue(supports.isEmpty());
        cursor.observe(0, 2, new AuthoredJourneyCursor.Pose(approach.to(), true));
        assertEquals(AuthoredJourneyCursor.State.COMPLETE, cursor.advance(64, movement));
        assertEquals(List.of(approach.to()), supports);
    }

    private static void verifyEntryCursor(PagedNavigationFile artifact, Vec3 origin, Vec3 marker) throws IOException {
        var indexKey = new RoadAssetKey.EntryOrigin(origin, 0);
        var transfer = artifact.transferPath(indexKey, () -> {});
        var index = assertInstanceOf(RoadIndex.EntryOrigin.class,
            PagedNavigationFile.receiveRoad(artifact.header(), indexKey, transfer, () -> {}));
        assertEquals(List.of(id(33)), index.bindings());
        transfer[transfer.length - 1] ^= 1;
        assertThrows(net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException.class,
            () -> PagedNavigationFile.receiveRoad(artifact.header(), indexKey, transfer, () -> {}));

        var assets = staged(artifact);
        var progress = new java.util.concurrent.atomic.AtomicReference<AuthoredJourneyPlanner.Progress>();
        var entry = assertInstanceOf(AuthoredJourneyPlanner.Result.Ready.class,
            planFrom(assets, origin, null, plan -> progress.set(plan.progress()))).window();
        assertEquals(AuthoredJourneyPlanner.Attachment.ENTRY_JOIN, progress.get().attachment());
        assertTrue(progress.get().destinationPolicy());
        assertNull(progress.get().fallback());
        // The compiled route is shorter than one prefix, so the destination policy checks it completely.
        assertEquals(RouteGuarantee.FULLY_VALIDATED, progress.get().guarantee());
        assertEquals(RouteGuarantee.FULLY_VALIDATED, entry.guarantee());
        assertEquals(origin, entry.geometry().route().waypoints().getFirst());
        int connectorSegments = Math.toIntExact(entry.spans().stream().filter(span -> span.entry() != null).count());
        assertTrue(connectorSegments > 0);
        assertEquals(List.of(id(2)), entry.nodeGates().stream().map(gate -> gate.pointId()).toList());
        var cursor = new AuthoredJourneyCursor(entry, 0, 0, new AuthoredJourneyCursor.Pose(origin, true), 4);
        cursor.observe(0, 1, new AuthoredJourneyCursor.Pose(marker, true));
        var state = cursor.advance(64, (from, to, traversal, portals, supported, floor) -> AuthoredJourneyCursor.Verification.PERMITTED);
        assertEquals(AuthoredJourneyCursor.State.TRACKING, state);
        assertEquals(connectorSegments, cursor.sourceSegment());
        assertEquals(0, cursor.nextGateOrdinal());
        assertEquals(marker, cursor.tracedFeet());
    }

    private static void verifyStagedAttachments(PagedNavigationFile artifact, RoadIndex.Descriptor route, Vec3 interior)
            throws IOException {
        var assets = staged(artifact);
        var start = assertInstanceOf(AuthoredJourneyPlanner.Result.Ready.class, planFrom(assets, route.from())).window();
        assertEquals(0, start.spans().getFirst().piece());
        assertEquals(List.of(id(2)), start.nodeGates().stream().map(gate -> gate.pointId()).toList());

        assertNotEquals(route.to(), interior);
        var joined = assertInstanceOf(AuthoredJourneyPlanner.Result.Ready.class, planFrom(assets, interior)).window();
        assertEquals(1, joined.spans().getFirst().piece());
        assertEquals(interior, joined.geometry().route().waypoints().getFirst());
        assertEquals(List.of(id(2)), joined.nodeGates().stream().map(gate -> gate.pointId()).toList());
        assertInstanceOf(AuthoredJourneyPlanner.Result.NoLegalJoin.class, planFrom(assets, interior.add(0, 0, 1)));
    }

    private static void verifyTailReuse(PagedNavigationFile artifact, Vec3 origin, RoadIndex.Descriptor route, Vec3 interior)
            throws IOException {
        var tail = new java.util.concurrent.atomic.AtomicReference<RoadTail>();
        assertInstanceOf(AuthoredJourneyPlanner.Result.Ready.class, planFrom(staged(artifact), origin, null, plan -> tail.set(plan.tail())));
        assertNotNull(tail.get());
        assertEquals(RouteGuarantee.FULLY_VALIDATED, tail.get().guarantee());

        // Moving onto the bound marker validates a new attachment there and keeps the road part already selected.
        var pages = staged(artifact);
        var progress = new java.util.concurrent.atomic.AtomicReference<AuthoredJourneyPlanner.Progress>();
        var moved = assertInstanceOf(AuthoredJourneyPlanner.Result.Ready.class,
            planFrom(pages, route.from(), tail.get(), plan -> progress.set(plan.progress()))).window();
        assertEquals(route.from(), moved.geometry().route().waypoints().getFirst());
        assertEquals(RoadTail.Use.REUSED, progress.get().tail());
        assertEquals(AuthoredJourneyPlanner.Attachment.ORIGIN_MARKER, progress.get().attachment());
        assertEquals(List.of(id(2)), moved.nodeGates().stream().map(gate -> gate.pointId()).toList());
        assertTrue(pages.reads().stream().anyMatch(RoadAssetKey.Policy.class::isInstance));
        assertTrue(pages.reads().stream().noneMatch(RoadAssetKey.Approach.class::isInstance), pages.reads()::toString);

        // Entry evidence proven for the old origin never carries over to a pose without its own attachment.
        var stale = planFrom(staged(artifact), interior.add(0, 0, 1), tail.get(), plan -> progress.set(plan.progress()));
        assertInstanceOf(AuthoredJourneyPlanner.Result.NoLegalJoin.class, stale);
        assertEquals(RoadTail.Use.OFFERED, progress.get().tail());
    }

    private static AuthoredJourneyPlanner.Result planFrom(StagedRoadPages pages, Vec3 origin) throws IOException {
        return planFrom(pages, origin, null, plan -> {});
    }

    private static AuthoredJourneyPlanner.Result planFrom(StagedRoadPages pages, Vec3 origin, RoadTail tail,
            java.util.function.Consumer<AuthoredJourneyPlanner> inspect) throws IOException {
        var seed = new NavigationSeedGeometry(new NavigationObstacles(List.of(new AABB(0, 0, 0, 32, 1, 16))),
            java.util.Set.of(), java.util.Set.of(), java.util.Set.of(), java.util.Set.of(ChunkPos.pack(0, 0), ChunkPos.pack(1, 0)));
        var plan = new AuthoredJourneyPlanner(pages, pages, strictTarget(), origin, false, seed, null, java.util.Set.of(), 1);
        if (tail != null) assertTrue(plan.reuse(tail));
        try {
            for (int slice = 0; slice < 32; slice++) {
                var result = plan.advance(64, null, NavigationDeadline.countOnly());
                if (!(result instanceof AuthoredJourneyPlanner.Result.Incomplete)) return result;
            }
            throw new AssertionError("Authored route did not settle");
        } finally {
            inspect.accept(plan);
            plan.retire(Runnable::run).join();
        }
    }

    private static StagedRoadPages staged(PagedNavigationFile artifact) {
        return new StagedRoadPages(artifact, new NavigationAccounting(), new java.util.ArrayList<>());
    }

    private record StagedRoadPages(PagedNavigationFile artifact, NavigationAccounting accounting, List<RoadAssetKey> reads)
            implements PathGraphAccess, NavigationGraphAccess.Sharded {
        @Override public boolean pagedRoads() { return true; }
        @Override public boolean hasCatalogue() { return true; }
        @Override public Asset<PathCatalogue> catalogue() { throw new AssertionError("Unexpected aggregate decode"); }
        @Override public Asset<List<CompiledPathPiece>> chunk(PathAssetKey key) { throw new AssertionError("Unexpected legacy road"); }
        @Override public NavigationArtifactIdentity identity() { return artifact.identity(); }

        @Override public NavigationPageLookup acquire(ShardedNavigationPage.Key key) {
            try {
                var transfer = artifact.transfer(key, () -> {});
                return PagedNavigationFile.receive(artifact.header(), key, transfer, () -> {}).lookup(accounting);
            } catch (IOException failure) {
                return new NavigationPageLookup.Failed(key.coordinate(), failure);
            }
        }

        @Override public Asset<RoadIndex.Page> page(RoadAssetKey key) {
            reads.add(key);
            try {
                return new Asset.Available<>(artifact.road(key, () -> {}));
            } catch (IOException failure) {
                return new Asset.Failed<>(failure);
            }
        }
    }

    @Test void strictJobFailsAnApprovedApproachWithoutACorridor() throws Exception {
        var fixture = new Fixture("strict-missing-approach");
        try (var db = H2SourceDatabase.create(Files.createDirectory(directory.resolve("strict-source")), 1)) {
            var job = fixture.startIndexed(Runnable::run, Runnable::run, null,
                strictSource(db.repository(), false, false, List.of()));
            job.finished().get(30, java.util.concurrent.TimeUnit.SECONDS);
            var failure = assertThrows(java.util.concurrent.CompletionException.class, () -> job.result().join());
            assertInstanceOf(MapCompilationException.class, failure.getCause());
        }
        assertNoStaging(fixture);
    }

    @Test void requiredRouteUsesCompiledDirectionsAndPortalFreeWitnesses() throws Exception {
        assertCoverageIssue("required-reverse", true, false, requiredPointDomain(), "required_route_unreachable");
        assertCoverageIssue("required-door", false, true, requiredPointDomain(), "required_route_unreachable");
    }

    @Test void requiredEntryCompletenessAndUnknownProfilesFailExplicitly() throws Exception {
        var entry = new AuthoredNavigation.EntryRegion(id(24), new AuthoredNavigation.Position(14, 1, 5),
            new AuthoredNavigation.Position(15, 2, 6));
        var member = new AuthoredNavigation.OriginMember(id(22), id(20), AuthoredNavigation.OriginKind.ENTRY_REGION, entry.id());
        var portalFree = AuthoredNavigation.BaselineAccess.PORTAL_FREE_V1.digest();
        assertCoverageIssue("required-entry", false, false, List.of(entry, member, new AuthoredNavigation.OriginDomain(id(20)),
            new AuthoredNavigation.RequiredRoute(id(21), id(20), id(4), portalFree)), "required_route_entry_region_unsupported");
        assertCoverageIssue("required-unknown-baseline", false, false, List.of(new AuthoredNavigation.OriginDomain(id(20)),
            new AuthoredNavigation.RequiredRoute(id(21), id(20), id(4), "0".repeat(64))), "required_route_unsupported_baseline");
    }

    private void assertCoverageIssue(String name, boolean reversed, boolean portal, List<PathSourceRepository.Value> requirements,
            String code) throws Exception {
        var fixture = new Fixture(name, portal);
        try (var db = H2SourceDatabase.create(Files.createDirectory(directory.resolve(name + "-source")), 1)) {
            var source = strictSource(db.repository(), true, reversed, requirements);
            var job = fixture.startIndexed(Runnable::run, Runnable::run, null, source);
            job.finished().get(30, java.util.concurrent.TimeUnit.SECONDS);
            var failure = assertThrows(java.util.concurrent.CompletionException.class, () -> job.result().join());
            var compilation = assertInstanceOf(MapCompilationException.class, failure.getCause());
            var issue = compilation.issues().stream().filter(value -> value.severity() == IssueSeverity.ERROR
                && value.code().equals("map.paths." + code)).findFirst().orElseThrow(() -> new AssertionError(compilation.issues()));
            assertEquals(new PathIssueSubject.Requirement(id(21), id(4)), issue.pathSubject());
            if (code.equals("required_route_unreachable")) assertEquals(List.of("1", id(1).toString()), issue.arguments().subList(2, 4));
        }
        assertNoStaging(fixture);
    }

    private static List<PathSourceRepository.Value> requiredPointDomain() {
        return List.of(new AuthoredNavigation.OriginDomain(id(20)),
            new AuthoredNavigation.RequiredRoute(id(21), id(20), id(4), AuthoredNavigation.BaselineAccess.PORTAL_FREE_V1.digest()),
            new AuthoredNavigation.OriginMember(id(22), id(20), AuthoredNavigation.OriginKind.POINT, id(1)),
            new AuthoredNavigation.OriginMember(id(23), id(20), AuthoredNavigation.OriginKind.POINT, id(2)));
    }

    private static NavigationCompileSource strictSource(PathSourceRepository source, boolean approachCorridor, boolean reversed,
            List<PathSourceRepository.Value> requirements) {
        var actor = UUID.randomUUID();
        var start = source.createAuthoredMap(UUID.randomUUID(), UUID.randomUUID(), actor);
        var envelope = new AuthoredNavigation.Envelope(.6, 0, 2);
        var walk = java.util.Set.of(AuthoredNavigation.Traversal.WALK);
        var values = new java.util.ArrayList<PathSourceRepository.Value>(List.of(
            new PathSourceRepository.Point(new PathPoint(id(1), 14.5, 1, 5.5)),
            new PathSourceRepository.Point(new PathPoint(id(2), 16.5, 1, 5.5)),
            new PathSourceRepository.Link(new PathLink(id(3), id(reversed ? 2 : 1), id(reversed ? 1 : 2), PathLink.Direction.FORWARD)),
            new PathSourceRepository.Destination(id(4), PathSourceRepository.DestinationKind.SPAWN, strictTarget()),
            new PathSourceRepository.Policy(id(4), PathSourceRepository.Configuration.EXPLICIT),
            new PathSourceRepository.Approach(id(5), id(4), id(2)),
            new PathSourceRepository.Destination(id(12), PathSourceRepository.DestinationKind.MEETING, strictTarget()),
            new AuthoredNavigation.Gate(id(6), id(1), 0, 0),
            new AuthoredNavigation.Gate(id(7), id(2), 0, 0),
            new AuthoredNavigation.Corridor(id(11), new AuthoredNavigation.Owner(AuthoredNavigation.OwnerKind.LINK, id(3)),
                envelope, walk),
            new AuthoredNavigation.Control(id(8), id(11), 0, new AuthoredNavigation.Position(15.5, 1, 5.5),
                AuthoredNavigation.ControlRole.WAYPOINT)));
        if (approachCorridor) {
            values.add(new AuthoredNavigation.Corridor(id(9), new AuthoredNavigation.Owner(AuthoredNavigation.OwnerKind.APPROACH, id(5)),
                envelope, walk));
            values.add(new AuthoredNavigation.Control(id(10), id(9), 0, new AuthoredNavigation.Position(17.5625, 1, 5.5),
                AuthoredNavigation.ControlRole.TERMINAL_ANCHOR));
        }
        values.addAll(requirements);
        var changes = values.stream().<PathSourceRepository.Change>map(PathSourceRepository.Put::new).toList();
        var operation = new PathSourceRepository.Edit(start, UUID.randomUUID(), actor, changes);
        var outcome = assertInstanceOf(PathSourceRepository.Confirmed.class, source.edit(operation, 64)).outcome();
        assertEquals(PathSourceRepository.OutcomeKind.APPLIED, outcome.kind());
        var revision = outcome.committed().orElseThrow();
        return new NavigationCompileSource(revision, () -> source.pin(revision), false, true);
    }

    private static PositionRegion strictTarget() {
        return new PositionRegion(new PositionRegion(17.5, 1, 5.5, 0, 0, .125).target(), id(4));
    }

    private static UUID id(long low) { return new UUID(0, low); }

    @Test void reversingCompilerCompletionOrderPreservesBothArtifacts() throws Exception {
        var first = compile("acoustic-first", false);
        var second = compile("navigation-first", true);
        assertArrayEquals(first.acoustic(), second.acoustic());
        assertArrayEquals(first.navigation(), second.navigation());
        var fixture = new Fixture("parallel");
        try (var workers = java.util.concurrent.Executors.newFixedThreadPool(2);
                var io = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var parallel = readArtifacts(fixture, fixture.start(workers, new PartitionWindow(workers, io, 2, 1)));
            assertArrayEquals(first.acoustic(), parallel.acoustic());
            assertArrayEquals(first.navigation(), parallel.navigation());
        }
    }

    @Test void publishedNavigationCanBeVerifiedAgainstTheExactValidatedBytes() throws Exception {
        var fixture = new Fixture("receipt");
        readArtifacts(fixture, fixture.start(Runnable::run));
        var navigation = fixture.store.navigationArtifacts();
        var input = net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput.from(map);
        var receipt = navigation.validate(map.worldTemplateId(), map.artifactRevision(), input, () -> {});
        var installed = navigation.path(map.worldTemplateId(), map.artifactRevision());
        var bytes = Files.readAllBytes(installed);
        bytes[bytes.length - 1] ^= 1;
        Files.write(installed, bytes);
        assertThrows(net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException.class,
            () -> navigation.verifyPublishedBytes(map.worldTemplateId(), receipt, () -> {}));
    }

    @Test void reusedAcousticsLeavesOnlyNavigationToCompile() throws Exception {
        var fixture = new Fixture("reused-acoustics");
        var source = new LegacySourceReader(map, new UUID(7, 1));
        var input = new NavigationCompileSource(source.revision(), () -> source, true, true);
        var compilation = fixture.startIndexed(Runnable::run, Runnable::run, null, input, false);
        compilation.finished().get(30, java.util.concurrent.TimeUnit.SECONDS);
        var compiled = compilation.result().join();
        try (var products = compiled.result()) {
            assertTrue(products.stagedNavigation().isPresent());
            assertThrows(IllegalStateException.class, products::topology);
            assertEquals(0, compiled.report().acousticCompilationNanos());
        }
        assertNoStaging(fixture);
    }

    @Test void indexedNavigationRetainsItsSourcePinAndCaptureUntilAllAdmittedWindowsSettle() throws Exception {
        var fixture = new Fixture("indexed-cancelled");
        var cpu = new ArrayDeque<Runnable>();
        var io = new ArrayDeque<Runnable>();
        var pinClosed = new java.util.concurrent.atomic.AtomicBoolean();
        var source = new LegacySourceReader(map, new UUID(7, 1));
        var pin = (View) java.lang.reflect.Proxy.newProxyInstance(View.class.getClassLoader(), new Class<?>[] {View.class},
            (proxy, method, arguments) -> {
                if (method.getName().equals("close")) pinClosed.set(true);
                try { return method.invoke(source, arguments); }
                catch (java.lang.reflect.InvocationTargetException failure) { throw failure.getCause(); }
            });
        var input = new NavigationCompileSource(source.revision(), () -> pin, true);
        var partitions = new PartitionWindow(cpu::addLast, io::addLast, 2, 2);
        var compilation = fixture.startIndexed(cpu::addLast, io::addLast, partitions, input, false);
        while (arcSpools(fixture) < 2) {
            assertFalse(io.isEmpty() && cpu.isEmpty(), "Indexed navigation lost its continuation");
            (io.isEmpty() ? cpu : io).removeFirst().run();
        }
        // Keep one admitted navigation child unreturned while every other continuation observes cancellation.
        var held = cpu.removeLast();
        compilation.cancel();
        while (!io.isEmpty() || !cpu.isEmpty()) (io.isEmpty() ? cpu : io).removeFirst().run();
        assertFalse(compilation.finished().isDone());
        assertFalse(pinClosed.get());
        assertTrue(fixture.sections().containsKey(SectionPos.asLong(0, 0, 0)));
        assertEquals(2, arcSpools(fixture));

        held.run();
        while (!compilation.finished().isDone()) {
            assertFalse(io.isEmpty() && cpu.isEmpty(), "Cancelled navigation lost its cleanup continuation");
            (io.isEmpty() ? cpu : io).removeFirst().run();
        }
        compilation.finished().join();
        assertTrue(compilation.result().isCompletedExceptionally());
        assertTrue(pinClosed.get());
        assertThrows(IllegalStateException.class, () -> fixture.sections().containsKey(0L));
        assertNoStaging(fixture);
    }

    private long arcSpools(Fixture fixture) throws java.io.IOException {
        if (!Files.exists(fixture.root)) return 0;
        try (var files = Files.walk(fixture.root)) {
            return files.filter(path -> path.getFileName().toString().startsWith("navigation-arcs-")).count();
        }
    }

    @Test void discardingBothProductsPreservesBothCleanupFailures() throws Exception {
        var fixture = new Fixture("both-fail");
        var compilation = fixture.start(Runnable::run);
        compilation.finished().join();
        try (var products = compilation.result().join().result()) {
            Path navigation;
            try (var staged = Files.list(fixture.root.resolve("navigation/.staging"))) {
                navigation = staged.filter(Files::isRegularFile).findFirst().orElseThrow();
            }
            for (var staged : List.of(products.topology().stagedAcoustics(), navigation)) {
                Files.delete(staged);
                Files.createDirectory(staged);
                Files.writeString(staged.resolve("blocker"), "blocked cleanup");
            }
            var failure = assertThrows(java.nio.file.DirectoryNotEmptyException.class, products::close);
            assertEquals(1, failure.getSuppressed().length);
            assertInstanceOf(java.nio.file.DirectoryNotEmptyException.class, failure.getSuppressed()[0]);
            Files.delete(products.topology().stagedAcoustics().resolve("blocker"));
            Files.delete(navigation.resolve("blocker"));
        }
        assertNoStaging(fixture);
    }

    @Test void rejectedSiblingRetiresCaptureAndDiscardsSuccessfulStageAfterItReturns() {
        var fixture = new Fixture("rejected");
        var tasks = new ArrayDeque<Runnable>();
        var compilation = fixture.start(task -> {
            if (tasks.isEmpty()) tasks.addLast(task);
            else throw new RejectedExecutionException("full");
        });
        assertFalse(compilation.finished().isDone());
        assertTrue(fixture.sections().containsKey(SectionPos.asLong(0, 0, 0)));

        tasks.removeFirst().run();
        compilation.finished().join();
        assertInstanceOf(RejectedExecutionException.class, assertThrows(java.util.concurrent.CompletionException.class,
            () -> compilation.result().join()).getCause());
        assertThrows(IllegalStateException.class, () -> fixture.sections().containsKey(0L));
        assertNoStaging(fixture);
    }

    @Test void cancellingAfterOneStageDiscardsItsArtifactAndClaimsQueuedSibling() {
        var fixture = new Fixture("cancelled");
        var tasks = new ArrayDeque<Runnable>();
        var compilation = fixture.start(tasks::addLast);
        tasks.removeLast().run();
        assertFalse(compilation.finished().isDone());

        compilation.cancel();
        compilation.finished().join();
        assertTrue(compilation.result().isCompletedExceptionally());
        assertThrows(IllegalStateException.class, () -> fixture.sections().containsKey(0L));
        tasks.removeFirst().run();
        assertNoStaging(fixture);
    }

    private record ArtifactBytes(byte[] acoustic, byte[] navigation) {}

    private ArtifactBytes compile(String directoryName, boolean navigationFirst) throws Exception {
        var fixture = new Fixture(directoryName);
        var tasks = new ArrayDeque<Runnable>();
        var compilation = fixture.start(tasks::addLast);
        assertEquals(2, tasks.size());
        if (navigationFirst) tasks.removeLast().run();
        else tasks.removeFirst().run();
        assertFalse(compilation.result().isDone());

        tasks.removeFirst().run();
        return readArtifacts(fixture, compilation);
    }

    private ArtifactBytes readArtifacts(Fixture fixture, ParallelMapCompilation compilation) throws Exception {
        compilation.finished().get(15, java.util.concurrent.TimeUnit.SECONDS);
        try (var products = compilation.result().join().result()) {
            var navigation = fixture.store.navigationArtifacts();
            var staged = products.stagedNavigation().orElseThrow();
            navigation.save(map.worldTemplateId(), map.artifactRevision(), staged);
            var input = net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput.from(map);
            var receipt = navigation.validate(map.worldTemplateId(), map.artifactRevision(), input, () -> {});
            assertEquals(staged.metadata(), receipt);
            navigation.verifyPublishedBytes(map.worldTemplateId(), receipt, () -> {});
            return new ArtifactBytes(Files.readAllBytes(products.topology().stagedAcoustics()),
                Files.readAllBytes(navigation.path(map.worldTemplateId(), map.artifactRevision())));
        }
    }

    private void assertNoStaging(Fixture fixture) {
        try (var files = Files.walk(fixture.root)) {
            assertTrue(files.noneMatch(Files::isRegularFile));
        } catch (java.io.IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
    }

    private final class Fixture {
        private final Path root;
        private final AcousticArtifactStore store;
        private final AcousticCaptureSpool spool = new AcousticCaptureSpool(Runnable::run);
        private final CapturedAcousticSections sections;

        Fixture(String directoryName) {
            this(directoryName, false);
        }

        Fixture(String directoryName, boolean portal) {
            root = directory.resolve(directoryName);
            store = new AcousticArtifactStore(root.resolve("acoustics"));
            var palette = new PalettedContainer<>(Blocks.AIR.defaultBlockState(),
                Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++)
                palette.set(x, 0, z, Blocks.STONE.defaultBlockState());
            if (portal) {
                var door = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.EAST);
                palette.set(15, 1, 5, door);
                palette.set(15, 2, 5, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
            }
            var snapshot = new AcousticSectionSnapshot(palette);
            var sections = new java.util.ArrayList<AcousticCaptureSpool.Section>();
            for (int x = 0; x <= 1; x++) for (int z = -1; z <= 0; z++)
                sections.add(new AcousticCaptureSpool.Section(SectionPos.asLong(x, 0, z), snapshot));
            spool.submit(sections, new CaptureCredits(1, AcousticCaptureSpool.BATCH_BYTES).tryReserve());
            this.sections = spool.seal();
        }

        ParallelMapCompilation start(java.util.concurrent.Executor worker) {
            return start(worker, null);
        }

        ParallelMapCompilation start(java.util.concurrent.Executor worker, PartitionWindow partitions) {
            return new ParallelMapCompilation(worker, worker, store, store.navigationArtifacts(), map,
                new AcousticBounds(9, 21, 0, 3, -1, 11), sections, spool, NavigationPublicationMode.REQUIRED,
                new PreparationTrace(UUID.randomUUID()), 0, 0, 0, partitions, null);
        }

        ParallelMapCompilation startIndexed(java.util.concurrent.Executor worker, java.util.concurrent.Executor io,
                PartitionWindow partitions, NavigationCompileSource source) {
            return startIndexed(worker, io, partitions, source, true);
        }

        ParallelMapCompilation startIndexed(java.util.concurrent.Executor worker, java.util.concurrent.Executor io,
                PartitionWindow partitions, NavigationCompileSource source, boolean buildAcoustics) {
            return new ParallelMapCompilation(worker, io, buildAcoustics ? store : null, store.navigationArtifacts(), map,
                new AcousticBounds(9, 21, 0, 3, -1, 11), sections, spool, NavigationPublicationMode.REQUIRED,
                new PreparationTrace(UUID.randomUUID()), 0, 0, 0, partitions, source);
        }

        CapturedAcousticSections sections() { return sections; }
    }
}
