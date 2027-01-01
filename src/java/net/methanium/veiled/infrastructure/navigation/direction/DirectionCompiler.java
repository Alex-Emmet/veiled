package net.methanium.veiled.infrastructure.navigation.direction;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Phaser;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.stream.IntStream;
import net.methanium.veiled.infrastructure.navigation.compilation.NavigationCompilationException;
import net.methanium.veiled.infrastructure.navigation.direction.DirectionSearch.Goal;
import net.methanium.veiled.infrastructure.navigation.direction.DirectionTable.Piece;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBoundaryClearance;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.PathSourceRepository.Allowance;
import net.methanium.veiled.map.persistence.PathSourceRepository.Destination;
import net.methanium.veiled.map.persistence.PathSourceRepository.DestinationKind;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.methanium.veiled.map.persistence.PathSourceScan;
import net.methanium.veiled.map.validation.IssueLocation;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.MapCompilationException;
import net.methanium.veiled.map.validation.PathBindingValidation;
import net.methanium.veiled.map.validation.PathIssueSubject;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.position.boundary.BoundaryCompiler;
import net.methanium.veiled.position.boundary.MovementBoundaryComposition;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.spatial.navigation.NavigationFragmentLayout;
import net.methanium.veiled.spatial.navigation.NavigationMovementProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Turns the walkable spots of a map into its published pieces: one direction map for every guidance destination. */
public final class DirectionCompiler {
    private static final Allowance PAGE = new Allowance(64, 64 * 1024, 128);
    private static final int MAX_ISSUES = 256;
    /** Dead ends this close to a busier one are reported with it. */
    private static final double DEAD_END_AREA = 16;
    private static final double DEAD_END_HEIGHT = 8;
    /** Height counts more than distance, so routes end on the floor of the destination. */
    private static final int GOAL_HEIGHT_COST = 4;
    /** Every position lies this close to a column of spots, so an arrival area may be smaller than the grid. */
    private static final double GRID_REACH = .36;

    /** @param roads what the editor shows as the compiled path network */
    public record Compiled(DirectionTable table, List<byte[]> pieces, List<RoadNetwork.Road> roads, List<ValidationIssue> issues) {
        public void write(FileChannel target, DirectionFile.Header header) throws IOException {
            DirectionFile.write(target, header, table, pieces);
        }
    }

    private record Region(long key, int first, int end) {}
    private record Directions(BitSet unreachable, RouteTraffic traffic, List<Piece> pieces, List<byte[]> bytes) {}
    private record DeadEndArea(Vec3 entry, int routes, int others) {}

    private final WalkGraph graph;
    private final MapDefinition map;
    private final Function<BlockPos, AcousticRoomId> roomAt;
    private final Runnable checkpoint;
    private final List<ValidationIssue> issues = new ArrayList<>();
    private int omittedIssues;
    private final HashMap<AcousticRoomId, Integer> houseRooms = new HashMap<>();
    private final int[] houses;

    private DirectionCompiler(WalkGraph graph, MapDefinition map, Function<BlockPos, AcousticRoomId> roomAt, Runnable checkpoint) {
        this.graph = graph;
        this.map = map;
        this.roomAt = roomAt;
        this.checkpoint = checkpoint;
        houses = new int[graph.size()];
    }

    /** @param slots how many threads may search at the same time, including the calling one */
    public static Compiled compile(WalkGraph graph, MapDefinition map, View source, Function<BlockPos, AcousticRoomId> roomAt,
            Executor worker, int slots, Runnable checkpoint) throws IOException {
        var broken = PathBindingValidation.issues(map);
        if (!broken.isEmpty()) throw new MapCompilationException(broken);
        return new DirectionCompiler(graph, map, roomAt, checkpoint).compile(source, worker, slots);
    }

