package net.methanium.veiled.infrastructure.navigation.direction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import net.minecraft.world.phys.AABB;
import net.methanium.veiled.infrastructure.navigation.geometry.WorldCollisionAdapter;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticBounds;
import net.methanium.veiled.infrastructure.navigation.compilation.CapturedMapGeometry;
import net.methanium.veiled.infrastructure.navigation.compilation.NavigationCollisionSnapshot;
import net.methanium.veiled.infrastructure.navigation.compilation.WalkGraphCompiler;
import net.methanium.veiled.infrastructure.navigation.display.DisplayTerrain;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.phys.Vec3;

/** A small map made of blocks, with a stone floor whose surface is at height 1. */
final class DirectionScene {
    static final BlockState STONE = Blocks.STONE.defaultBlockState();
    static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private final int minX, minZ;
    private final Map<Long, PalettedContainer<BlockState>> sections = new HashMap<>();
    private final List<AcousticBounds> rooms = new ArrayList<>();
    private final List<PlayerSlot> slots = new ArrayList<>();
    private final List<PathPoint> points = new ArrayList<>();
    private final List<PathLink> links = new ArrayList<>();
    private PositionRegion meeting;

    DirectionScene() { this(0, 0); }

    /** @param minX the corner of the 48 by 48 block floor */
    DirectionScene(int minX, int minZ) {
        this.minX = minX;
        this.minZ = minZ;
        fill(minX, 0, minZ, minX + 47, 0, minZ + 47, STONE);
    }

    static PositionRegion target(double x, double y, double z) {
        return new PositionRegion(new PositionTarget(new PositionAnchor(x, y, z, 0, 0), .8, .5));
    }

