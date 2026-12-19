package net.methanium.veiled.infrastructure.navigation.compilation;

import static net.methanium.veiled.infrastructure.navigation.compilation.PathNetworkCompiler.*;
import static net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex.key;
import static net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex.number;
import static net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput.MAX_FINAL_APPROACH_COST;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBoundaryClearance;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.compilation.NavigationCompileSteps.Result;
import net.methanium.veiled.infrastructure.navigation.compilation.NavigationCompileSteps.Step;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Point;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.PathSourceRepository.Allowance;
import net.methanium.veiled.map.persistence.PathSourceRepository.Cell;
import net.methanium.veiled.map.persistence.PathSourceRepository.Configuration;
import net.methanium.veiled.map.persistence.PathSourceRepository.Kind;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Direction;
import net.methanium.veiled.map.persistence.AuthoredNavigation.RequiredRoute;
import net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalArcRef;
import net.methanium.veiled.map.persistence.PathSourceRepository.Destination;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.methanium.veiled.map.persistence.PathSourceScan;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.MapCompilationException;
import net.methanium.veiled.map.validation.PathIssueSubject;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.world.phys.Vec3;
import org.h2.mvstore.MVMap;

final class PinnedPathNetworkCompiler implements AutoCloseable {
    private static final Allowance PAGE = new Allowance(64, 64 * 1024, 128);
    private static final int ISSUES_PER_SEVERITY = 128;
    private static final byte[] PRESENT = new byte[0];

    private final MapDefinition map;
    private final View source;
    private final RouteInput routes;
    private final Output output;
    private final NavigationCompileSteps<?> work;
    private final boolean stableDestinations;
    private final boolean allAutomaticApproaches;
    private final PathNetworkCompiler.ProvenWitnessOutput proofs;
    private final NavigationScratchIndex index;
    private final MVMap<String, byte[]> points;
    private final MVMap<String, byte[]> columns;
    private final MVMap<String, byte[]> explicit;
    private final MVMap<String, byte[]> destinations;
    private final MVMap<String, byte[]> visited;
    private final MVMap<String, byte[]> queue;
    private final RequiredRouteCoverage requiredCoverage;
    private final List<ValidationIssue> warnings = new ArrayList<>();
    private final List<ValidationIssue> errors = new ArrayList<>();
    private long suppressedWarnings, suppressedErrors;
    private long queueRead, queueWrite;

    PinnedPathNetworkCompiler(MapDefinition map, View source, RouteInput routes,
            boolean stableDestinations, Output output, boolean corridorProofs, boolean allAutomaticApproaches,
            NavigationCompileSteps<?> work) throws IOException {
        this.map = map;
        this.source = source;
        this.routes = routes;
        this.output = output;
        this.work = work;
        this.stableDestinations = stableDestinations;
        this.allAutomaticApproaches = allAutomaticApproaches;
        proofs = corridorProofs ? (PathNetworkCompiler.ProvenWitnessOutput) output : null;
        index = new NavigationScratchIndex(routes.scratch());
        try {
            points = index.map("bound-points");
            columns = index.map("point-columns");
            explicit = index.map("explicit-targets");
            destinations = index.map("compiled-targets");
            visited = index.map("coverage-visited");
            queue = index.map("coverage-queue");
            requiredCoverage = corridorProofs ? new RequiredRouteCoverage(source, work, index, this::record) : null;
        } catch (RuntimeException failure) {
            ResourceCleanup.closeAfterFailure(index, failure);
            throw failure;
        }
    }

    void compile(Result<List<ValidationIssue>> done) throws IOException {
        var boundary = NavigationBoundaryClearance.compile(map.playArea(), map.boundaryContract());
        var scan = new PathSourceScan<>(source.revision(), source::points, PAGE);
        Step bind = () -> bindPoints(scan, boundary, () -> validateBindings(() -> compileLinks(done)));
        if (proofs == null) bind.run();
        else visit((after, allowance) -> source.authored(Kind.REQUIRED_ROUTE, after, allowance), (row, next) -> {
            if (!(row instanceof RequiredRoute route)) throw new IOException("Invalid required navigation route row");
            requiredCoverage.register(route);
            next.run();
        }, () -> {
            sourceErrors();
            bind.run();
        });
    }

