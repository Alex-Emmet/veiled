package net.methanium.veiled.spatial;

import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.CHECKPOINT;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.MAP;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.REVISION;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.definition;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.faceCourse;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.readyPlayer;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.latencySince;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.mount;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.region;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.renderedGuidance;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.unmount;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.TestServerProperties;
import net.methanium.veiled.spatial.PagedNavigationClientGameTest.Fixture;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.navigation.ClientNavigationService;
import net.methanium.veiled.client.navigation.NavigationGraphReceiver;
import net.methanium.veiled.client.navigation.NavigationSurfaceRenderer;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceSnapshot;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.navigation.compilation.CapturedMapGeometry;
import net.methanium.veiled.infrastructure.navigation.compilation.ShardedPhysicalCompiler;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
final class RoughPhysicalNavigationBenchmark {
    private static final int FIRST_DRAW_TIMEOUT_TICKS = 600;

    private RoughPhysicalNavigationBenchmark() {}

    static void run(ClientGameTestContext test, int sample) throws IOException {
        try (var world = test.worldBuilder().createServer(TestServerProperties.ephemeralPort()); var connection = world.connect()) {
            UUID id = readyPlayer(test);
            var fixture = world.computeOnServer(server -> prepareRoughTerrain(server, server.getPlayerList().getPlayer(id)));
            var paths = PathNetworkDefinition.EMPTY;
            var definition = definition(fixture, paths);
            var geometry = world.computeOnServer(server -> {
                var level = server.getPlayerList().getPlayer(id).level();
                var sections = new HashMap<Long, AcousticSectionSnapshot>();
                int y = (int) fixture.start().y;
                for (int x = (int) fixture.start().x - 2; x <= fixture.goal().x + 2; x += 16) {
                    for (int z = (int) fixture.start().z - 4; z <= fixture.start().z + 12; z += 16) {
                        var chunk = level.getChunk(x >> 4, z >> 4);
                        for (int sy = (y - 1) >> 4; sy <= (y + 4) >> 4; sy++) {
                            sections.put(SectionPos.asLong(x >> 4, sy, z >> 4),
                                new AcousticSectionSnapshot(chunk.getSection(level.getSectionIndex(sy << 4)).getStates()));
                        }
                    }
                }
                return new CapturedMapGeometry(definition, sections);
            });
            var store = new NavigationArtifactStore(fixture.root());
            var artifactPath = store.path(MAP, REVISION);
            java.nio.file.Files.createDirectories(artifactPath.getParent());
            var identity = ShardedPhysicalCompiler.compile(geometry, artifactPath, CHECKPOINT);
            var input = new NavigationValidationInput(List.of(region(fixture.start()), region(fixture.goal())), paths);
            PagedNavigationFile.sealShardedPaths(artifactPath, identity, REVISION, input, ignored -> List.of(), CHECKPOINT);
            var accounting = new NavigationAccounting();
            try (var worker = new WorldIoExecutor("physical-navigation-benchmark", 4);
                 var source = store.loadSource(MAP, REVISION, input, accounting, CHECKPOINT, null)) {
                var before = PerformanceRegistry.shared.snapshot();
                var mounted = world.computeOnServer(server -> mount(server, id, fixture, paths,
                    new NavigationTransferData(source, worker, accounting)));
                try {
                    try {
                        test.waitFor(client -> {
                            if (ClientSpatialState.context() == null || !ClientSpatialState.context().id().equals(mounted.context())) return false;
                            return stopBenchmarkPreload();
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
                        throw new AssertionError("Physical navigation cold sample=" + sample
                            + " failed before first draw, timeout=600 ticks, nominally 30 seconds, expectedStart=" + fixture.start()
                            + ", serverPose=" + serverPose + ", " + clientState, failure);
                    }
                    var after = PerformanceRegistry.shared.snapshot();
                    if (after.wall().get(PerformanceStage.NAVIGATION_MAP_PRELOAD).count()
                            != before.wall().get(PerformanceStage.NAVIGATION_MAP_PRELOAD).count())
                        throw new AssertionError("Cold physical benchmark completed whole-map preload");
                    long requests = after.counters().get(PerformanceCounter.NAVIGATION_PHYSICAL_PAGE_REQUESTS)
                        - before.counters().get(PerformanceCounter.NAVIGATION_PHYSICAL_PAGE_REQUESTS);
                    if (requests == 0) throw new AssertionError("Cold physical benchmark did not request physical pages");
                    logTimings(sample, source.metadata().encodedBytes(), requests, before, after);
                } finally {
                    world.runOnServer(server -> unmount(server, id, mounted));
                }
            }
        }
    }

    private static void logTimings(int sample, long artifactBytes, long requests, PerformanceSnapshot before, PerformanceSnapshot after) {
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

        Veiled.LOGGER.info("Physical navigation 50-block rough course cold sample={} bytes={} firstRouteMs={} firstDrawMs={} "
                + "routeToDrawMs={} plannerSlices={} plannerExecutionMs={} plannerQueueMs={} plannerHandoffMs={} "
                + "dependencyWaitMs={} dependencyWaits={} resubmitWaitMs={} otherRouteMs={}",
            sample, artifactBytes, firstRoute, latencySince(before, after, PerformanceStage.NAVIGATION_FIRST_DRAW),
            latencySince(before, after, PerformanceStage.NAVIGATION_ROUTE_DRAW_WAIT),
            after.wall().get(search).count() - before.wall().get(search).count(), searchExecution, searchQueue,
            searchWall - searchExecution - searchQueue, dependencyWait,
            after.wall().get(dependency).count() - before.wall().get(dependency).count(), resubmitWait,
            firstRoute - searchWall - dependencyWait - resubmitWait);

        Veiled.LOGGER.info("Physical navigation 50-block rough course asset timings sample={} physicalPageRequests={} "
                + "physicalPageFragments={} pageRetries={} completedPageRequests={} pageRequestWallSumMs={} "
                + "artifactReads={} artifactReadExecutionSumMs={} clientPageDecodeSumMs={} clientPageDecodeQueueSumMs={}",
            sample, requests, after.counters().get(PerformanceCounter.NAVIGATION_PHYSICAL_PAGE_FRAGMENTS)
                - before.counters().get(PerformanceCounter.NAVIGATION_PHYSICAL_PAGE_FRAGMENTS),
            after.counters().get(PerformanceCounter.NAVIGATION_PAGE_TRANSFER_RETRIES)
                - before.counters().get(PerformanceCounter.NAVIGATION_PAGE_TRANSFER_RETRIES),
            after.wall().get(page).count() - before.wall().get(page).count(), latencySince(before, after, page),
            after.execution().get(artifact).count() - before.execution().get(artifact).count(),
            elapsedMs(before.execution().get(artifact), after.execution().get(artifact)),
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

    private static boolean stopBenchmarkPreload() {
        try {
            var pagesField = NavigationGraphReceiver.class.getDeclaredField("pageTransfers");
            pagesField.setAccessible(true);
            var pages = pagesField.get(null);
            if (pages == null) return false;
            var preloadField = pages.getClass().getDeclaredField("preload");
            preloadField.setAccessible(true);
            var preload = preloadField.get(pages);
            var preloaded = preload.getClass().getDeclaredMethod("preloaded");
            preloaded.setAccessible(true);
            if ((boolean) preloaded.invoke(preload)) throw new AssertionError("Cold physical benchmark hit a whole-map cache");
            var retire = preload.getClass().getDeclaredMethod("retire");
            retire.setAccessible(true);
            retire.invoke(preload);
            return true;
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static Fixture prepareRoughTerrain(MinecraftServer server, ServerPlayer player) {
        var level = player.level();
        int x = (UUID.randomUUID().hashCode() & 0xfffff) * 16;
        int z = player.blockPosition().getZ() & ~15;
        int y = 97;
        for (var pos : BlockPos.betweenClosed(x, y - 1, z, x + 54, y + 4, z + 8)) {
            int rise = (pos.getX() - x) / 4 % 2;
            level.setBlockAndUpdate(pos, pos.getY() < y + rise ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState());
        }
        var start = new Vec3(x + 2.5, y, z + 4.5);
        var goal = new Vec3(x + 52.5, y + 1, z + 4.5);
        return new Fixture(start, start.add(25, 0, 0), goal, server.getWorldPath(LevelResource.ROOT).resolve(MAP));
    }

}
