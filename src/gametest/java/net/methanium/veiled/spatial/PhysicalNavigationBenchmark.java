package net.methanium.veiled.spatial;

import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.CHECKPOINT;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.MAP;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.REVISION;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.definition;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.faceCourse;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.latencySince;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.mount;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.readyPlayer;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.region;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.renderedGuidance;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.unmount;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.TestServerProperties;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.navigation.ClientNavigationService;
import net.methanium.veiled.client.navigation.NavigationSurfaceRenderer;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceSnapshot;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.navigation.compilation.CapturedMapGeometry;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationSourceLease;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationReceipt;
import net.methanium.veiled.infrastructure.navigation.storage.PinnedNavigationIdentity;
import net.methanium.veiled.infrastructure.navigation.storage.PublishedNavigationInput;
import net.methanium.veiled.infrastructure.persistence.h2.H2SourceDatabase;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.persistence.PathSourceRepository;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.server.connection.MinecraftPlayerAdapter;
import net.methanium.veiled.spatial.PagedNavigationClientGameTest.Fixture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
final class PhysicalNavigationBenchmark {
    private static final int FIRST_DRAW_TIMEOUT_TICKS = 600;
    private static final int COURSE_X = 1024;
    private static final int COURSE_Y = 97;
    private static final int COURSE_Z = 1024;

    private enum Surface {
        STONE, GAP, ROUGH, SLABS;

        int rise(int offset) { return this == ROUGH ? offset / 4 % 2 : 0; }

        Vec3 position(int offset) {
            double y = COURSE_Y + rise(offset) - (this == SLABS ? .5 : 0);
            return new Vec3(COURSE_X + offset + .5, y, COURSE_Z + 4.5);
        }

        BlockState block(BlockPos pos) {
            int offset = pos.getX() - COURSE_X;
            if (this == GAP && (offset == 8 || offset == 24)) return Blocks.AIR.defaultBlockState();
            int top = COURSE_Y + rise(offset) - 1;
            if (pos.getY() > top) return Blocks.AIR.defaultBlockState();
            if (pos.getY() == top && this == SLABS) return Blocks.STONE_SLAB.defaultBlockState();
            return Blocks.STONE.defaultBlockState();
        }
    }

    private record Course(int length, Surface surface) {}
    private record Graphics(int renderDistance, boolean improvedTransparency) {}

    private PhysicalNavigationBenchmark() {}

    static void run(ClientGameTestContext test) throws IOException {
        var original = test.computeOnClient(client ->
            new Graphics(client.options.renderDistance().get(), client.options.improvedTransparency().get()));
        try {
            for (var graphics : List.of(new Graphics(4, false), new Graphics(10, true))) {
                test.runOnClient(client -> {
                    client.options.renderDistance().set(graphics.renderDistance());
                    client.options.improvedTransparency().set(graphics.improvedTransparency());
                });
                for (var course : List.of(new Course(16, Surface.STONE), new Course(36, Surface.GAP),
                        new Course(50, Surface.ROUGH), new Course(80, Surface.SLABS))) {
                    runCourse(test, course, graphics);
                }
            }
        } finally {
            test.runOnClient(client -> {
                client.options.renderDistance().set(original.renderDistance());
                client.options.improvedTransparency().set(original.improvedTransparency());
            });
        }
    }