    private void bindPoints(PathSourceScan<PathPoint> scan, CompiledMovementPlan boundary, Step done) throws IOException {
        if (scan.exhausted()) {
            done.run();
            return;
        }

        var batch = new ArrayList<Point>(PAGE.rows());
        rows(scan.nextPage().iterator(), (PathPoint point, Step next) -> {
            var position = authoredPosition(map, boundary, point, this::record);
            if (position == null) {
                next.run();
                return;
            }
            bindPoint(point, position, NavigationPageId.containing(position), 0, bound -> {
                if (bound != null) {
                    var record = encode(bound);
                    if (points.putIfAbsent(key(bound.id()), record) != null) throw new IOException("Repeated pinned road point " + bound.id());
                    columns.put(column(Cell.containing(point).x()) + key(bound.id()), record);
                    batch.add(bound);
                }
                next.run();
            });
        }, () -> {
            index.flush();
            output.points(batch);
            work.io(() -> bindPoints(scan, boundary, done));
        });
    }

    private void bindPoint(PathPoint point, Vec3 position, NavigationPageId coordinate, long shard, Result<Point> done)
            throws IOException {
        var page = routes.pages().nodes(coordinate, shard);
        if (page == null) {
            done.accept(boundPoint(point, position, null, this::record));
            return;
        }
        for (var entry : page.entries()) {
            var node = entry.geometry();
            if (node.kind() == NavigationNodeKind.GROUND && position.equals(node.position())) {
                done.accept(boundPoint(point, position, new NavigationNodeRef(coordinate, shard, node.id()), this::record));
                return;
            }
        }
        work.io(() -> bindPoint(point, position, coordinate, shard + 1, done));
    }

    private void compileLinks(Result<List<ValidationIssue>> done) throws IOException {
        sourceErrors();
        var connections = new PathConnectionCompiler(routes);
        visit(source::links, (link, next) -> {
            var from = point(link.fromId());
            var to = point(link.toId());
            if (from.position().equals(to.position())) throw new IOException("Coincident pinned road link endpoints " + link.id());

            compileDirection(connections, link, from, to, () -> {
                if (link.direction() == PathLink.Direction.BOTH) compileDirection(connections, link, to, from, next);
                else next.run();
            });
        }, () -> {
            sourceErrors();
            checkCoverage(points.keyIterator(null), 0, () -> compileDestinations(done));
        });
    }

    private void compileDirection(PathConnectionCompiler connections, PathLink link, Point from, Point to, Step done)
            throws IOException {
        Result<Boolean> finish = reached -> {
            if (!reached) record(unreachableConnection(link, from, to));
            done.run();
        };
        if (proofs == null) {
            connections.compile(link, from, to, output, work, finish);
            return;
        }

        var direction = from.id().equals(link.fromId()) ? Direction.FORWARD : Direction.REVERSE;
        var request = AuthoredCorridorInputs.link(source, link, direction, from, to, NavigationMovementProfile.V6);
        if (request.isEmpty()) finish.accept(false);
        else compileProven(connections, from, request.get(), () -> proofs.beginProvenConnection(link.id(), from, to),
            () -> requiredCoverage.connection(from.id(), to.id()), finish);
    }

    private void compileDestinations(Result<List<ValidationIssue>> done) throws IOException {
        Step finish = () -> {
            sourceErrors();
            done.accept(withSuppressed(warnings, IssueSeverity.WARNING, suppressedWarnings));
        };
        Step completed = requiredCoverage == null ? finish : () -> {
            sourceErrors();
            requiredCoverage.verify(finish);
        };
        if (points.isEmpty() && explicit.isEmpty()) {
            completed.run();
            return;
        }
        if (proofs == null) {
            var terminals = new PathTerminalCompiler(routes, allAutomaticApproaches);
            visit(source::destinations, (destination, next) -> compileDestination(destination, terminals, next), finish);
        } else {
            var connections = new PathConnectionCompiler(routes);
            visit(source::destinations, (destination, next) -> compileProvenDestination(destination, connections, next), completed);
        }
    }