    private Compiled compile(View source, Executor worker, int slots) throws IOException {
        for (var slot : map.playerSlots()) {
            var room = slot.house() == null ? null : room(position(slot.house()));
            if (room != null) houseRooms.putIfAbsent(room, houseRooms.size() + 1);
        }
        for (int spot = 0; spot < houses.length; spot++) {
            if ((spot & 4095) == 0) checkpoint.run();
            houses[spot] = house(graph.position(spot));
        }

        var destinations = new ArrayList<Destination>();
        new PathSourceScan<>(source.revision(), source::destinations, PAGE).visitRows(checkpoint, destination -> {
            if (destination.destinationKind() != DestinationKind.SPAWN || map.kind() == MapKind.LOBBY) destinations.add(destination);
        });
        var goals = destinations.stream().map(destination -> goals(destination.target())).toList();
        var entrances = new HashMap<UUID, Integer>();
        for (int index = 0; index < destinations.size(); index++) {
            var closest = goals.get(index).stream().min(Comparator.comparingInt(Goal::cost));
            if (closest.isPresent()) entrances.put(destinations.get(index).id(), closest.get().spot());
        }
        var roads = roads(source, entrances);
        if (issues.stream().anyMatch(issue -> issue.severity() == IssueSeverity.ERROR)) throw new MapCompilationException(reported());
        if (destinations.size() > NavigationFragmentLayout.MAX_DESTINATIONS)
            throw new NavigationCompilationException("Too many navigation destinations");

        var pieces = new ArrayList<Piece>();
        var bytes = new ArrayList<byte[]>();
        var flags = new byte[graph.size()];
        for (int spot = 0; spot < flags.length; spot++)
            flags[spot] = (byte) ((houses[spot] != 0 ? RegionCodec.HOUSE : 0) | (roads.road(spot) ? RegionCodec.ROAD : 0));
        var regions = regions();
        for (var region : regions) add(pieces, bytes, DirectionTable.CORE, region, RegionCodec.encode(graph, flags, region.first(), region.end()));

        var search = new DirectionSearch(graph, roads.costs(), houses);
        var unreachable = new ArrayList<BitSet>();
        // Look up rooms here, so only the searches are shared between threads.
        var destinationHouses = destinations.stream().mapToInt(destination -> house(position(destination.target()))).toArray();
        var meetingExits = meetingExits();
        var origins = destinations.stream().map(destination -> entrances.get(destination.id())).filter(Objects::nonNull).toList();
        var traffic = new RouteTraffic(graph);
        for (var found : each(destinations.size(), worker, slots, index -> {
            var directions = search.directions(goals.get(index), destinationHouses[index],
                destinations.get(index).destinationKind() == DestinationKind.EXECUTION ? meetingExits : null, checkpoint);
            var result = new Directions(new BitSet(directions.length), new RouteTraffic(graph), new ArrayList<>(), new ArrayList<>());
            result.traffic().follow(directions, origins, checkpoint);
            for (int spot = 0; spot < directions.length; spot++) if (directions[spot] == DirectionSearch.UNREACHABLE) result.unreachable().set(spot);
            for (var region : regions)
                add(result.pieces(), result.bytes(), index, region, Arrays.copyOfRange(directions, region.first(), region.end()));
            return result;
        })) {
            unreachable.add(found.unreachable());
            traffic.add(found.traffic());
            pieces.addAll(found.pieces());
            bytes.addAll(found.bytes());
        }
        warnAboutDeadEnds(destinations, goals, unreachable, traffic);

        var table = new DirectionTable(destinations.stream()
            .map(destination -> new DirectionTable.Destination(destination.id(), DestinationKey.of(destination.target()))).toList(), pieces);
        return new Compiled(table, List.copyOf(bytes), roads.roads(), reported());
    }

