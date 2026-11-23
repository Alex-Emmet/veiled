package net.methanium.veiled.infrastructure.navigation.compilation;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBoundaryClearance;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Connection;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Point;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Terminal;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.spatial.SpatialDestinations;
import net.methanium.veiled.map.validation.IssueLocation;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.MapCompilationException;
import net.methanium.veiled.map.validation.PathIssueSubject;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public final class PathNetworkCompiler {
    public interface Output {
        void points(List<Point> points) throws IOException;
        void connection(Connection connection) throws IOException;
        void terminal(Terminal terminal) throws IOException;
    }

    private PathNetworkCompiler() {}

    public static List<ValidationIssue> compileTo(CapturedMapGeometry geometry, PagedNavigationFile physical,
            Runnable checkpoint, Output output) throws IOException {
        var map = geometry.definition();
        if (map.paths().points().isEmpty()) return List.of();

        var issues = new ArrayList<ValidationIssue>();
        var pages = new CompilationNavigationPages(physical, checkpoint);
        var points = bindPoints(geometry, pages, issues, checkpoint);
        if (!issues.isEmpty()) throw new MapCompilationException(issues);
        output.points(List.copyOf(points.values()));

        var tracer = new WalkingPathTracer(geometry);
        for (var link : map.paths().links()) {
            checkpoint.run();
            var from = points.get(link.fromId());
            var to = points.get(link.toId());
            compileDirection(link, from, to, tracer, output, issues, checkpoint);
            if (link.direction() == PathLink.Direction.BOTH) {
                compileDirection(link, to, from, tracer, output, issues, checkpoint);
            }
        }
        if (!issues.isEmpty()) throw new MapCompilationException(issues);

        checkCoverage(points, map.paths().links(), issues, checkpoint);
        var destinations = new LinkedHashMap<DestinationKey, PositionRegion>();
        for (var target : SpatialDestinations.required(map)) destinations.putIfAbsent(DestinationKey.of(target), target);
        var compiler = new PathTerminalCompiler(pages, checkpoint);
        for (var entry : destinations.entrySet()) {
            var target = entry.getValue();
            if (!compiler.compile(entry.getKey(), target, points.values(), output)) {
                issues.add(issue(IssueSeverity.WARNING, "missing_approach", new Vec3(target.x(), target.y(), target.z()), null, List.of()));
            }
        }
        return List.copyOf(issues);
    }

    private static Map<UUID, Point> bindPoints(CapturedMapGeometry geometry, CompilationNavigationPages pages,
            List<ValidationIssue> issues, Runnable checkpoint) throws IOException {
        var points = new LinkedHashMap<UUID, Point>();
        var map = geometry.definition();
        var boundary = NavigationBoundaryClearance.compile(map.playArea());
        for (var point : map.paths().points()) {
            checkpoint.run();
            var position = new Vec3(point.x(), point.y(), point.z());
            var subject = new PathIssueSubject.Point(point.id());
            if (Math.abs(point.x()) > 30_000_000 || Math.abs(point.z()) > 30_000_000 || Math.abs(point.y()) > 4096
                    || !map.verticalBounds().contains(point.y())
                    || !boundary.contains(NavigationBoundaryClearance.body(point.x(), point.z()))) {
                issues.add(issue(IssueSeverity.ERROR, "point_outside_bounds", position, subject, List.of()));
                continue;
            }
            var pageId = NavigationPageId.containing(position);
            var page = pages.page(pageId);
            if (page != null) {
                for (var node : page.nodes()) {
                    if (node.geometry().kind() == NavigationNodeKind.GROUND && position.equals(node.geometry().position())) {
                        points.put(point.id(), new Point(point.id(), position, new NavigationNodeRef(pageId, node.geometry().id())));
                        break;
                    }
                }
            }
            if (!points.containsKey(point.id())) {
                issues.add(issue(IssueSeverity.ERROR, "unsupported_point", position, subject, List.of()));
            }
        }
        return points;
    }

    private static void compileDirection(PathLink link, Point from, Point to, WalkingPathTracer tracer,
            Output output, List<ValidationIssue> issues, Runnable checkpoint) throws IOException {
        try {
            output.connection(new Connection(link.id(), from.id(), to.id(), tracer.trace(from.position(), to.position(), checkpoint)));
        } catch (WalkingPathTracer.Failure failure) {
            issues.add(issue(IssueSeverity.ERROR, failure.getMessage(), failure.position(),
                new PathIssueSubject.Link(link.id()), List.of(coordinates(from.position()), coordinates(to.position()))));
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

    private static ValidationIssue issue(IssueSeverity severity, String code, Vec3 position,
            PathIssueSubject subject, List<String> arguments) {
        return new ValidationIssue(severity, "map.paths." + code, "paths", arguments,
            IssueLocation.from(BlockPos.containing(position)), subject);
    }

    private static String coordinates(Vec3 position) {
        return "%.2f, %.2f, %.2f".formatted(position.x, position.y, position.z);
    }
}