    private void compileProvenDestination(Destination destination, PathConnectionCompiler connections, Step done)
            throws IOException {
        var target = compiledTarget(destination);
        var key = destinationKey(target);
        if (!configured(destination)) {
            record(issue(IssueSeverity.WARNING, "missing_approach",
                new Vec3(target.x(), target.y(), target.z()), null, List.of()));
            done.run();
            return;
        }

        resetCoverage();
        var subject = new PathIssueSubject.Binding(DestinationKey.of(target), destination.id());
        visit((after, allowance) -> source.approaches(destination.id(), after, allowance), (approach, next) -> {
            var from = point(approach.pointId());
            var request = AuthoredCorridorInputs.approach(source, approach, destination, from, NavigationMovementProfile.V6);
            Result<Boolean> finish = reached -> {
                if (reached) enqueue(from.id());
                else record(bindingIssue("binding_unreachable_point", subject, from.id(), from.position()));
                next.run();
            };
            if (request.isEmpty()) finish.accept(false);
            else compileProven(connections, from, request.get(), () -> proofs.beginProvenTerminal(from, key, target),
                () -> requiredCoverage.terminal(destination.id(), from.id()), finish);
        }, () -> traverse(true, () -> checkDirectedCoverage(key, points.keyIterator(null), null, 0, done)));
    }

    private void compileProven(PathConnectionCompiler compiler, Point from, LinearAuthoredCorridor.Request request,
            Step begin, Step portalFreeWitness, Result<Boolean> done) throws IOException {
        compiler.compileAuthored(from, request, new PathConnectionCompiler.AuthoredOutput() {
            private boolean portalFree = requiredCoverage.active();

            @Override public void begin(NavigationNodeRef reached) throws IOException { begin.run(); }

            @Override public void accept(PhysicalArcRef arc, LinearAuthoredCorridor.Proof proof) throws IOException {
                if (portalFree) routes.pages().emit(arc, (witness, piece) -> portalFree = piece.portals().isEmpty());
                proofs.accept(arc, proof.evidence());
            }

            @Override public void end() throws IOException {
                proofs.endRoute();
                if (portalFree) portalFreeWitness.run();
            }
        }, work, done);
    }

    private void validateBindings(Step done) throws IOException {
        visit(source::destinations, (destination, next) -> {
            var target = destinationKey(compiledTarget(destination));
            String record = "target/" + target.digest();
            if (destinations.putIfAbsent(record, idBytes(destination.id())) != null) {
                destinations.put(record, PRESENT);
            }
            if (configured(destination)) explicit.putIfAbsent(target.digest(), PRESENT);
            index.changed();
            next.run();
        }, () -> validatePolicies(done));
    }

    private void validatePolicies(Step done) throws IOException {
        visit(source::destinations, (destination, next) -> {
            if (!configured(destination)) {
                next.run();
                return;
            }

            var target = destinationKey(compiledTarget(destination));
            var subject = new PathIssueSubject.Binding(DestinationKey.of(destination.target()), destination.id());
            if (destinations.get("target/" + target.digest()).length == 0) {
                record(new ValidationIssue(IssueSeverity.ERROR, "map.paths.binding_ambiguous_destination", "paths", List.of(), null, subject));
            }
            var scan = new PathSourceScan<>(source.revision(),
                (after, allowance) -> source.approaches(destination.id(), after, allowance), PAGE);
            work.io(() -> any(scan, found -> {
                if (!found) record(new ValidationIssue(IssueSeverity.ERROR, "map.paths.binding_empty", "paths", List.of(), null, subject));
                next.run();
            }));
        }, () -> validateApproaches(done));
    }

