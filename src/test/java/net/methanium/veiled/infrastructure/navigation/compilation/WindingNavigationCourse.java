package net.methanium.veiled.infrastructure.navigation.compilation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.model.geometry.PolygonArea;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

record WindingNavigationCourse(Vec3 start, PositionRegion target, PolygonArea area,
        Map<Long, AcousticSectionSnapshot> terrain, NavigationSeedGeometry seed, PathNetworkDefinition road) {
    record Sample(double firstMs, double fullMs, double setupMs, double plannerMs, double serveMs, double decodeMs,
            double otherMs, double distance, int slices, int waits, int windows, long physicalRequests, long roadRequests, long bytes,
            RoadStages roadStages) {}

    record RoadStages(double attachment, double query, double passage, double window) {
        static RoadStages snapshot() {
            var registry = PerformanceRegistry.shared;
            return new RoadStages(registry.metric(PerformanceStage.NAVIGATION_ROAD_ATTACHMENT).totalNanos() / 1_000_000.0,
                registry.metric(PerformanceStage.NAVIGATION_ROAD_QUERY).totalNanos() / 1_000_000.0,
                registry.metric(PerformanceStage.NAVIGATION_ROAD_PASSAGE).totalNanos() / 1_000_000.0,
                registry.metric(PerformanceStage.NAVIGATION_ROAD_WINDOW).totalNanos() / 1_000_000.0);
        }

        RoadStages since(RoadStages before) {
            return new RoadStages(attachment - before.attachment, query - before.query,
                passage - before.passage, window - before.window);
        }
    }

    static void report(int length, String mode, List<Sample> samples) {
        var first = samples.stream().map(Sample::firstMs).sorted().toList();
        var full = samples.stream().map(Sample::fullMs).sorted().toList();
        var route = samples.getLast();
        int middle = samples.size() / 2;
        int p95 = (int) Math.ceil(samples.size() * .95) - 1;
        System.out.printf(Locale.ROOT,
            "winding=%d mode=%s n=%d firstP50Ms=%.3f firstP95Ms=%.3f fullP50Ms=%.3f fullP95Ms=%.3f fullMeanMs=%.3f "
                + "setupMeanMs=%.3f plannerMeanMs=%.3f serveMeanMs=%.3f decodeMeanMs=%.3f otherMeanMs=%.3f "
                + "distance=%.2f slices=%d waits=%d windows=%d physicalRequests=%d roadRequests=%d bytes=%d%n",
            length, mode, samples.size(), (first.get(middle - 1) + first.get(middle)) / 2, first.get(p95),
            (full.get(middle - 1) + full.get(middle)) / 2, full.get(p95),
            samples.stream().mapToDouble(Sample::fullMs).average().orElseThrow(),
            samples.stream().mapToDouble(Sample::setupMs).average().orElseThrow(),
            samples.stream().mapToDouble(Sample::plannerMs).average().orElseThrow(),
            samples.stream().mapToDouble(Sample::serveMs).average().orElseThrow(),
            samples.stream().mapToDouble(Sample::decodeMs).average().orElseThrow(),
            samples.stream().mapToDouble(Sample::otherMs).average().orElseThrow(),
            route.distance(), route.slices(), route.waits(), route.windows(), route.physicalRequests(), route.roadRequests(), route.bytes());
        if (route.roadStages() != null) {
            var stages = samples.stream().map(Sample::roadStages).toList();
            System.out.printf(Locale.ROOT, "roadStages=%d mode=%s attachmentMeanMs=%.3f queryMeanMs=%.3f passageMeanMs=%.3f windowMeanMs=%.3f%n",
                length, mode, stages.stream().mapToDouble(RoadStages::attachment).average().orElseThrow(),
                stages.stream().mapToDouble(RoadStages::query).average().orElseThrow(),
                stages.stream().mapToDouble(RoadStages::passage).average().orElseThrow(),
                stages.stream().mapToDouble(RoadStages::window).average().orElseThrow());
        }
    }

    static WindingNavigationCourse create(int length) {
        var points = new ArrayList<PathPoint>();
        var links = new ArrayList<PathLink>();
        var columns = new HashSet<BlockPos>();
        int x = 4, z = 4;
        var start = new Vec3(x + .5, floorHeight(x), z + .5);
        points.add(new PathPoint(new UUID(0, 1), start.x, start.y, start.z));
        for (int remaining = length, leg = 0; remaining > 0; leg++) {
            boolean east = leg % 2 == 0;
            int steps = Math.min(remaining, east ? 8 : 6);
            for (int i = 0; i <= steps; i++) {
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                    columns.add(new BlockPos(x + dx, 4, z + dz));
                if (i < steps) {
                    if (east) x++;
                    else z += leg % 4 == 1 ? 1 : -1;
                }
            }
            var point = new PathPoint(new UUID(0, leg + 2), x + .5, floorHeight(x), z + .5);
            links.add(new PathLink(new UUID(1, leg + 1), points.getLast().id(), point.id(), PathLink.Direction.BOTH));
            points.add(point);
            remaining -= steps;
        }
        var target = new PositionRegion(new PositionTarget(new PositionAnchor(x + .5, floorHeight(x), z + .5, 0, 0), .3, .25));
        var area = new PolygonArea(List.of(new MapPoint(1, 1), new MapPoint(x + 3, 1),
            new MapPoint(x + 3, 13), new MapPoint(1, 13)));
        var palettes = new HashMap<Long, PalettedContainer<BlockState>>();
        for (var column : columns) {
            int cx = column.getX(), cz = column.getZ();
            var palette = palettes.computeIfAbsent(SectionPos.asLong(cx >> 4, 0, cz >> 4), ignored ->
                new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY)));
            palette.set(cx & 15, 4, cz & 15, Blocks.STONE.defaultBlockState());
            double height = floorHeight(cx);
            if (height > 5) {
                var step = height == 6 ? Blocks.STONE : Blocks.OAK_SLAB;
                palette.set(cx & 15, 5, cz & 15, step.defaultBlockState());
            }
        }
        var terrain = new HashMap<Long, AcousticSectionSnapshot>();
        palettes.forEach((key, palette) -> terrain.put(key, new AcousticSectionSnapshot(palette)));
        return new WindingNavigationCourse(start, target, area, terrain, seed(terrain, start), new PathNetworkDefinition(points, links));
    }

    WindingNavigationCourse from(Vec3 origin) {
        return new WindingNavigationCourse(origin, target, area, terrain, seed(terrain, origin), road);
    }

    private static NavigationSeedGeometry seed(Map<Long, AcousticSectionSnapshot> terrain, Vec3 origin) {
        var center = BlockPos.containing(origin);
        var obstacles = new ArrayList<AABB>();
        var loaded = new HashSet<Long>();
        for (var column : BlockPos.betweenClosed(center.getX() - 3, 4, center.getZ() - 3, center.getX() + 3, 4, center.getZ() + 3)) {
            int x = column.getX(), z = column.getZ();
            var section = terrain.get(SectionPos.asLong(x >> 4, 0, z >> 4));
            if (section == null) continue;
            loaded.add(ChunkPos.pack(x >> 4, z >> 4));
            if (!section.stateAt(x, 4, z).isAir()) obstacles.add(new AABB(x, 4, z, x + 1, floorHeight(x), z + 1));
        }
        return new NavigationSeedGeometry(new NavigationObstacles(obstacles), Set.of(), Set.of(), Set.of(), loaded);
    }

    private static double floorHeight(int x) {
        return switch (x % 12) {
            case 6, 8 -> 5.5;
            case 7 -> 6;
            default -> 5;
        };
    }
}
