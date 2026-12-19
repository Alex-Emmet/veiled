package net.methanium.veiled.infrastructure.navigation.compilation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.path.PathJourneyPlanner;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationBatchHistory;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationSettings;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.search.NavigationSearchResult;
import net.methanium.veiled.infrastructure.navigation.search.PagedNavigationPlanner;
import net.methanium.veiled.infrastructure.navigation.search.PagedRouteResult;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindow;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.methanium.veiled.infrastructure.persistence.h2.H2SourceDatabase;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.PolygonArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.PathSourceRepository;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.methanium.veiled.server.runtime.AssetSendScheduler;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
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
        var terrain = flatTerrain();
        compare(root.resolve("physical"), terrain, PathNetworkDefinition.EMPTY);
        compare(root.resolve("authored"), terrain, road(5, 17, 29, 41, 53, 58));
    }

    @Test void measuresFiftyBlocksOfRoughTerrain(@TempDir Path root) throws Exception {
        var terrain = new HashMap<Long, AcousticSectionSnapshot>();
        var obstacles = new ArrayList<AABB>();
        obstacles.add(new AABB(1, 4, 3, 63, 5, 13));
        var chunks = new HashSet<Long>();
        for (int chunk = 0; chunk < 4; chunk++) {
            var palette = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
            for (int x = 0; x < 16; x++) {
                int worldX = chunk * 16 + x;
                for (int z = 0; z < 16; z++) {
                    palette.set(x, 4, z, Blocks.STONE.defaultBlockState());
                    if (worldX % 11 == 0 || worldX % 11 == 2)
                        palette.set(x, 5, z, Blocks.OAK_SLAB.defaultBlockState());
                    if (worldX % 11 == 1) palette.set(x, 5, z, Blocks.STONE.defaultBlockState());
                }
                if (worldX % 11 <= 2)
                    obstacles.add(new AABB(worldX, 5, 3, worldX + 1, worldX % 11 == 1 ? 6 : 5.5, 13));
            }
            terrain.put(SectionPos.asLong(chunk, 0, 0), new AcousticSectionSnapshot(palette));
            chunks.add(ChunkPos.pack(chunk, 0));
        }
        var start = new Vec3(4.5, 5, 8.5);
        var target = new PositionRegion(new PositionTarget(new PositionAnchor(54.5, 5, 8.5, 0, 0), .3, .25));
        var seed = new NavigationSeedGeometry(new NavigationObstacles(obstacles), Set.of(), Set.of(), Set.of(), chunks);
        var boundary = NavigationBoundaryClearance.compile(AREA);
        var roads = road(4, 14, 25, 36, 47, 54);

        for (boolean authored : new boolean[] {false, true}) {
            String label = authored ? "authored" : "physical";
            var destination = new UUID(2, 1);
            var region = authored ? new PositionRegion(target.target(), destination) : target;
            var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "rough", "Rough", "rough", AREA,
                new VerticalPlayBounds(0, 12), target, List.of(), List.of(), GameConfigs.standard(), 1, null,
                null, 1, MapKind.MATCH, SpatialMetadata.EMPTY, null, PathNetworkDefinition.EMPTY);
            var store = new NavigationArtifactStore(root.resolve(label));
            var captured = new CapturedMapGeometry(map, terrain);
            if (authored) {
                publishAuthored(root, store, captured, "rough", region, roads);
            } else {
                try (var artifact = store.prepare(captured, CHECKPOINT)) {
                    store.save("rough", 1, artifact);
                }
            }

            try (var file = PagedNavigationFile.open(store.path("rough", 1), CHECKPOINT)) {
                double originalCost = 0;
                var timings = new LinkedHashMap<String, List<Double>>();
                for (int i = 0; i < 24; i++) {
                    var modes = authored ? List.of(true) : i % 2 == 0 ? List.of(false, true) : List.of(true, false);
                    for (boolean grouped : modes) {
                        try (var cache = new NavigationComparisonCache(file, true, new NavigationBatchHistory(), grouped)) {
                            for (boolean cached : List.of(false, true)) {
                                cache.resetCounters();
                                long before = System.nanoTime();
                                var measurement = authored ? route(cache, true, start, region, seed, boundary)
                                    : physical(cache, boundary, before, "none", 0, true, start, target, seed);
                                var end = measurement.route().waypoints().getLast();
                                assertTrue(target.target().contains(end.x, end.y, end.z));
                                assertTrue(measurement.route().waypoints().stream().anyMatch(point -> point.y >= 5.5));
                                if (!grouped && !cached) {
                                    originalCost = walkingCost(measurement.route());
                                }
                                if (!authored && grouped) {
                                    assertEquals(originalCost, walkingCost(measurement.route()), 1e-8);
                                }
                                if (cached) assertEquals(0, cache.transferBytes);
                                String sample = (authored ? "" : grouped ? "grouped-" : "singleton-") + (cached ? "warm" : "cold");
                                if (i >= 4) timings.computeIfAbsent(sample, ignored -> new ArrayList<>()).add(measurement.milliseconds());
                                if (i == 23) System.out.printf(
                                    "rough50=%s cache=%s slices=%d physicalRequests=%d roadRequests=%d bytes=%d fragments=%d%n",
                                    label, sample, measurement.slices(), cache.pageRequests,
                                    cache.catalogueRequests + cache.chunkRequests, cache.transferBytes, cache.transferFragments);
                            }
                        }
                    }
                }
                timings.forEach((mode, samples) -> report(label, mode, samples));
            }
        }
    }

    @Test void benchmarksWindingCourses(@TempDir Path root) throws Exception {
        for (int length : List.of(20, 50, 150)) {
            var course = WindingNavigationCourse.create(length);
            var destination = new UUID(2, 1);
            var region = new PositionRegion(course.target().target(), destination);
            var boundary = NavigationBoundaryClearance.compile(course.area());
            var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "winding", "Winding", "winding", course.area(),
                new VerticalPlayBounds(0, 12), course.target(), List.of(), List.of(), GameConfigs.standard(), 1, null,
                null, 1, MapKind.MATCH, SpatialMetadata.EMPTY, null, PathNetworkDefinition.EMPTY);
            Path dir = Files.createDirectory(root.resolve(Integer.toString(length)));
            var store = new NavigationArtifactStore(dir.resolve("artifact"));
            publishAuthored(dir, store, new CapturedMapGeometry(map, course.terrain()), "winding", region, course.road());
            try (var file = PagedNavigationFile.open(store.path("winding", 1), CHECKPOINT)) {
                var modes = List.of("physical", "authored", "near-marker", "near-interior");
                var origins = List.of(course, course, course.from(course.start().add(0, 0, 1)),
                    course.from(course.start().add(4, .5, 1)));
                var timings = new LinkedHashMap<String, List<WindingNavigationCourse.Sample>>();
                for (int i = 0; i < 72; i++) {
                    for (var mode : i % 2 == 0 ? modes : modes.reversed()) {
                        try (var cache = new NavigationComparisonCache(file, true, new NavigationBatchHistory(), true)) {
                            for (String cacheState : List.of("cold", "repeat")) {
                                cache.resetCounters();
                                var sample = measureWinding(cache, origins.get(modes.indexOf(mode)), region, boundary, mode);
                                if (cacheState.equals("repeat") && (mode.equals("physical") || mode.equals("authored")))
                                    assertEquals(0, sample.bytes(), length + " " + mode);
                                if (i >= 12) timings.computeIfAbsent(mode + "-" + cacheState, ignored -> new ArrayList<>()).add(sample);
                            }
                        }
                    }
                }
                timings.forEach((mode, samples) -> WindingNavigationCourse.report(length, mode, samples));
            }
        }
    }

    @Test void routesThroughAnotherDestinationsMarkerAndRegion(@TempDir Path root) throws Exception {
        var terrain = flatTerrain();
        var road = road(5, 17, 29, 41, 53, 58);
        var house = new PositionRegion(new PositionTarget(new PositionAnchor(29.5, 5, 8.5, 0, 0), 3, .25), new UUID(5, 1));
        var target = new PositionRegion(TARGET.target(), new UUID(2, 1));
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "through", "Through", "through", AREA,
            new VerticalPlayBounds(0, 12), TARGET, List.of(), List.of(), GameConfigs.standard(), 1, null,
            null, 1, MapKind.MATCH, SpatialMetadata.EMPTY, null, PathNetworkDefinition.EMPTY);
        for (boolean explicit : List.of(true, false)) {
            var dir = Files.createDirectory(root.resolve(Boolean.toString(explicit)));
            var store = new NavigationArtifactStore(dir.resolve("artifact"));
            try (var database = H2SourceDatabase.create(Files.createDirectory(dir.resolve("source")), 1)) {
                var repository = database.repository();
                var head = repository.createMap(new UUID(2, 2));
                var changes = roadChanges(road);
                changes.add(new PathSourceRepository.Put(new PathSourceRepository.Destination(target.objectId(),
                    PathSourceRepository.DestinationKind.SPAWN, new PositionRegion(target.target()))));
                changes.add(new PathSourceRepository.Put(new PathSourceRepository.Destination(house.objectId(),
                    PathSourceRepository.DestinationKind.HOME, new PositionRegion(house.target()))));
                if (explicit) {
                    changes.add(new PathSourceRepository.Put(
                        new PathSourceRepository.Policy(target.objectId(), PathSourceRepository.Configuration.EXPLICIT)));
                    changes.add(new PathSourceRepository.Put(
                        new PathSourceRepository.Approach(new UUID(3, 1), target.objectId(), road.points().getLast().id())));
                    changes.add(new PathSourceRepository.Put(
                        new PathSourceRepository.Policy(house.objectId(), PathSourceRepository.Configuration.EXPLICIT)));
                    changes.add(new PathSourceRepository.Put(
                        new PathSourceRepository.Approach(new UUID(3, 2), house.objectId(), road.points().get(2).id())));
                }
                var source = compileSource(repository, head, changes);
                try (var artifact = store.prepare(new CapturedMapGeometry(map, terrain), source, CHECKPOINT)) {
                    store.save("through", 1, artifact);
                }
            }
            try (var file = PagedNavigationFile.open(store.path("through", 1), CHECKPOINT); var cache = new NavigationComparisonCache(file, true)) {
                var measurement = route(cache, true, ORIGIN, target, SEED, NavigationBoundaryClearance.compile(AREA));
                var waypoints = measurement.route().waypoints();
                var end = waypoints.getLast();
                assertTrue(target.target().contains(end.x, end.y, end.z), waypoints::toString);
                assertTrue(waypoints.stream().anyMatch(point -> house.target().contains(point.x, point.y, point.z)));
            }
        }
    }

    private static Map<Long, AcousticSectionSnapshot> flatTerrain() {
        var palette = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) palette.set(x, 4, z, Blocks.STONE.defaultBlockState());
        var section = new AcousticSectionSnapshot(palette);
        var terrain = new HashMap<Long, AcousticSectionSnapshot>();
        for (int x = 0; x < 4; x++) terrain.put(SectionPos.asLong(x, 0, 0), section);
        return terrain;
    }

    private static void publishAuthored(Path root, NavigationArtifactStore store, CapturedMapGeometry captured,
            String slug, PositionRegion region, PathNetworkDefinition road) throws Exception {
        try (var database = H2SourceDatabase.create(Files.createDirectory(root.resolve("source")), 1)) {
            var repository = database.repository();
            var head = repository.createMap(new UUID(2, 2));
            var destination = region.objectId();
            var changes = roadChanges(road);
            changes.add(new PathSourceRepository.Put(new PathSourceRepository.Destination(destination,
                PathSourceRepository.DestinationKind.SPAWN, new PositionRegion(region.target()))));
            changes.add(new PathSourceRepository.Put(
                new PathSourceRepository.Policy(destination, PathSourceRepository.Configuration.EXPLICIT)));
            changes.add(new PathSourceRepository.Put(
                new PathSourceRepository.Approach(new UUID(3, 1), destination, road.points().getLast().id())));
            var source = compileSource(repository, head, changes);
            try (var artifact = store.prepare(captured, source, CHECKPOINT)) {
                store.save(slug, 1, artifact);
            }
        }
    }

    private static List<PathSourceRepository.Change> roadChanges(PathNetworkDefinition road) {
        var changes = new ArrayList<PathSourceRepository.Change>();
        for (var point : road.points()) changes.add(new PathSourceRepository.Put(new PathSourceRepository.Point(point)));
        for (var link : road.links()) changes.add(new PathSourceRepository.Put(new PathSourceRepository.Link(link)));
        return changes;
    }

    private static NavigationCompileSource compileSource(PathSourceRepository repository, PathSourceRepository.Revision head,
            List<PathSourceRepository.Change> changes) {
        var edited = (PathSourceRepository.Confirmed) repository.edit(
            new PathSourceRepository.Edit(head, new UUID(4, 1), new UUID(4, 2), changes), 128);
        var revision = edited.outcome().committed().orElseThrow();
        return new NavigationCompileSource(revision, () -> repository.pin(revision), false);
    }

    private static WindingNavigationCourse.Sample measureWinding(NavigationComparisonCache cache, WindingNavigationCourse course, PositionRegion region,
            CompiledMovementPlan boundary, String mode) throws IOException {
        boolean authored = !mode.equals("physical");
        int budget = NavigationSettings.defaults().maxVisitedNodes();
        var roadStages = authored ? WindingNavigationCourse.RoadStages.snapshot() : null;
        long started = System.nanoTime();
        var journey = authored ? new PathJourneyPlanner(cache, cache, DestinationKey.authored(region), region.target(),
            course.start(), false, course.seed(), boundary, Set.of()) : null;
        try (var planner = authored ? null : new PagedNavigationPlanner(cache, course.target(), course.start(),
                false, course.seed(), boundary, Set.of())) {
            long setup = System.nanoTime() - started;
            RouteWindow previous = null;
            var windows = new ArrayList<NavigationRoute>();
            long first = 0, planning = 0;
            int waits = 0;
            for (int slice = 1; slice <= 1000; slice++) {
                RouteWindow ready = null;
                Set<ShardedNavigationPage.Key> physical = Set.of();
                Set<PathAssetKey> roads = Set.of();
                long planningStarted = System.nanoTime();
                if (authored) {
                    switch (journey.advance(budget, previous)) {
                        case PathJourneyPlanner.Result.Ready(var window) -> ready = window;
                        case PathJourneyPlanner.Result.AwaitingPhysical(var pages) -> physical = pages;
                        case PathJourneyPlanner.Result.AwaitingPaths(var pages) -> roads = pages;
                        case PathJourneyPlanner.Result.Incomplete ignored -> {}
                    case PathJourneyPlanner.Result.Provisional ignored -> throw new AssertionError("Unexpected provisional journey");
                        case PathJourneyPlanner.Result state -> throw new AssertionError("Authored route failed: " + state);
                    }
                } else {
                    switch (planner.searchWindows(budget, previous)) {
                        case PagedRouteResult.Ready(var window) -> ready = window;
                        case PagedRouteResult.Searching(var pending) -> {
                            switch (pending) {
                                case NavigationSearchResult.AwaitingPages(var pages) -> physical = pages;
                                case NavigationSearchResult.Incomplete(var prefetch) -> physical = prefetch;
                                case NavigationSearchResult state -> throw new AssertionError("Physical route failed: " + state);
                            }
                        }
                    }
                }
                planning += System.nanoTime() - planningStarted;
                if (!physical.isEmpty() || !roads.isEmpty()) {
                    waits++;
                    if (!physical.isEmpty()) cache.requestPages(physical);
                    if (!roads.isEmpty()) cache.requestPaths(roads);
                }
                if (ready == null) continue;
                long elapsed = System.nanoTime() - started;
                if (previous == null) first = elapsed;
                else assertEquals(previous.route().waypoints().getLast(), ready.route().waypoints().getFirst());
                windows.add(ready.route());
                if (ready.last()) {
                    var end = ready.route().waypoints().getLast();
                    assertTrue(region.target().contains(end.x, end.y, end.z));
                    var waypoints = windows.stream().flatMap(route -> route.waypoints().stream()).toList();
                    assertTrue(waypoints.stream().anyMatch(point -> point.z >= 8));
                    assertTrue(waypoints.stream().anyMatch(point -> point.y >= 5.5));
                    if (mode.equals("near-interior"))
                        assertTrue(waypoints.stream().noneMatch(point -> point.x < course.start().x - 1), waypoints::toString);
                    double distance = windows.stream().mapToDouble(NavigationPathComparisonTest::walkingCost).sum();
                    return new WindingNavigationCourse.Sample(millis(first), millis(elapsed), millis(setup), millis(planning),
                        millis(cache.serveNanos), millis(cache.decodeNanos),
                        millis(elapsed - setup - planning - cache.serveNanos - cache.decodeNanos), distance, slice, waits,
                        windows.size(), cache.pageRequests, cache.catalogueRequests + cache.chunkRequests, cache.transferBytes,
                        authored ? WindingNavigationCourse.RoadStages.snapshot().since(roadStages) : null);
                }
                previous = ready;
            }
            throw new AssertionError("Winding route exceeded comparison work limit");
        } finally {
            if (journey != null) journey.retire().join();
        }
    }

    private static void report(String label, String cache, List<Double> samples) {
        samples.sort(Double::compare);
        System.out.printf("rough50=%s cache=%s n=%d medianMs=%.3f p95Ms=%.3f%n", label, cache, samples.size(),
            (samples.get(9) + samples.get(10)) / 2, samples.get(18));
    }

    private static double walkingCost(NavigationRoute route) {
        double cost = 0;
        for (int i = 0; i < route.segments().size(); i++) {
            assertEquals(TraversalType.WALK, route.segments().get(i));
            cost += route.segmentVector(i).length();
        }
        return cost;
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

        try (var file = PagedNavigationFile.open(path, CHECKPOINT); var baseline = new NavigationComparisonCache(file, false);
                var cache = new NavigationComparisonCache(file, true)) {
            var reference = route(baseline, hasRoad);
            System.out.printf("comparison=%s cache=unbatched pages=%d transferBytes=%d%n", label, baseline.pageRequests, baseline.transferBytes);
            long coldTransferBytes = 0;
            for (var temperature : List.of("cold", "warm")) {
                cache.resetCounters();
                var measurement = route(cache, hasRoad);
                var result = measurement.route().waypoints().getLast();
                assertTrue(TARGET.target().contains(result.x, result.y, result.z));
                assertEquals(reference.route(), measurement.route());
                if (temperature.equals("warm")) {
                    if (hasRoad) assertTrue(cache.transferBytes <= coldTransferBytes);
                    else assertEquals(0, cache.transferBytes);
                } else if (hasRoad) {
                    coldTransferBytes = cache.transferBytes;
                    assertTrue(cache.pageRequests <= baseline.pageRequests);
                } else {
                    assertTrue(cache.pageRequests < baseline.pageRequests);
                    assertTrue(cache.largestTransfer <= NavigationTransferData.FRAGMENT_BYTES * AssetSendScheduler.MAX_PEER_PER_TICK);
                }
                var usage = cache.accounting.usage();
                System.out.printf("comparison=%s cache=%s routeMs=%.3f slices=%d pages=%d pageLookups=%d catalogue=%d chunks=%d "
                        + "transferBytes=%d largestTransfer=%d graphUnits=%d pathUnits=%d peakPlannerUnits=%d fallback=%s%n",
                    label, temperature, measurement.milliseconds(), measurement.slices(), cache.pageRequests, cache.pageLookups,
                    cache.catalogueRequests, cache.chunkRequests, cache.transferBytes, cache.largestTransfer, usage.graphUnits(),
                    usage.pathUnits(), measurement.peakPlannerUnits(), measurement.fallback());
            }
            if (!hasRoad) {
                try (var forwardCache = new NavigationComparisonCache(file, true)) {
                    var boundary = NavigationBoundaryClearance.compile(AREA);
                    var forward = physical(forwardCache, boundary, System.nanoTime(), "none", 0, true);
                    var end = forward.route().waypoints().getLast();
                    assertTrue(TARGET.target().contains(end.x, end.y, end.z));
                    System.out.printf("comparison=physical cache=forward-cold routeMs=%.3f slices=%d pages=%d transferBytes=%d%n",
                        forward.milliseconds(), forward.slices(), forwardCache.pageRequests, forwardCache.transferBytes);
                    assertTrue(forwardCache.pageRequests < baseline.pageRequests);
                }
            }
        }
    }

    private record Measurement(NavigationRoute route, String fallback, int slices, long peakPlannerUnits, double milliseconds) {}

    private static Measurement route(NavigationComparisonCache cache, boolean hasRoad) throws IOException {
        var boundary = NavigationBoundaryClearance.compile(AREA);
        return route(cache, hasRoad, ORIGIN, TARGET, SEED, boundary);
    }

    private static Measurement route(NavigationComparisonCache cache, boolean hasRoad, Vec3 origin, PositionRegion target,
            NavigationSeedGeometry seed, CompiledMovementPlan boundary) throws IOException {
        var journey = target.objectId() == null ? new PathJourneyPlanner(cache, cache, target, origin, false, seed, boundary, Set.of())
            : new PathJourneyPlanner(cache, cache, DestinationKey.authored(target), target.target(),
                origin, false, seed, boundary, Set.of());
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
                    case PathJourneyPlanner.Result.Provisional ignored -> throw new AssertionError("Unexpected provisional journey");
                    case PathJourneyPlanner.Result.ResourceUnavailable ignored -> throw new AssertionError("Authored journey storage unavailable");
                    case PathJourneyPlanner.Result.NotApplicable(var reason) -> {
                        assertEquals(PathJourneyPlanner.FallbackReason.EMPTY_NETWORK, reason);
                        assertTrue(!hasRoad);
                        return physical(cache, boundary, started, reason.name(), slice, false);
                    }
                }
            }
            throw new AssertionError("Authored route exceeded comparison work limit");
        } finally {
            journey.retire().join();
        }
    }

    private static Measurement physical(NavigationComparisonCache cache, CompiledMovementPlan boundary,
            long started, String fallback, int priorSlices, boolean forward) throws IOException {
        return physical(cache, boundary, started, fallback, priorSlices, forward, ORIGIN, TARGET, SEED);
    }

    private static Measurement physical(NavigationComparisonCache cache, CompiledMovementPlan boundary,
            long started, String fallback, int priorSlices, boolean forward, Vec3 origin, PositionRegion target,
            NavigationSeedGeometry seed) throws IOException {
        long peakUnits = 0;
        try (var planner = forward ? new PagedNavigationPlanner(cache, target, origin, false, seed, boundary, Set.of())
                : new PagedNavigationPlanner(cache, target, origin, false, seed.obstacles(), boundary, Set.of())) {
            for (int slice = 1; slice <= 10_000; slice++) {
                var state = forward ? switch (planner.searchWindows(SLICE, null)) {
                    case PagedRouteResult.Ready(var window) -> new NavigationSearchResult.Found(window.route());
                    case PagedRouteResult.Searching(var pending) -> pending;
                } : planner.search(SLICE);
                peakUnits = Math.max(peakUnits, planner.retainedUnits());
                switch (state) {
                    case NavigationSearchResult.Found found ->
                        { return new Measurement(found.route(), fallback, priorSlices + slice, peakUnits, millis(System.nanoTime() - started)); }
                    case NavigationSearchResult.AwaitingPages(var pages) -> cache.requestPages(pages);
                    case NavigationSearchResult.Incomplete(var prefetch) -> cache.requestPages(prefetch);
                    default -> throw new AssertionError("Physical route failed: " + state);
                }
            }
            throw new AssertionError("Physical route exceeded comparison work limit");
        }
    }

    private static PathNetworkDefinition road(int... markerColumns) {
        var points = new ArrayList<PathPoint>();
        var links = new ArrayList<PathLink>();
        for (int x : markerColumns) {
            var point = new PathPoint(new UUID(0, x), x + .5, 5, 8.5);
            if (!points.isEmpty()) links.add(new PathLink(new UUID(1, x), points.getLast().id(), point.id(), PathLink.Direction.BOTH));
            points.add(point);
        }
        return new PathNetworkDefinition(points, links);
    }

    private static double millis(long nanos) { return nanos / 1_000_000.0; }
}