    private void validateApproaches(Step done) throws IOException {
        visit(source::approaches, (approach, next) -> {
            var destination = source.destination(approach.destinationId()).orElse(null);
            if (destination == null) {
                record(new ValidationIssue(IssueSeverity.ERROR, "map.paths.binding_missing_destination",
                    "paths.binding." + approach.destinationId()));
            } else {
                if (!configured(destination)) throw new IOException("Unexpected approval for automatic destination " + destination.id());
                if (!points.containsKey(key(approach.pointId()))) {
                    var subject = new PathIssueSubject.Binding(DestinationKey.of(destination.target()), destination.id());
                    var authored = source.point(approach.pointId()).orElse(null);
                    if (authored == null) {
                        record(new ValidationIssue(IssueSeverity.ERROR, "map.paths.binding_missing_points", "paths", List.of("1"), null, subject));
                    } else {
                        record(bindingIssue("binding_unsupported_point", subject, authored.id(), new Vec3(authored.x(), authored.y(), authored.z())));
                    }
                }
            }
            next.run();
        }, done);
    }

    private void compileDestination(Destination destination, PathTerminalCompiler terminals, Step done) throws IOException {
        var target = compiledTarget(destination);
        var key = destinationKey(target);
        boolean approved = explicit.containsKey(key.digest());
        if (destinations.putIfAbsent("emitted/" + key.digest(), PRESENT) != null) {
            done.run();
            return;
        }
        index.changed();

        resetCoverage();
        PathTerminalCompiler.Points candidates;
        Result<Point> unreachable;
        if (approved) {
            var subject = new PathIssueSubject.Binding(DestinationKey.of(target), destination.id());
            candidates = (visitor, complete) -> visit((after, allowance) -> source.approaches(destination.id(), after, allowance),
                (approach, next) -> visitor.accept(point(approach.pointId()), next), complete);
            unreachable = point -> record(bindingIssue("binding_unreachable_point", subject, point.id(), point.position()));
        } else {
            candidates = (visitor, complete) -> nearby(target, visitor, complete);
            unreachable = point -> {};
        }
        terminals.compileBounded(key, target, candidates, approved, output, point -> enqueue(point.id()), unreachable, work, () -> {
            if (queueWrite == 0) {
                if (!approved) record(issue(IssueSeverity.WARNING, "missing_approach",
                    new Vec3(target.x(), target.y(), target.z()), null, List.of()));
                done.run();
            } else {
                traverse(true, () -> checkDirectedCoverage(key, points.keyIterator(null), null, 0, done));
            }
        });
    }

    private PositionRegion compiledTarget(Destination destination) {
        return stableDestinations ? new PositionRegion(destination.target().target(), destination.id()) : destination.target();
    }

    private DestinationKey destinationKey(PositionRegion target) {
        return stableDestinations ? DestinationKey.authored(target) : DestinationKey.of(target);
    }

    private boolean configured(Destination destination) {
        return source.policy(destination.id()).map(policy -> policy.configuration() == Configuration.EXPLICIT).orElse(false);
    }

    private void nearby(PositionRegion target, PathTerminalCompiler.PointRow visitor, Step done) throws IOException {
        double horizontal = target.radius() + MAX_FINAL_APPROACH_COST;
        double vertical = target.target().verticalTolerance() + MAX_FINAL_APPROACH_COST;
        var min = Cell.containing(target.x() - horizontal, target.y() - vertical, target.z() - horizontal);
        var max = Cell.containing(target.x() + horizontal, target.y() + vertical, target.z() + horizontal);
        if (max.x() - min.x() <= 7 && max.y() - min.y() <= 7 && max.z() - min.z() <= 7) {
            visitCells(min, min, max, visitor, done);
        } else {
            var cursor = columns.keyIterator(column(min.x()));
            visitColumns(cursor, column(max.x() + 1), target, horizontal, vertical, visitor, done);
        }
    }