    /** The calling thread works too, so this finishes even if every worker is busy. Returns once no worker is left inside. */
    private static <T> List<T> each(int count, Executor worker, int slots, IntFunction<T> work) {
        var results = new AtomicReferenceArray<T>(count);
        var next = new AtomicInteger();
        var failure = new AtomicReference<Throwable>();
        Runnable share = () -> {
            try {
                for (int index; (index = next.getAndIncrement()) < count; ) results.set(index, work.apply(index));
            } catch (Throwable thrown) {
                failure.compareAndSet(null, thrown);
                next.set(count);
            }
        };
        var active = new Phaser(1);
        try {
            for (int helper = 1; helper < Math.min(slots, count); helper++) worker.execute(() -> {
                active.register();
                try { share.run(); }
                finally { active.arriveAndDeregister(); }
            });
        } catch (RejectedExecutionException busy) {
            // The threads that were admitted share the work.
        }
        share.run();
        active.arriveAndAwaitAdvance();

        if (failure.get() instanceof Error error) throw error;
        if (failure.get() instanceof RuntimeException exception) throw exception;
        return IntStream.range(0, count).mapToObj(results::get).toList();
    }

    private void add(List<Piece> pieces, List<byte[]> bytes, int map, Region region, byte[] raw) {
        checkpoint.run();
        if (raw.length > PieceBytes.MAX_RAW_BYTES)
            throw new NavigationCompilationException("Navigation region exceeds its size limit");
        var stored = PieceBytes.compress(raw);
        pieces.add(new Piece(map, region.key(), raw.length, stored.length, PieceBytes.hash(raw)));
        bytes.add(stored);
    }

    private List<Region> regions() {
        var regions = new ArrayList<Region>();
        for (int first = 0; first < graph.size(); ) {
            int end = first + 1;
            while (end < graph.size() && graph.region(end) == graph.region(first)) end++;
            regions.add(new Region(graph.region(first), first, end));
            first = end;
        }
        return regions;
    }

    private AcousticRoomId room(Vec3 feet) {
        var room = roomAt.apply(BlockPos.containing(feet));
        // Carpets, slabs and similar floors belong to no room themselves.
        return room == null ? roomAt.apply(BlockPos.containing(feet.add(0, 1, 0))) : room;
    }

    /** Water on the floor of a house is a room of its own, so the cell above counts too. */
    private int house(Vec3 feet) {
        int house = houseRooms.getOrDefault(roomAt.apply(BlockPos.containing(feet)), 0);
        return house != 0 ? house : houseRooms.getOrDefault(roomAt.apply(BlockPos.containing(feet.add(0, 1, 0))), 0);
    }

    /** Connections that end outside the meeting area after touching it. A player who has been inside can no longer leave. */
    private BitSet meetingExits() {
        if (map.meetingArea() == null) return null;
        var region = map.meetingArea().horizontalRegion();
        var area = BoundaryCompiler.forContract(map.boundaryContract()).compile(MovementBoundaryComposition.meetingVolume(region));
        var exits = new BitSet(graph.arcs());
        for (int spot = 0; spot < graph.size(); spot++) {
            if ((spot & 4095) == 0) checkpoint.run();
            var from = graph.position(spot);
            if (Math.hypot(from.x - region.x(), from.z - region.z()) > region.radius() + NavigationMovementProfile.JUMP_REACH) continue;
            for (int arc = graph.firstArc[spot]; arc < graph.firstArc[spot + 1]; arc++) {
                var to = graph.position(graph.targets[arc]);
                if (area.contains(NavigationBoundaryClearance.body(to.x, to.z))) continue;
                // A jump past the edge can cut through the area between two spots outside it.
                int samples = Math.max(1, (int) Math.ceil(to.subtract(from).horizontalDistance() / NavigationMovementProfile.SWEEP_SAMPLE_SPACING));
                for (int sample = 0; sample < samples && !exits.get(arc); sample++) {
                    var point = from.lerp(to, sample / (double) samples);
                    if (area.contains(NavigationBoundaryClearance.body(point.x, point.z))) exits.set(arc);
                }
            }
        }
        return exits;
    }