    DirectionScene block(int x, int y, int z, BlockState state) {
        sections.computeIfAbsent(SectionPos.asLong(x >> 4, y >> 4, z >> 4),
            ignored -> new PalettedContainer<>(AIR, Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY)))
            .set(x & 15, y & 15, z & 15, state);
        return this;
    }

    DirectionScene fill(int fromX, int fromY, int fromZ, int toX, int toY, int toZ, BlockState state) {
        for (int x = fromX; x <= toX; x++) for (int y = fromY; y <= toY; y++) for (int z = fromZ; z <= toZ; z++) block(x, y, z, state);
        return this;
    }

    DirectionScene meeting(double x, double y, double z) {
        meeting = target(x, y, z);
        return this;
    }

    DirectionScene meeting(double x, double y, double z, double radius) {
        meeting = new PositionRegion(new PositionTarget(new PositionAnchor(x, y, z, 0, 0), radius, .5));
        return this;
    }

    DirectionScene house(double x, double y, double z) {
        slots.add(new PlayerSlot(target(x, y, z), null));
        return this;
    }

    /** A room that belongs to a house as soon as a house marker lies in it. */
    DirectionScene room(int fromX, int fromY, int fromZ, int toX, int toY, int toZ) {
        rooms.add(new AcousticBounds(fromX, toX, fromY, toY, fromZ, toZ));
        return this;
    }

    DirectionScene road(PathLink.Direction direction, PathLink.Preference preference, Vec3... stops) {
        PathPoint previous = null;
        for (var stop : stops) {
            var point = points.stream().filter(existing -> existing.x() == stop.x && existing.y() == stop.y && existing.z() == stop.z)
                .findFirst().orElse(null);
            if (point == null) {
                point = new PathPoint(new UUID(1, points.size()), stop.x, stop.y, stop.z);
                points.add(point);
            }
            if (previous != null) links.add(new PathLink(new UUID(2, links.size()), previous.id(), point.id(), direction, preference));
            previous = point;
        }
        return this;
    }

    private CapturedMapGeometry geometry() {
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "scene", "Scene", "scene",
            new CircularPlayArea(minX + 24, minZ + 24, 23), new VerticalPlayBounds(0, 30), null, slots, List.of(), GameConfigs.standard(), 1,
            meeting, null, 1, MapKind.MATCH, SpatialMetadata.EMPTY, null, new PathNetworkDefinition(points, links));
        var snapshot = new HashMap<Long, AcousticSectionSnapshot>();
        sections.forEach((key, states) -> snapshot.put(key, new AcousticSectionSnapshot(states)));
        return new CapturedMapGeometry(map, snapshot);
    }

    DisplayTerrain terrain(WalkField field) {
        var blocks = new NavigationCollisionSnapshot(geometry());
        // The compiler counts everything outside the play area as missing, a client does not.
        var world = new WorldCollisionAdapter() {
            @Override public boolean loaded(AABB bounds) { return true; }
            @Override public List<AABB> collisions(AABB bounds) { return blocks.collisions(bounds); }
            @Override public boolean safeSupport(AABB bounds) { return blocks.safeSupport(bounds); }
            @Override public boolean climbable(Vec3 feet) { return blocks.climbable(feet); }
            @Override public boolean wading(Vec3 feet) { return blocks.wading(feet); }
        };
        return new DisplayTerrain(world, pos -> false, null, field::house);
    }

    Published publish() throws Exception {
        var geometry = geometry();
        var graph = WalkGraphCompiler.compile(geometry, Runnable::run, 1, () -> {}).join();
        var compiled = DirectionCompiler.compile(graph, geometry.definition(), new LegacySourceReader(geometry.definition(), new UUID(7, 1)),
            this::room, java.util.concurrent.ForkJoinPool.commonPool(), 4, () -> {});
        return new Published(compiled, geometry.definition());
    }

    private AcousticRoomId room(BlockPos pos) {
        for (int index = 0; index < rooms.size(); index++) {
            var room = rooms.get(index);
            if (pos.getX() >= room.minX() && pos.getX() <= room.maxX() && pos.getY() >= room.minY() && pos.getY() <= room.maxY()
                    && pos.getZ() >= room.minZ() && pos.getZ() <= room.maxZ()) return new AcousticRoomId(index + 1);
        }
        return null;
    }

    record Published(DirectionCompiler.Compiled compiled, MapDefinition map) {
        WalkField field() throws Exception {
            var field = new WalkField();
            for (int index = 0; index < compiled.pieces().size(); index++) {
                var piece = compiled.table().pieces().get(index);
                if (piece.map() == DirectionTable.CORE) field.put(piece.region(), SpotRegion.decode(raw(index)));
            }
            return field;
        }

        byte[] raw(int piece) throws Exception {
            return PieceBytes.expand(compiled.pieces().get(piece), compiled.table().pieces().get(piece).rawBytes());
        }

        int destination(PositionRegion target) {
            var key = DestinationKey.of(target);
            for (int index = 0; index < compiled.table().destinations().size(); index++)
                if (compiled.table().destinations().get(index).key().equals(key)) return index;
            throw new AssertionError("Unknown destination " + target);
        }

        PositionRegion meeting() { return map.meetingArea(); }
        PositionRegion house(int slot) { return map.playerSlots().get(slot).house(); }

        DirectionMap directions(PositionRegion target) throws Exception {
            var directions = new DirectionMap();
            int destination = destination(target);
            for (int index = 0; index < compiled.pieces().size(); index++) {
                var piece = compiled.table().pieces().get(index);
                if (piece.map() == destination) directions.put(piece.region(), raw(index));
            }
            return directions;
        }

        /** Every spot of the complete route. */
        List<Vec3> route(Vec3 from, PositionRegion target) throws Exception {
            var trace = trace(from, target);
            assertEquals(RouteTrace.End.ARRIVED, trace.end());
            return trace.spots().stream().map(WalkField.Spot::position).toList();
        }

        RouteTrace trace(Vec3 from, PositionRegion target) throws Exception {
            var field = field();
            var directions = directions(target);
            var start = field.around(from).stream().filter(directions::leads).findFirst().orElse(null);
            assertNotNull(start, "No route starts at " + from);
            return RouteTrace.follow(field, directions, start, 1000);
        }

        GuidedRoute guide(PositionRegion target, double length) throws Exception {
            return new GuidedRoute(field(), directions(target), length);
        }

        List<String> issues() { return compiled.issues().stream().map(issue -> issue.code()).toList(); }
    }
}