    private void visitCells(Cell cell, Cell min, Cell max, PathTerminalCompiler.PointRow visitor, Step done) throws IOException {
        if (cell == null) {
            done.run();
            return;
        }

        Cell nextCell;
        if (cell.z() < max.z()) nextCell = new Cell(cell.x(), cell.y(), cell.z() + 1);
        else if (cell.y() < max.y()) nextCell = new Cell(cell.x(), cell.y() + 1, min.z());
        else if (cell.x() < max.x()) nextCell = new Cell(cell.x() + 1, min.y(), min.z());
        else nextCell = null;
        visit((after, allowance) -> source.points(cell, after, allowance),
            (point, next) -> visitor.accept(point(point.id()), next), () -> visitCells(nextCell, min, max, visitor, done));
    }

    private void visitColumns(Iterator<String> cursor, String end, PositionRegion target, double horizontal, double vertical,
            PathTerminalCompiler.PointRow visitor, Step done) throws IOException {
        if (!cursor.hasNext()) {
            done.run();
            return;
        }
        String key = cursor.next();
        if (key.compareTo(end) >= 0) {
            done.run();
            return;
        }

        var point = decode(columns.get(key));
        Step next = () -> work.io(() -> visitColumns(cursor, end, target, horizontal, vertical, visitor, done));
        if (Math.abs(point.position().y - target.y()) <= vertical && Math.abs(point.position().z - target.z()) <= horizontal) {
            visitor.accept(point, next);
        } else next.run();
    }

    private void checkCoverage(Iterator<String> all, long components, Step done) throws IOException {
        if (!all.hasNext()) {
            done.run();
            return;
        }
        var point = decode(points.get(all.next()));
        if (!mark(point.id())) {
            work.io(() -> checkCoverage(all, components, done));
            return;
        }

        linked(point.id(), linked -> {
            var subject = new PathIssueSubject.Point(point.id());
            if (!linked) {
                record(issue(IssueSeverity.WARNING, "isolated_point", point.position(), subject, List.of()));
                work.io(() -> checkCoverage(all, components, done));
            } else {
                long next = components + 1;
                if (next > 1) record(issue(IssueSeverity.WARNING, "disconnected_component", point.position(), subject, List.of()));
                append(point.id());
                traverse(false, () -> work.io(() -> checkCoverage(all, next, done)));
            }
        });
    }

    private void checkDirectedCoverage(DestinationKey destination, Iterator<String> all, Point first, long affected, Step done)
            throws IOException {
        if (!all.hasNext()) {
            if (first != null) record(issue(IssueSeverity.WARNING, "unreachable_exit", first.position(),
                new PathIssueSubject.Point(first.id()), List.of(Long.toString(affected), destination.digest())));
            done.run();
            return;
        }

        String key = all.next();
        if (visited.containsKey(key)) {
            work.io(() -> checkDirectedCoverage(destination, all, first, affected, done));
        } else {
            var point = decode(points.get(key));
            linked(point.id(), linked -> work.io(() -> checkDirectedCoverage(destination, all,
                first == null && linked ? point : first, linked ? Math.incrementExact(affected) : affected, done)));
        }
    }

    private void linked(UUID id, Result<Boolean> done) {
        var scan = new PathSourceScan<>(source.revision(), (after, allowance) -> source.incidentLinks(id, after, allowance), PAGE);
        work.io(() -> any(scan, done));
    }

    private void any(PathSourceScan<?> scan, Result<Boolean> done) throws IOException {
        if (scan.exhausted()) done.accept(false);
        else if (!scan.nextPage().isEmpty()) done.accept(true);
        else work.io(() -> any(scan, done));
    }

