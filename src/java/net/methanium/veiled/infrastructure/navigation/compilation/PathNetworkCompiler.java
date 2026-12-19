package net.methanium.veiled.infrastructure.navigation.compilation;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBoundaryClearance;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalArcRef;
import net.methanium.veiled.infrastructure.navigation.page.RoadWitnessSpool;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Connection;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Point;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Terminal;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex.CorridorTransition;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.map.validation.IssueLocation;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.MapCompilationException;
import net.methanium.veiled.map.validation.PathBindingValidation;
import net.methanium.veiled.map.validation.PathIssueSubject;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public final class PathNetworkCompiler {
    @FunctionalInterface
    public interface RouteSink {
        void accept(PhysicalArcRef arc, CompiledPathPiece piece) throws IOException;
    }

    @FunctionalInterface
    public interface RouteSteps {
        void writeTo(RouteSink sink) throws IOException;

        default void writeWitnesses(WitnessSink sink) throws IOException {
            writeTo((witness, piece) -> sink.accept(witness));
        }
    }

    @FunctionalInterface
    public interface ProvenRouteSink {
        void accept(PhysicalArcRef arc, CompiledPathPiece piece, CorridorTransition transition) throws IOException;
    }

    @FunctionalInterface
    public interface ProvenRouteSteps extends RouteSteps {
        void writeProofs(ProvenRouteSink sink) throws IOException;

        @Override default void writeTo(RouteSink sink) throws IOException {
            throw new IOException("Proof-bearing route requires a proof-aware writer");
        }
    }

    @FunctionalInterface
    public interface WitnessSink {
        void accept(PhysicalArcRef witness) throws IOException;
    }

    @FunctionalInterface
    interface Witnesses {
        void writeTo(WitnessSink sink) throws IOException;
    }

    public interface Output {
        void points(List<Point> points) throws IOException;
        void connection(Connection connection) throws IOException;
        void terminal(Terminal terminal) throws IOException;

        default void routedConnection(UUID link, Point from, Point to, RouteSteps steps) throws IOException {
            var pieces = new ArrayList<CompiledPathPiece>();
            steps.writeTo((arc, piece) -> pieces.add(piece));
            connection(new Connection(link, from.id(), to.id(), pieces));
        }

        default void routedTerminal(Point point, DestinationKey destination, PositionRegion target,
                RouteSteps steps) throws IOException {
            var pieces = new ArrayList<CompiledPathPiece>();
            steps.writeTo((arc, piece) -> pieces.add(piece));
            terminal(new Terminal(point.id(), destination, target, point.position(), pieces));
        }
    }

    public interface WitnessOutput extends Output, WitnessSink {
        void beginConnection(UUID link, Point from, Point to) throws IOException;
        void beginTerminal(Point point, DestinationKey destination, PositionRegion target) throws IOException;
        void endRoute() throws IOException;
    }

    public interface ProvenWitnessOutput extends WitnessOutput {
        void beginProvenConnection(UUID link, Point from, Point to) throws IOException;
        void beginProvenTerminal(Point point, DestinationKey destination, PositionRegion target) throws IOException;
        void accept(PhysicalArcRef witness, CorridorTransition transition) throws IOException;
    }

    private PathNetworkCompiler() {}

    record RouteInput(CompilationNavigationPages pages, Path scratch, Runnable checkpoint) {
        RouteSteps steps(Witnesses witnesses) {
            return new RouteSteps() {
                @Override public void writeTo(RouteSink sink) throws IOException {
                    witnesses.writeTo(witness -> pages.emit(witness, sink));
                }

                @Override public void writeWitnesses(WitnessSink sink) throws IOException {
                    witnesses.writeTo(sink);
                }
            };
        }
    }

    public static List<ValidationIssue> compileTo(CapturedMapGeometry geometry, PagedNavigationFile physical,
            Runnable checkpoint, Output output) throws IOException {
        return compileTo(geometry, physical, Path.of(System.getProperty("java.io.tmpdir")), checkpoint, output);
    }

    public static List<ValidationIssue> compileTo(CapturedMapGeometry geometry, PagedNavigationFile physical,
            Path scratch, Runnable checkpoint, Output output) throws IOException {
        return compileTo(geometry, physical, scratch, PagedNavigationFile.FORMAT_VERSION, checkpoint, output);
    }

    public static List<ValidationIssue> compileTo(CapturedMapGeometry geometry, PagedNavigationFile physical,
            Path scratch, int format, Runnable checkpoint, Output output) throws IOException {
        return compileTo(geometry.definition(), new CompilationNavigationPages(physical, checkpoint), scratch, format, checkpoint, output);
    }

    public static List<ValidationIssue> compileTo(MapDefinition map, ShardedNavigationFile physical,
            Path scratch, Runnable checkpoint, Output output) throws IOException {
        return compileTo(map, physical, scratch, PagedNavigationFile.SHARDED_ROUTED_FORMAT, checkpoint, output);
    }

    public static List<ValidationIssue> compileTo(MapDefinition map, ShardedNavigationFile physical,
            Path scratch, int format, Runnable checkpoint, Output output) throws IOException {
        return compileTo(map, new CompilationNavigationPages(physical, checkpoint), scratch, format, checkpoint, output);
    }

    public static List<ValidationIssue> compileStaged(MapDefinition map, View pinned, ShardedNavigationFile physical,
            Path scratch, int format, Runnable checkpoint, Output output) throws IOException {
        var work = new NavigationCompileSteps<List<ValidationIssue>>(Runnable::run, Runnable::run, checkpoint);
        work.io(() -> compilePinned(map, pinned, physical, scratch, format, checkpoint, output, work, work::complete));
        return work.synchronousResult();
    }

    public static CompletableFuture<RoadWitnessSpool> compileWitnesses(MapDefinition map, View pinned, Path artifact,
            String physicalIdentity, boolean stableDestinations, Executor cpu, Executor io, Runnable checkpoint) {
        int format = stableDestinations ? PagedNavigationFile.FORMAT_VERSION : PagedNavigationFile.SHARDED_ROUTED_FORMAT;
        return compileWitnesses(map, pinned, artifact, physicalIdentity, format, cpu, io, checkpoint, null);
    }

    public static CompletableFuture<RoadWitnessSpool> compileWitnesses(MapDefinition map, View pinned, Path artifact,
            String physicalIdentity, int format, Executor cpu, Executor io,
            Runnable checkpoint, Consumer<AutoCloseable> cleanupAdmission) {
        var work = new NavigationCompileSteps<RoadWitnessSpool>(cpu, io, checkpoint, cleanupAdmission);
        work.io(() -> {
            var physical = work.own(ShardedNavigationFile.open(artifact, physicalIdentity, checkpoint));
            var scratch = artifact.getParent();
            var writer = work.own(RoadWitnessSpool.open(scratch, PagedNavigationFile.stableDestinations(format), checkpoint));
            compilePinned(map, pinned, physical, scratch, format, checkpoint, writer, work, issues -> {
                work.close(physical);
                var spool = writer.finish(issues);
                work.transfer(writer);
                work.complete(spool);
            });
        });
        return work.result();
    }

    private static void compilePinned(MapDefinition map, View pinned, ShardedNavigationFile physical, Path scratch,
            int format, Runnable checkpoint, Output output, NavigationCompileSteps<?> work,
            NavigationCompileSteps.Result<List<ValidationIssue>> done) throws IOException {
        boolean authoredRequired = !pinned.routingPolicy().permitsPhysicalFallback();
        boolean corridorProofs = PagedNavigationFile.corridorEnvelopes(format);
        boolean stableDestinations = PagedNavigationFile.stableDestinations(format);
        if (corridorProofs != authoredRequired
                || corridorProofs && (!stableDestinations || !(output instanceof ProvenWitnessOutput)))
            throw new IOException("Pinned routing policy requires its matching staged witness format");
        var routes = new RouteInput(new CompilationNavigationPages(physical, checkpoint), scratch, checkpoint);
        var compiler = work.own(new PinnedPathNetworkCompiler(map, pinned, routes, stableDestinations, output, corridorProofs,
            PagedNavigationFile.allAutomaticApproaches(format), work));
        compiler.compile(issues -> {
            work.close(compiler);
            done.accept(issues);
        });
    }

    private static List<ValidationIssue> compileTo(MapDefinition map, CompilationNavigationPages pages,
            Path scratch, int format, Runnable checkpoint, Output output) throws IOException {
        var bindingIssues = PathBindingValidation.issues(map);
        if (!bindingIssues.isEmpty()) throw new MapCompilationException(bindingIssues);
        if (!map.paths().hasAuthoredIntent()) return List.of();

        var input = NavigationValidationInput.from(map);
        var subjects = new HashMap<DestinationKey, PathIssueSubject.Binding>();
        var issues = new ArrayList<ValidationIssue>();
        var points = bindPoints(map, pages, issues, checkpoint);
        for (var binding : map.paths().destinationBindings()) {
            var key = binding.objectId() == null ? binding.destination() : input.objectKeys().get(binding.objectId());
            var subject = new PathIssueSubject.Binding(key, binding.objectId());
            subjects.put(key, subject);
            for (var id : binding.pointIds()) {
                if (!points.containsKey(id)) {
                    var point = map.paths().requirePoint(id);
                    var position = new Vec3(point.x(), point.y(), point.z());
                    issues.add(bindingIssue("binding_unsupported_point", subject, id, position));
                }
            }
        }
        if (!issues.isEmpty()) throw new MapCompilationException(issues);
        output.points(List.copyOf(points.values()));

        var routes = new RouteInput(pages, scratch, checkpoint);
        var connections = new PathConnectionCompiler(routes);
        for (var link : map.paths().links()) {
            checkpoint.run();
            var from = points.get(link.fromId());
            var to = points.get(link.toId());
            compileDirection(link, from, to, connections, output, issues::add);
            if (link.direction() == PathLink.Direction.BOTH) {
                compileDirection(link, to, from, connections, output, issues::add);
            }
        }
        if (!issues.isEmpty()) throw new MapCompilationException(issues);

        checkCoverage(points, map.paths().links(), issues, checkpoint);
        var destinations = new LinkedHashMap<DestinationKey, PositionRegion>();
        for (var target : input.destinations()) destinations.putIfAbsent(DestinationKey.of(target), target);
        var explicit = input.approvedApproaches();
        var compiler = new PathTerminalCompiler(routes, PagedNavigationFile.allAutomaticApproaches(format));
        for (var entry : destinations.entrySet()) {
            var key = entry.getKey();
            var target = entry.getValue();
            var approved = explicit.get(key);
            var candidates = approved == null ? points.values() : approved.stream().map(points::get).toList();
            var exits = compiler.compile(key, target, candidates, approved != null, output);
            if (approved != null) {
                var reached = new HashSet<>(exits);
                for (var candidate : candidates) {
                    if (!reached.contains(candidate)) {
                        issues.add(bindingIssue("binding_unreachable_point", subjects.get(key), candidate.id(), candidate.position()));
                    }
                }
            } else if (exits.isEmpty()) {
                issues.add(issue(IssueSeverity.WARNING, "missing_approach", new Vec3(target.x(), target.y(), target.z()), null, List.of()));
            }
            if (!exits.isEmpty()) checkDirectedCoverage(points, map.paths().links(), exits, key, issues, checkpoint);
        }
        if (issues.stream().anyMatch(issue -> issue.severity() == IssueSeverity.ERROR)) throw new MapCompilationException(issues);
        return List.copyOf(issues);
    }

    private static Map<UUID, Point> bindPoints(MapDefinition map, CompilationNavigationPages pages,
            List<ValidationIssue> issues, Runnable checkpoint) throws IOException {
        var points = new LinkedHashMap<UUID, Point>();
        var boundary = NavigationBoundaryClearance.compile(map.playArea(), map.boundaryContract());
        for (var point : map.paths().points()) {
            checkpoint.run();
            var bound = bindPoint(map, boundary, pages, point, issues::add);
            if (bound != null) points.put(point.id(), bound);
        }
        return points;
    }

    static Point bindPoint(MapDefinition map, CompiledMovementPlan boundary, CompilationNavigationPages pages,
            PathPoint point, Consumer<ValidationIssue> issueSink) throws IOException {
        var position = authoredPosition(map, boundary, point, issueSink);
        if (position == null) return null;
        return boundPoint(point, position, pages.exactGround(position), issueSink);
    }

    static Vec3 authoredPosition(MapDefinition map, CompiledMovementPlan boundary, PathPoint point,
            Consumer<ValidationIssue> issueSink) {
        var position = new Vec3(point.x(), point.y(), point.z());
        if (Math.abs(point.x()) > 30_000_000 || Math.abs(point.z()) > 30_000_000 || Math.abs(point.y()) > 4096
                || !map.verticalBounds().contains(point.y())
                || !boundary.contains(NavigationBoundaryClearance.body(point.x(), point.z()))) {
            issueSink.accept(issue(IssueSeverity.ERROR, "point_outside_bounds", position, new PathIssueSubject.Point(point.id()), List.of()));
            return null;
        }
        return position;
    }

    static Point boundPoint(PathPoint point, Vec3 position, NavigationNodeRef ref, Consumer<ValidationIssue> issueSink) {
        if (ref == null) {
            issueSink.accept(issue(IssueSeverity.ERROR, "unsupported_point", position, new PathIssueSubject.Point(point.id()), List.of()));
            return null;
        }
        return new Point(point.id(), position, ref);
    }

    static void compileDirection(PathLink link, Point from, Point to, PathConnectionCompiler compiler,
            Output output, Consumer<ValidationIssue> issueSink) throws IOException {
        if (!compiler.compile(link, from, to, output)) {
            issueSink.accept(unreachableConnection(link, from, to));
        }
    }

    static ValidationIssue unreachableConnection(PathLink link, Point from, Point to) {
        return issue(IssueSeverity.ERROR, "unreachable_connection", from.position(),
            new PathIssueSubject.Link(link.id()), List.of(coordinates(from.position()), coordinates(to.position())));
    }

    private static void checkDirectedCoverage(Map<UUID, Point> points, List<PathLink> links, List<Point> exits,
            DestinationKey destination, List<ValidationIssue> issues, Runnable checkpoint) {
        var predecessors = new HashMap<UUID, List<UUID>>();
        var linked = new HashSet<UUID>();
        for (var link : links) {
            checkpoint.run();
            linked.add(link.fromId());
            linked.add(link.toId());
            predecessors.computeIfAbsent(link.toId(), ignored -> new ArrayList<>()).add(link.fromId());
            if (link.direction() == PathLink.Direction.BOTH) {
                predecessors.computeIfAbsent(link.fromId(), ignored -> new ArrayList<>()).add(link.toId());
            }
        }

        var seen = new HashSet<UUID>();
        var queue = new ArrayDeque<UUID>();
        for (var exit : exits) {
            queue.add(exit.id());
            seen.add(exit.id());
        }
        while (!queue.isEmpty()) {
            checkpoint.run();
            for (var predecessor : predecessors.getOrDefault(queue.remove(), List.of())) {
                if (seen.add(predecessor)) queue.add(predecessor);
            }
        }

        var affected = points.values().stream().filter(point -> linked.contains(point.id()) && !seen.contains(point.id())).toList();
        if (!affected.isEmpty()) {
            var first = affected.getFirst();
            issues.add(issue(IssueSeverity.WARNING, "unreachable_exit", first.position(), new PathIssueSubject.Point(first.id()),
                List.of(Integer.toString(affected.size()), destination.digest())));
        }
    }

    private static void checkCoverage(Map<UUID, Point> points, List<PathLink> links,
            List<ValidationIssue> issues, Runnable checkpoint) {
        var neighbors = new HashMap<UUID, List<UUID>>();
        for (var link : links) {
            checkpoint.run();
            neighbors.computeIfAbsent(link.fromId(), ignored -> new ArrayList<>()).add(link.toId());
            neighbors.computeIfAbsent(link.toId(), ignored -> new ArrayList<>()).add(link.fromId());
        }
        var seen = new HashSet<UUID>();
        var queue = new ArrayDeque<UUID>();
        int components = 0;
        for (var point : points.values()) {
            checkpoint.run();
            if (!seen.add(point.id())) continue;
            var subject = new PathIssueSubject.Point(point.id());
            if (!neighbors.containsKey(point.id())) {
                issues.add(issue(IssueSeverity.WARNING, "isolated_point", point.position(), subject, List.of()));
                continue;
            }
            if (++components > 1) {
                issues.add(issue(IssueSeverity.WARNING, "disconnected_component", point.position(), subject, List.of()));
            }
            queue.add(point.id());
            while (!queue.isEmpty()) {
                checkpoint.run();
                for (var neighbor : neighbors.get(queue.remove())) {
                    if (seen.add(neighbor)) queue.add(neighbor);
                }
            }
        }
    }

    static ValidationIssue issue(IssueSeverity severity, String code, Vec3 position,
            PathIssueSubject subject, List<String> arguments) {
        return new ValidationIssue(severity, "map.paths." + code, "paths", arguments,
            IssueLocation.from(BlockPos.containing(position)), subject);
    }

    static ValidationIssue bindingIssue(String code, PathIssueSubject.Binding destination, UUID point, Vec3 position) {
        return new ValidationIssue(IssueSeverity.ERROR, "map.paths." + code, "paths.binding." + point,
            List.of(coordinates(position)), IssueLocation.from(BlockPos.containing(position)), destination);
    }

    private static String coordinates(Vec3 position) {
        return "%.2f, %.2f, %.2f".formatted(position.x, position.y, position.z);
    }
}