    private static void runCourse(ClientGameTestContext test, Course course, Graphics graphics) throws IOException {
        try (var world = test.worldBuilder().createServer(TestServerProperties.ephemeralPort()); var connection = world.connect()) {
            var id = readyPlayer(test);
            var fixture = world.computeOnServer(server -> prepareTerrain(server, server.getPlayerList().getPlayer(id), course));
            var paths = PathNetworkDefinition.EMPTY;
            var definition = definition(fixture, paths);
            var geometry = world.computeOnServer(server -> {
                var level = server.getPlayerList().getPlayer(id).level();
                var sections = new HashMap<Long, AcousticSectionSnapshot>();
                int z = SectionPos.blockToSectionCoord(COURSE_Z);
                for (int x = SectionPos.blockToSectionCoord(COURSE_X);
                        x <= SectionPos.blockToSectionCoord(COURSE_X + course.length() + 4); x++) {
                    var chunk = level.getChunk(x, z);
                    for (int sy = SectionPos.blockToSectionCoord(COURSE_Y - 2);
                            sy <= SectionPos.blockToSectionCoord(COURSE_Y + 4); sy++) {
                            sections.put(SectionPos.asLong(x, sy, z),
                                new AcousticSectionSnapshot(chunk.getSection(level.getSectionIndex(sy << 4)).getStates()));
                    }
                }
                return new CapturedMapGeometry(definition, sections);
            });
            var accounting = new NavigationAccounting();
            var beforeCompile = PerformanceRegistry.shared.snapshot().execution().get(PerformanceStage.NAVIGATION_COMPILE);
            long compileStarted = System.nanoTime();
            try (var source = compile(geometry, fixture.root());
                 var worker = new WorldIoExecutor("physical-navigation-benchmark", 4)) {
                double prepareAndOpenMs = (System.nanoTime() - compileStarted) / 1_000_000.0;
                var before = PerformanceRegistry.shared.snapshot();
                var transfer = new NavigationTransferData(source, worker, accounting);
                var mounted = world.computeOnServer(server -> mount(server, id, fixture, paths, transfer));
                try {
                    try {
                        test.waitFor(client -> {
                            var context = ClientSpatialState.context();
                            return context != null && context.id().equals(mounted.context())
                                && client.player.position().distanceTo(fixture.start()) < .25;
                        }, FIRST_DRAW_TIMEOUT_TICKS);
                        faceCourse(test);
                        test.waitFor(client -> {
                            var route = renderedGuidance();
                            var renderer = NavigationSurfaceRenderer.diagnostics();
                            return route != null && route.target().contextId().equals(mounted.context())
                                && renderer.route().equals("visible") && renderer.drawRanges() >= 1
                                && PerformanceRegistry.shared.snapshot().wall().get(PerformanceStage.NAVIGATION_FIRST_DRAW).count()
                                    > before.wall().get(PerformanceStage.NAVIGATION_FIRST_DRAW).count();
                        }, FIRST_DRAW_TIMEOUT_TICKS);
                    } catch (AssertionError failure) {
                        var clientState = test.computeOnClient(client -> {
                            var player = client.player;
                            return "player=" + (player == null ? null : player.position())
                                + ", grounded=" + (player != null && player.onGround())
                                + ", context=" + ClientSpatialState.context() + ", target=" + ClientSpatialState.target()
                                + ", " + benchmarkState(before);
                        });
                        var serverPose = world.computeOnServer(server -> server.getPlayerList().getPlayer(id).position());
                        throw new AssertionError(course + " " + graphics
                            + " failed before first draw, expectedStart=" + fixture.start()
                            + ", serverPose=" + serverPose + ", " + clientState, failure);
                    }
                    var after = PerformanceRegistry.shared.snapshot();
                    if (after.wall().get(PerformanceStage.NAVIGATION_MAP_PRELOAD).count()
                            != before.wall().get(PerformanceStage.NAVIGATION_MAP_PRELOAD).count())
                        throw new AssertionError("Cold physical benchmark completed whole-map preload");
                    long requests = after.counters().get(PerformanceCounter.NAVIGATION_PHYSICAL_PAGE_REQUESTS)
                        - before.counters().get(PerformanceCounter.NAVIGATION_PHYSICAL_PAGE_REQUESTS);
                    if (requests == 0) throw new AssertionError("Cold physical benchmark did not request physical pages");
                    var route = test.computeOnClient(client -> renderedGuidance().route());
                    var endpoint = route.waypoints().getLast();
                    if (!region(fixture.goal()).target().contains(endpoint.x, endpoint.y, endpoint.z))
                        throw new AssertionError("Wrong endpoint for " + course + ": " + endpoint);
                    if (course.surface() == Surface.GAP && !route.segments().contains(TraversalType.JUMP))
                        throw new AssertionError("The route crossed the gaps without a compiled jump");
                    int courseSections = SectionPos.blockToSectionCoord(COURSE_X + course.length() + 2)
                        - SectionPos.blockToSectionCoord(COURSE_X + 2) + 1;
                    int visibleSections = test.computeOnClient(client -> {
                        int count = 0;
                        for (int offset = 2; offset <= course.length() + 2; offset += 16) {
                            if (client.levelRenderer.isSectionCompiledAndVisible(BlockPos.containing(course.surface().position(offset)), 1))
                                count++;
                        }
                        return count;
                    });
                    double compileMs = elapsedMs(beforeCompile, before.execution().get(PerformanceStage.NAVIGATION_COMPILE));
                    Veiled.LOGGER.info("Physical navigation scenario course={} graphics={} profile={} format={} artifact={} compileMs={} prepareAndOpenMs={} "
                            + "waypoints={} compiledVisibleSectionsAtFirstDraw={}/{}",
                        course, graphics, source.metadata().movementProfile(), source.metadata().formatVersion(),
                        source.metadata().contentHash(), compileMs, prepareAndOpenMs,
                        route.waypoints().size(), visibleSections, courseSections);
                    logTimings(course, source.metadata().encodedBytes(), requests, before, after);
                    var approach = course.surface().position(course.length() - 2);
                    world.runOnServer(server -> {
                        var player = server.getPlayerList().getPlayer(id);
                        MinecraftPlayerAdapter.teleport(player, player.level(), region(approach));
                    });
                    test.waitFor(client -> client.player.position().distanceTo(approach) < .25, FIRST_DRAW_TIMEOUT_TICKS);
                    faceCourse(test);
                    test.waitFor(client -> NavigationSurfaceRenderer.diagnostics().destination().equals("visible"), FIRST_DRAW_TIMEOUT_TICKS);
                    Veiled.LOGGER.info("Physical navigation destination course={} graphics={} renderer={}",
                        course, graphics, test.computeOnClient(client -> NavigationSurfaceRenderer.diagnostics()));
                } finally {
                    world.runOnServer(server -> unmount(server, id, mounted));
                }
            }
        }
    }