    private void traverse(boolean reverse, Step done) throws IOException {
        if (queueRead >= queueWrite) {
            done.run();
            return;
        }

        UUID id = readId(ByteBuffer.wrap(queue.remove(number(queueRead++))));
        index.changed();
        visit((after, allowance) -> source.incidentLinks(id, after, allowance), (link, next) -> {
            if (link.toId().equals(id)) enqueue(link.fromId());
            else if (!reverse || link.direction() == PathLink.Direction.BOTH) enqueue(link.toId());
            next.run();
        }, () -> work.io(() -> traverse(reverse, done)));
    }

    private void resetCoverage() {
        index.clear(visited);
        index.clear(queue);
        queueRead = 0;
        queueWrite = 0;
    }

    private boolean mark(UUID id) {
        boolean added = visited.putIfAbsent(key(id), PRESENT) == null;
        if (added) index.changed();
        return added;
    }

    private void enqueue(UUID id) {
        if (mark(id)) append(id);
    }

    private void append(UUID id) {
        queue.put(number(queueWrite), idBytes(id));
        queueWrite = Math.incrementExact(queueWrite);
        index.changed();
    }

    private Point point(UUID id) throws IOException {
        var bytes = points.get(key(id));
        if (bytes == null) throw new IOException("Missing pinned road point " + id);
        return decode(bytes);
    }

    private void sourceErrors() {
        if (errors.isEmpty()) return;
        var found = new ArrayList<>(withSuppressed(warnings, IssueSeverity.WARNING, suppressedWarnings));
        found.addAll(withSuppressed(errors, IssueSeverity.ERROR, suppressedErrors));
        throw new MapCompilationException(found);
    }

    private void record(ValidationIssue issue) {
        boolean error = issue.severity() == IssueSeverity.ERROR;
        var sample = error ? errors : warnings;
        if (sample.size() < ISSUES_PER_SEVERITY) sample.add(issue);
        else if (error) suppressedErrors = Math.incrementExact(suppressedErrors);
        else suppressedWarnings = Math.incrementExact(suppressedWarnings);
    }

    private static List<ValidationIssue> withSuppressed(List<ValidationIssue> sample, IssueSeverity severity, long count) {
        if (count != 0) {
            sample.add(new ValidationIssue(severity, "map.paths.additional_issues", "paths", List.of(Long.toString(count))));
        }
        return List.copyOf(sample);
    }

    @FunctionalInterface
    private interface Row<T> {
        void accept(T value, Step next) throws IOException;
    }

    private <T> void visit(PathSourceScan.Read<T> read, Row<T> visitor, Step done) {
        var scan = new PathSourceScan<>(source.revision(), read, PAGE);
        work.io(() -> page(scan, visitor, done));
    }

    private <T> void page(PathSourceScan<T> scan, Row<T> visitor, Step done) throws IOException {
        if (scan.exhausted()) done.run();
        else rows(scan.nextPage().iterator(), visitor, () -> work.io(() -> page(scan, visitor, done)));
    }

    private <T> void rows(Iterator<T> cursor, Row<T> visitor, Step done) throws IOException {
        if (cursor.hasNext()) visitor.accept(cursor.next(), () -> work.io(() -> rows(cursor, visitor, done)));
        else done.run();
    }

    private static String column(long x) {
        return number(x ^ Long.MIN_VALUE);
    }

    private static byte[] encode(Point point) {
        var position = point.position();
        var ref = point.binding();
        return ByteBuffer.allocate(60).put(idBytes(point.id())).putDouble(position.x).putDouble(position.y).putDouble(position.z)
            .putLong(ref.page().value()).putLong(ref.shard()).putInt(ref.localId()).array();
    }

    private static Point decode(byte[] record) {
        var buffer = ByteBuffer.wrap(record);
        var id = readId(buffer);
        var position = new Vec3(buffer.getDouble(), buffer.getDouble(), buffer.getDouble());
        return new Point(id, position, new NavigationNodeRef(new NavigationPageId(buffer.getLong()), buffer.getLong(), buffer.getInt()));
    }

    private static byte[] idBytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }

    private static UUID readId(ByteBuffer buffer) {
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    @Override public void close() throws IOException {
        index.close();
    }
}