    private RoadNetwork roads(View source, Map<UUID, Integer> entrances) throws IOException {
        var roads = new RoadNetwork(graph, houses, checkpoint);
        var linked = new HashSet<UUID>();
        new PathSourceScan<>(source.revision(), source::links, PAGE).visitRows(checkpoint, link -> {
            linked.add(link.fromId());
            linked.add(link.toId());
        });
        var usable = new HashMap<UUID, PathPoint>();
        new PathSourceScan<>(source.revision(), source::points, PAGE).visitRows(checkpoint, point -> {
            var position = position(point);
            var subject = new PathIssueSubject.Point(point.id());
            if (!map.playArea().contains(point.x(), point.z()) || !map.verticalBounds().contains(point.y()))
                issue(IssueSeverity.ERROR, "paths.point_outside_bounds", position, subject);
            else if (roads.spotAt(position) < 0) issue(IssueSeverity.ERROR, "paths.unsupported_point", position, subject);
            else usable.put(point.id(), point);
            if (!linked.contains(point.id())) issue(IssueSeverity.WARNING, "paths.isolated_point", position, subject);
        });
        new PathSourceScan<>(source.revision(), source::links, PAGE).visitRows(checkpoint, link -> {
            var from = usable.get(link.fromId());
            var to = usable.get(link.toId());
            if (from == null || to == null || roads.add(link, position(from), position(to))) return;
            issue(IssueSeverity.ERROR, "paths.unreachable_connection", position(from), new PathIssueSubject.Link(link.id()),
                coordinates(position(from)), coordinates(position(to)));
        });
        new PathSourceScan<>(source.revision(), source::approaches, PAGE).visitRows(checkpoint, approach -> {
            var point = usable.get(approach.pointId());
            var destination = source.destination(approach.destinationId()).orElse(null);
            var entrance = entrances.get(approach.destinationId());
            if (point == null || destination == null || entrance == null
                    || roads.approach(point.id(), destination.id(), DestinationKey.of(destination.target()), position(point), entrance)) return;
            issue(IssueSeverity.ERROR, "paths.binding_unreachable_point", position(point),
                new PathIssueSubject.Binding(DestinationKey.of(destination.target()), destination.id()), coordinates(position(point)));
        });
        return roads;
    }

    /** Spots inside the arrival area. A house is entered before the route ends, unless its marker has no standing room inside. An area without a spot is reached from the spots beside it. */
    private List<Goal> goals(PositionRegion target) {
        var center = position(target);
        int house = house(center);
        var inside = new ArrayList<Goal>();
        var outside = new ArrayList<Goal>();
        var beside = new ArrayList<Goal>();
        for (int spot = 0; spot < graph.size(); spot++) {
            if ((spot & 4095) == 0) checkpoint.run();
            var point = graph.position(spot);
            double distance = point.subtract(center).horizontalDistance();
            boolean contained = target.target().contains(point.x, point.y, point.z);
            if (!contained && (distance > GRID_REACH || !target.target().contains(center.x, point.y, center.z))) continue;

            int cost = (int) Math.rint((distance + GOAL_HEIGHT_COST * Math.abs(point.y - center.y)) * WalkGraph.COST_SCALE);
            if (!contained) beside.add(new Goal(spot, cost));
            else if (house == 0 || houses[spot] == house) inside.add(new Goal(spot, cost));
            else outside.add(new Goal(spot, cost));
        }
        if (inside.isEmpty()) inside = outside.isEmpty() ? beside : outside;
        if (inside.isEmpty()) issue(IssueSeverity.ERROR, "navigation.origin_invalid", center, null,
            Double.toString(center.x), Double.toString(center.y), Double.toString(center.z));
        return inside;
    }