    private static NavigationSourceLease compile(CapturedMapGeometry geometry, Path root) throws IOException {
        var sourceDirectory = Files.createDirectories(root.resolve("source"));
        try (var database = H2SourceDatabase.create(sourceDirectory, 1)) {
            var repository = database.repository();
            var empty = repository.createMap(new UUID(0, 1));
            var changes = LegacySourceReader.destinations(geometry.definition()).stream()
                .<PathSourceRepository.Change>map(PathSourceRepository.Put::new).toList();
            var operation = new UUID(0, 2);
            var edit = new PathSourceRepository.Edit(empty, operation, new UUID(0, 3), changes);
            var attempt = repository.edit(edit, changes.size());
            if (!(attempt instanceof PathSourceRepository.Confirmed confirmed) || confirmed.cleanupFailure().isPresent())
                throw new IOException("Unable to initialize the physical benchmark source: " + attempt);
            var revision = confirmed.outcome().committed().orElseThrow();
            var store = new NavigationArtifactStore(root);
            var input = new NavigationCompileSource(revision, () -> repository.pin(revision), false);
            try (var artifact = store.prepare(geometry, input, CHECKPOINT)) {
                var metadata = artifact.metadata();
                var blob = new PublicationRepository.Blob(new PublicationRepository.Digest(metadata.contentHash()),
                    metadata.encodedBytes(), "application/vnd.veiled.navigation");
                PinnedNavigationIdentity identity;
                try (var pinned = repository.pin(revision)) {
                    identity = PinnedNavigationIdentity.capture(pinned, geometry.definition(), metadata.formatVersion(), CHECKPOINT);
                }
                var evidence = PublicationReceiptBinding.digest(artifact.receipt().compilationSemantics(), Long.toString(REVISION));
                var compatibility = NavigationValidationReceipt.publicationCompatibility(metadata.formatVersion(), metadata.movementProfile(), identity);
                var validated = new PublicationRepository.ValidatedArtifact(blob, compatibility, evidence);
                var receipt = PublicationReceiptBinding.receipt(operation, revision, PublicationReceiptBinding.digest(MAP),
                    PublicationRepository.ArtifactKind.NAVIGATION, validated);
                var published = new PublishedNavigationInput(identity, (checkpoint, reader) -> {
                    checkpoint.run();
                    try (var pinned = repository.pin(revision)) {
                        reader.read(pinned);
                    }
                }, receipt);
                store.save(MAP, REVISION, artifact);
                return store.loadPublishedSource(MAP, REVISION, published, CHECKPOINT, null);
            }
        } catch (SQLException failure) {
            throw new IOException("Unable to compile the physical benchmark artifact", failure);
        }
    }

