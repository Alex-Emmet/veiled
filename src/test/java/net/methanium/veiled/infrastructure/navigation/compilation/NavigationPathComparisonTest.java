package net.methanium.veiled.infrastructure.navigation.compilation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticClassifierTest;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBoundaryClearance;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageCache;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.PathJourneyPlanner;
import net.methanium.veiled.infrastructure.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.search.NavigationSearchResult;
import net.methanium.veiled.infrastructure.navigation.search.PagedNavigationPlanner;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.server.runtime.AssetSendScheduler;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.PolygonArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NavigationPathComparisonTest {
    private static final Runnable CHECKPOINT = () -> {};
    private static final Vec3 ORIGIN = new Vec3(4.5, 5, 7.5);
    private static final PositionRegion TARGET = new PositionRegion(
        new PositionTarget(new PositionAnchor(58.5, 5, 8.5, 0, 0), .3, .25));
    private static final PolygonArea AREA = new PolygonArea(List.of(
        new MapPoint(1, 3), new MapPoint(63, 3), new MapPoint(63, 13), new MapPoint(1, 13)));
    private static final NavigationObstacles OBSTACLES = new NavigationObstacles(List.of(new AABB(1, 4, 3, 63, 5, 13)));
    private static final NavigationSeedGeometry SEED = new NavigationSeedGeometry(OBSTACLES,
        Set.of(), Set.of(), Set.of(), Set.of(ChunkPos.pack(0, 0), ChunkPos.pack(1, 0), ChunkPos.pack(2, 0), ChunkPos.pack(3, 0)));
    private static final int SLICE = 512;

    @BeforeAll static void bootstrap() {
        AcousticClassifierTest.loadActualClassificationTags();
    }

    @Test void comparesEquivalentRequestsWithColdAndWarmAssets(@TempDir Path root) throws Exception {
        var palette = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) palette.set(x, 4, z, Blocks.STONE.defaultBlockState());
        var section = new AcousticSectionSnapshot(palette);
        var terrain = new HashMap<Long, AcousticSectionSnapshot>();
        for (int x = 0; x < 4; x++) terrain.put(SectionPos.asLong(x, 0, 0), section);
        compare(root.resolve("physical"), terrain, PathNetworkDefinition.EMPTY);
        compare(root.resolve("authored"), terrain, road());
    }

    private static void compare(Path root, Map<Long, AcousticSectionSnapshot> terrain, PathNetworkDefinition paths) throws Exception {
        boolean hasRoad = !paths.points().isEmpty();
        String label = hasRoad ? "authored" : "physical";
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "comparison", "Comparison", "comparison", AREA,
            new VerticalPlayBounds(0, 12), TARGET, List.of(), List.of(), GameConfigs.standard(), 1, null,
            null, 1, MapKind.MATCH, SpatialMetadata.EMPTY, null, paths);
        var store = new NavigationArtifactStore(root);
        var checkpoints = new java.util.concurrent.atomic.AtomicLong();
        long start = System.nanoTime();
        try (var artifact = store.prepare(new CapturedMapGeometry(map, terrain), checkpoints::incrementAndGet)) {
            store.save("comparison", 1, artifact);
        }
        var path = store.path("comparison", 1);
        System.out.printf("comparison=%s publicationMs=%.3f checkpoints=%d artifactBytes=%d%n",
            label, millis(System.nanoTime() - start), checkpoints.get(), Files.size(path));

        try (var file = PagedNavigationFile.open(path, CHECKPOINT); var baseline = new Cache(file, false);
                var cache = new Cache(file, true)) {
            var reference = route(baseline, hasRoad);
            System.out.printf("comparison=%s cache=unbatched pages=%d transferBytes=%d%n", label, baseline.pageRequests, baseline.transferBytes);
            for (var temperature : List.of("cold", "warm")) {
                cache.resetCounters();
                var measurement = route(cache, hasRoad);
                var result = measurement.route().waypoints().getLast();
                assertTrue(TARGET.target().contains(result.x, result.y, result.z));
                assertEquals(reference.route(), measurement.route());
                if (temperature.equals("warm")) assertEquals(0, cache.transferBytes);
                else {
                    assertTrue(cache.pageRequests < baseline.pageRequests);
                    assertTrue(cache.transferBytes < baseline.transferBytes);
                }
                var usage = cache.accounting.usage();
                System.out.printf("comparison=%s cache=%s routeMs=%.3f slices=%d pages=%d pageLookups=%d catalogue=%d chunks=%d "
                        + "transferBytes=%d largestTransfer=%d graphUnits=%d pathUnits=%d peakPlannerUnits=%d fallback=%s%n",
                    label, temperature, measurement.milliseconds(), measurement.slices(), cache.pageRequests, cache.pageLookups,
                    cache.catalogueRequests, cache.chunkRequests, cache.transferBytes, cache.largestTransfer, usage.graphUnits(),
                    usage.pathUnits(), measurement.peakPlannerUnits(), measurement.fallback());
            }
        }
    }

    private record Measurement(NavigationRoute route, String fallback, int slices, long peakPlannerUnits, double milliseconds) {}

    private static Measurement route(Cache cache, boolean hasRoad) throws IOException {
        var boundary = NavigationBoundaryClearance.compile(AREA);
        var journey = new PathJourneyPlanner(cache, cache, TARGET, ORIGIN, false, SEED,
            boundary, Set.of());
        long started = System.nanoTime();
        long peakUnits = 0;
        String fallback;
        try {
            for (int slice = 1; slice <= 10_000; slice++) {
                var state = journey.advance(SLICE, null);
                peakUnits = Math.max(peakUnits, journey.retainedUnits());
                switch (state) {
                    case PathJourneyPlanner.Result.Ready(var window) -> {
                        assertTrue(hasRoad && window.last());
                        return new Measurement(window.route(), "none", slice, peakUnits, millis(System.nanoTime() - started));
                    }
                    case PathJourneyPlanner.Result.AwaitingPhysical(var pages) -> cache.requestPages(pages);
                    case PathJourneyPlanner.Result.AwaitingPaths(var assets) -> cache.requestPaths(assets);
                    case PathJourneyPlanner.Result.Incomplete ignored -> {}
                    case PathJourneyPlanner.Result.ResourceUnavailable ignored -> throw new AssertionError("Authored journey storage unavailable");
                    case PathJourneyPlanner.Result.NotApplicable(var reason) -> {
                        assertEquals(PathJourneyPlanner.FallbackReason.EMPTY_NETWORK, reason);
                        assertTrue(!hasRoad);
                        return physical(cache, boundary, started, reason.name(), slice);
                    }
                }
            }
            throw new AssertionError("Authored route exceeded comparison work limit");
        } finally {
            journey.retire().join();
        }
    }

    private static Measurement physical(Cache cache, net.methanium.veiled.position.boundary.CompiledMovementPlan boundary,
            long started, String fallback, int priorSlices) throws IOException {
        long peakUnits = 0;
        try (var planner = new PagedNavigationPlanner(cache, TARGET, ORIGIN, false, OBSTACLES, boundary, Set.of())) {
            for (int slice = 1; slice <= 10_000; slice++) {
                var state = planner.search(SLICE);
                peakUnits = Math.max(peakUnits, planner.retainedUnits());
                switch (state) {
                    case NavigationSearchResult.Found found ->
                        { return new Measurement(found.route(), fallback, priorSlices + slice, peakUnits, millis(System.nanoTime() - started)); }
                    case NavigationSearchResult.AwaitingPages(var pages) -> cache.requestPages(pages);
                    case NavigationSearchResult.Incomplete ignored -> {}
                    default -> throw new AssertionError("Physical route failed: " + state);
                }
            }
            throw new AssertionError("Physical route exceeded comparison work limit");
        }
    }

    private static PathNetworkDefinition road() {
        var points = new ArrayList<PathPoint>();
        var links = new ArrayList<PathLink>();
        for (int x : new int[] {5, 17, 29, 41, 53, 58}) {
            var point = new PathPoint(new UUID(0, x), x + .5, 5, 8.5);
            if (!points.isEmpty()) links.add(new PathLink(new UUID(1, x), points.getLast().id(), point.id(), PathLink.Direction.BOTH));
            points.add(point);
        }
        return new PathNetworkDefinition(points, links);
    }

    private static double millis(long nanos) { return nanos / 1_000_000.0; }

    private static final class Cache extends PagedRoadTestAssets implements NavigationGraphAccess.Sharded, AutoCloseable {
        final NavigationAccounting accounting = new NavigationAccounting();
        final NavigationPageCache pages = new NavigationPageCache();
        final boolean batched;
        final Map<RoadAssetKey, RoadIndex.Page> roads = new HashMap<>();
        final List<NavigationAccounting.Charge> pathCharges = new ArrayList<>();
        final PagedNavigationFile file;
        final byte[] header;
        final boolean present;
        long pageRequests, pageLookups, catalogueRequests, chunkRequests, transferBytes, largestTransfer;

        Cache(PagedNavigationFile file, boolean batched) throws IOException {
            this.file = file;
            this.batched = batched;
            header = file.header();
            present = PagedNavigationFile.hasPaths(header);
        }

        @Override public NavigationArtifactIdentity identity() { return file.identity(); }
        @Override public boolean hasCatalogue() { return present; }
        @Override public Asset<RoadIndex.Page> page(RoadAssetKey key) { return asset(roads.get(key)); }

        @Override public NavigationPageLookup acquire(ShardedNavigationPage.Key key) {
            pageLookups++;
            return pages.acquire(key);
        }

        void requestPages(Set<ShardedNavigationPage.Key> ids) throws IOException {
            int budget = NavigationTransferData.FRAGMENT_BYTES * AssetSendScheduler.MAX_PEER_PER_TICK;
            for (var id : ids.stream().sorted().toList()) {
                if (pages.contains(id)) continue;
                pageRequests++;
                byte[] bytes = transfer(batched ? file.transferBatch(id, budget, CHECKPOINT) : file.transfer(id, CHECKPOINT));
                var received = PagedNavigationFile.receiveBatch(header, id, bytes, CHECKPOINT);
                for (var page : received.reversed()) pages.put(page.page() == null ? id : page.page().key(), page.lookup(accounting));
            }
        }

        void requestPaths(Set<PathAssetKey> keys) throws IOException {
            for (var key : keys) {
                var road = (RoadAssetKey) key;
                if (roads.containsKey(road)) continue;
                byte[] bytes = transfer(file.transferPath(key, CHECKPOINT));
                var page = PagedNavigationFile.receiveRoad(header, road, bytes, CHECKPOINT);
                roads.put(road, page);
                if (page instanceof RoadIndex.Geometry geometry) {
                    chunkRequests++;
                    retain(geometry.pieces().stream().mapToLong(piece -> 1L + piece.passage().size() + piece.portals().size()).sum());
                } else {
                    catalogueRequests++;
                    retain(1);
                }
            }
        }

        void resetCounters() {
            pageRequests = pageLookups = catalogueRequests = chunkRequests = transferBytes = largestTransfer = 0;
        }

        private byte[] transfer(byte[] bytes) {
            transferBytes += bytes.length;
            largestTransfer = Math.max(largestTransfer, bytes.length);
            return bytes;
        }

        private void retain(long units) {
            pathCharges.add(accounting.retain(NavigationAccounting.Kind.PATH_UNITS, units));
        }

        private static <T> Asset<T> asset(T value) {
            return value == null ? new Asset.Missing<>() : new Asset.Available<>(value);
        }

        @Override public void close() {
            pages.close();
            pathCharges.forEach(NavigationAccounting.Charge::close);
        }
    }
}