    private void warnAboutDeadEnds(List<Destination> destinations, List<List<Goal>> goals, List<BitSet> unreachable, RouteTraffic traffic) {
        var spawn = map.daySpawn() == null ? List.<Goal>of() : spawnSpots();
        var starts = new ArrayList<Integer>();
        spawn.forEach(goal -> starts.add(goal.spot()));
        var wanted = new ArrayList<BitSet>();
        for (int index = 0; index < destinations.size(); index++) {
            int own = index;
            var missing = unreachable.get(index);
            boolean entered = spawn.stream().anyMatch(goal -> !missing.get(goal.spot()));
            boolean left = false;
            for (int other = 0; other < destinations.size(); other++) {
                if (other == index) continue;
                entered |= goals.get(other).stream().anyMatch(goal -> !missing.get(goal.spot()));
                var away = unreachable.get(other);
                left |= goals.get(own).stream().anyMatch(goal -> !away.get(goal.spot()));
            }
            if (entered) wanted.add(missing);
            else if (destinations.size() > 1 || !spawn.isEmpty()) {
                var center = position(destinations.get(index).target());
                issue(IssueSeverity.WARNING, "navigation.destination_unreachable", center, null,
                    Double.toString(center.x), Double.toString(center.y), Double.toString(center.z));
            }
            if (entered || left) goals.get(index).forEach(goal -> starts.add(goal.spot()));
        }

        var reachable = DeadEnds.reachable(graph, starts, checkpoint);
        var trapped = new BitSet(graph.size());
        wanted.forEach(trapped::or);
        trapped.and(reachable);
        for (var area : areas(DeadEnds.find(graph, reachable, trapped, traffic::near), traffic)) {
            var entry = area.entry();
            issue(IssueSeverity.WARNING, "navigation.dead_end", entry, null, Double.toString(entry.x), Double.toString(entry.y),
                Double.toString(entry.z), Integer.toString(area.routes()), Integer.toString(area.others()));
        }
    }

    /** Groups neighboring dead ends around the one most routes pass, busiest areas first. */
    private static List<DeadEndArea> areas(List<DeadEnds.DeadEnd> deadEnds, RouteTraffic traffic) {
        var waiting = new ArrayList<>(deadEnds);
        waiting.sort(Comparator.comparingInt((DeadEnds.DeadEnd deadEnd) -> traffic.near(deadEnd.entry())).reversed());
        var areas = new ArrayList<DeadEndArea>();
        while (!waiting.isEmpty()) {
            var entry = waiting.removeFirst().entry();
            int before = waiting.size();
            waiting.removeIf(other -> other.entry().subtract(entry).horizontalDistance() <= DEAD_END_AREA
                && Math.abs(other.entry().y - entry.y) <= DEAD_END_HEIGHT);
            areas.add(new DeadEndArea(entry, traffic.near(entry), before - waiting.size()));
        }
        return areas;
    }

    private List<Goal> spawnSpots() {
        var target = map.daySpawn();
        var result = new ArrayList<Goal>();
        for (int spot = 0; spot < graph.size(); spot++) {
            var point = graph.position(spot);
            if (target.target().contains(point.x, point.y, point.z)) result.add(new Goal(spot, 0));
        }
        return result;
    }

    private void issue(IssueSeverity severity, String code, Vec3 position, PathIssueSubject subject, String... arguments) {
        boolean firstError = severity == IssueSeverity.ERROR && issues.stream().noneMatch(issue -> issue.severity() == IssueSeverity.ERROR);
        if (issues.size() >= MAX_ISSUES && !firstError) {
            omittedIssues++;
            return;
        }
        issues.add(new ValidationIssue(severity, "map." + code, code.startsWith("paths.") ? "paths" : "navigation.destinations",
            List.of(arguments), IssueLocation.from(BlockPos.containing(position)), subject));
    }

    private List<ValidationIssue> reported() {
        if (omittedIssues == 0) return List.copyOf(issues);
        var reported = new ArrayList<>(issues);
        reported.add(new ValidationIssue(IssueSeverity.WARNING, "map.paths.additional_issues", "paths", List.of(Integer.toString(omittedIssues))));
        return reported;
    }

    private static Vec3 position(PositionRegion target) { return new Vec3(target.x(), target.y(), target.z()); }
    private static Vec3 position(PathPoint point) { return new Vec3(point.x(), point.y(), point.z()); }
    private static String coordinates(Vec3 point) { return String.format(Locale.ROOT, "%.2f, %.2f, %.2f", point.x, point.y, point.z); }
}