    private static void logTimings(Course course, long artifactBytes, long requests, PerformanceSnapshot before, PerformanceSnapshot after) {
        var search = PerformanceStage.NAVIGATION_PHYSICAL_SEARCH_SLICE;
        var dependency = PerformanceStage.NAVIGATION_DEPENDENCY_WAIT;
        var page = PerformanceStage.NAVIGATION_PHYSICAL_PAGE;
        var artifact = PerformanceStage.NAVIGATION_ARTIFACT_READ;
        double firstRoute = latencySince(before, after, PerformanceStage.NAVIGATION_FIRST_ROUTE);
        double searchWall = latencySince(before, after, search);
        double searchExecution = elapsedMs(before.execution().get(search), after.execution().get(search));
        double searchQueue = elapsedMs(before.queueWait().get(search), after.queueWait().get(search));
        double dependencyWait = latencySince(before, after, dependency);
        double resubmitWait = latencySince(before, after, PerformanceStage.NAVIGATION_SEARCH_RESUBMIT_WAIT);
        var capture = PerformanceStage.NAVIGATION_OBSTACLE_CAPTURE;

        Veiled.LOGGER.info("Physical navigation cold course={} bytes={} firstRouteMs={} firstDrawMs={} "
                + "routeToDrawMs={} plannerSlices={} plannerExecutionMs={} plannerQueueMs={} plannerHandoffMs={} "
                + "dependencyWaitMs={} dependencyWaits={} resubmitWaitMs={} obstacleCaptureMs={} obstacleCaptures={} obstacleCacheHits={}",
            course, artifactBytes, firstRoute, latencySince(before, after, PerformanceStage.NAVIGATION_FIRST_DRAW),
            latencySince(before, after, PerformanceStage.NAVIGATION_ROUTE_DRAW_WAIT),
            after.wall().get(search).count() - before.wall().get(search).count(), searchExecution, searchQueue,
            searchWall - searchExecution - searchQueue, dependencyWait,
            after.wall().get(dependency).count() - before.wall().get(dependency).count(), resubmitWait,
            elapsedMs(before.execution().get(capture), after.execution().get(capture)),
            after.execution().get(capture).count() - before.execution().get(capture).count(),
            after.counters().get(PerformanceCounter.NAVIGATION_OBSTACLE_CACHE_HITS)
                - before.counters().get(PerformanceCounter.NAVIGATION_OBSTACLE_CACHE_HITS));

        Veiled.LOGGER.info("Physical navigation asset timings course={} physicalPageRequests={} "
                + "physicalPageFragments={} pageRetries={} completedPageRequests={} pageRequestWallSumMs={} "
                + "artifactReads={} artifactReadWallSumMs={} artifactReadExecutionSumMs={} artifactReadQueueSumMs={} "
                + "clientPageDecodeSumMs={} clientPageDecodeQueueSumMs={}",
            course, requests, after.counters().get(PerformanceCounter.NAVIGATION_PHYSICAL_PAGE_FRAGMENTS)
                - before.counters().get(PerformanceCounter.NAVIGATION_PHYSICAL_PAGE_FRAGMENTS),
            after.counters().get(PerformanceCounter.NAVIGATION_PAGE_TRANSFER_RETRIES)
                - before.counters().get(PerformanceCounter.NAVIGATION_PAGE_TRANSFER_RETRIES),
            after.wall().get(page).count() - before.wall().get(page).count(), latencySince(before, after, page),
            after.execution().get(artifact).count() - before.execution().get(artifact).count(),
            latencySince(before, after, artifact),
            elapsedMs(before.execution().get(artifact), after.execution().get(artifact)),
            elapsedMs(before.queueWait().get(artifact), after.queueWait().get(artifact)),
            elapsedMs(before.execution().get(page), after.execution().get(page)),
            elapsedMs(before.queueWait().get(page), after.queueWait().get(page)));
    }

    private static double elapsedMs(PerformanceSnapshot.Metric before, PerformanceSnapshot.Metric after) {
        return (after.totalNanos() - before.totalNanos()) / 1_000_000.0;
    }

    private static String benchmarkState(PerformanceSnapshot before) {
        var after = PerformanceRegistry.shared.snapshot();
        var route = renderedGuidance();
        return "status=" + ClientNavigationService.status()
            + ", routeWaypoints=" + (route == null ? 0 : route.route().waypoints().size())
            + ", firstRoutes=" + (after.wall().get(PerformanceStage.NAVIGATION_FIRST_ROUTE).count() - before.wall().get(PerformanceStage.NAVIGATION_FIRST_ROUTE).count())
            + ", firstRouteMs=" + latencySince(before, after, PerformanceStage.NAVIGATION_FIRST_ROUTE)
            + ", firstDrawMs=" + latencySince(before, after, PerformanceStage.NAVIGATION_FIRST_DRAW)
            + ", dependencyWaitMs=" + latencySince(before, after, PerformanceStage.NAVIGATION_DEPENDENCY_WAIT)
            + ", physicalPageRequests=" + (after.counters().get(PerformanceCounter.NAVIGATION_PHYSICAL_PAGE_REQUESTS) - before.counters().get(PerformanceCounter.NAVIGATION_PHYSICAL_PAGE_REQUESTS))
            + ", physicalPageFragments=" + (after.counters().get(PerformanceCounter.NAVIGATION_PHYSICAL_PAGE_FRAGMENTS) - before.counters().get(PerformanceCounter.NAVIGATION_PHYSICAL_PAGE_FRAGMENTS))
            + ", pageRetries=" + (after.counters().get(PerformanceCounter.NAVIGATION_PAGE_TRANSFER_RETRIES) - before.counters().get(PerformanceCounter.NAVIGATION_PAGE_TRANSFER_RETRIES))
            + ", renderer=" + NavigationSurfaceRenderer.diagnostics();
    }

    private static Fixture prepareTerrain(MinecraftServer server, ServerPlayer player, Course course) {
        var level = player.level();
        for (var pos : BlockPos.betweenClosed(COURSE_X, COURSE_Y - 2, COURSE_Z,
                COURSE_X + course.length() + 4, COURSE_Y + 4, COURSE_Z + 8)) {
            level.setBlockAndUpdate(pos, course.surface().block(pos));
        }
        return new Fixture(course.surface().position(2), course.surface().position(2 + course.length() / 2),
            course.surface().position(2 + course.length()), server.getWorldPath(LevelResource.ROOT).resolve(MAP));
    }
}
