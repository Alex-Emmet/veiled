package net.methanium.veiled.map.persistence;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.map.authoring.MapEditorAction.PathEdit;
import net.methanium.veiled.map.authoring.PathCorridorEdit;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.NavigationRoutingPolicy;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.spatial.NamedLocation;
import net.methanium.veiled.map.spatial.SpatialMetadata;

public interface PathSourceRepository {
    record Revision(UUID mapId, long ordinal) {
        public Revision {
            Objects.requireNonNull(mapId);
            if (ordinal < 0) throw new IllegalArgumentException("Invalid source revision");
        }
    }

    record Allowance(int rows, long decodedBytes, int work) {
        public Allowance {
            if (rows < 1 || decodedBytes < 1 || work < 1) throw new IllegalArgumentException("Invalid read allowance");
        }
    }

    record Page<T>(Revision revision, List<T> values, long scannedThrough, boolean exhausted) {
        public Page {
            values = List.copyOf(values);
        }
    }

    record PositionedLink(PathLink link, PathPoint from, PathPoint to) {
        public PositionedLink {
            if (!link.fromId().equals(from.id()) || !link.toId().equals(to.id())) {
                throw new IllegalArgumentException("Source link endpoint IDs differ");
            }
        }
    }

    record Cell(long x, long y, long z) {
        public static final int SIZE = 32;

        public static Cell containing(PathPoint point) {
            return containing(point.x(), point.y(), point.z());
        }

        public static Cell containing(double x, double y, double z) {
            return new Cell(index(x), index(y), index(z));
        }

        private static long index(double coordinate) {
            double cell = Math.floor(Math.floor(coordinate) / SIZE);
            if (cell < Long.MIN_VALUE || cell >= 0x1p63) throw new IllegalArgumentException("Point outside cell index range");
            return (long) cell;
        }
    }

    enum Kind {
        POINT, LINK, DESTINATION, APPROACH, POLICY,
        ROUTING, CORRIDOR, CONTROL, GATE, ENTRY_REGION, ENTRY_BINDING, ORIGIN_DOMAIN, ORIGIN_MEMBER, REQUIRED_ROUTE;

        public boolean authoredNavigation() {
            return switch (this) {
                case POINT, LINK, DESTINATION, APPROACH, POLICY -> false;
                default -> true;
            };
        }
    }
    enum DestinationKind { LOCATION, MEETING, HOME, SPAWN, EXECUTION }
    record LocationPresentation(String id, String labelKey) {
        public LocationPresentation {
            SpatialMetadata.requireId(id);
            NamedLocation.requireLabelKey(labelKey);
        }
    }

    enum Configuration { UNCONFIGURED, EXPLICIT }

    sealed interface Value permits Point, Link, Destination, Approach, Policy, AuthoredNavigation.Row {
        UUID id();
        Kind kind();
    }

    record Point(PathPoint value) implements Value {
        public Point { Objects.requireNonNull(value); }
        @Override public UUID id() { return value.id(); }
        @Override public Kind kind() { return Kind.POINT; }
    }

    record Link(PathLink value) implements Value {
        public Link { Objects.requireNonNull(value); }
        @Override public UUID id() { return value.id(); }
        @Override public Kind kind() { return Kind.LINK; }
    }

    record Destination(UUID id, DestinationKind destinationKind, PositionRegion target,
                       Optional<LocationPresentation> presentation) implements Value {
        public Destination(UUID id, DestinationKind kind, PositionRegion target) {
            this(id, kind, target, Optional.empty());
        }

        public Destination {
            Objects.requireNonNull(id);
            Objects.requireNonNull(destinationKind);
            Objects.requireNonNull(target);
            Objects.requireNonNull(presentation);
            if ((destinationKind == DestinationKind.LOCATION) != presentation.isPresent()) {
                throw new IllegalArgumentException("Expected presentation only for a named location");
            }
        }

        @Override public Kind kind() { return Kind.DESTINATION; }
    }

    record Approach(UUID id, UUID destinationId, UUID pointId) implements Value {
        public Approach {
            Objects.requireNonNull(id);
            Objects.requireNonNull(destinationId);
            Objects.requireNonNull(pointId);
        }

        @Override public Kind kind() { return Kind.APPROACH; }
    }

    record Policy(UUID id, Configuration configuration) implements Value {
        public Policy {
            Objects.requireNonNull(id);
            Objects.requireNonNull(configuration);
        }

        @Override public Kind kind() { return Kind.POLICY; }
    }

    record Tombstone(Kind kind, UUID id) {
        public Tombstone {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(id);
            if (kind == Kind.POLICY) throw new IllegalArgumentException("Policies share destination identity");
        }
    }

    sealed interface Change permits Put, Delete {
        UUID id();
        Kind kind();
    }

    record Put(Value value) implements Change {
        public Put { Objects.requireNonNull(value); }
        @Override public UUID id() { return value.id(); }
        @Override public Kind kind() { return value.kind(); }
    }

    record Delete(Kind kind, UUID id) implements Change {
        public Delete {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(id);
        }
    }

    sealed interface Operation permits Edit, PathCommand, CorridorCommand {
        Revision expected();
        UUID operationId();
        UUID actorId();

        private static void validateIdentity(Revision expected, UUID operationId, UUID actorId) {
            Objects.requireNonNull(expected);
            Objects.requireNonNull(operationId);
            Objects.requireNonNull(actorId);
        }

        private static void validateCommand(Revision expected, UUID operationId, UUID actorId, Object action) {
            validateIdentity(expected, operationId, actorId);
            Objects.requireNonNull(action);
        }
    }

    record PathCommand(Revision expected, UUID operationId, UUID actorId, PathEdit action) implements Operation {
        public PathCommand {
            Operation.validateCommand(expected, operationId, actorId, action);
        }
    }

    record CorridorCommand(Revision expected, UUID operationId, UUID actorId, PathCorridorEdit action) implements Operation {
        public CorridorCommand {
            Operation.validateCommand(expected, operationId, actorId, action);
        }
    }

    record Edit(Revision expected, UUID operationId, UUID actorId, List<Change> changes) implements Operation {
        public Edit {
            Operation.validateIdentity(expected, operationId, actorId);
            changes = List.copyOf(changes);
            if (changes.isEmpty()) throw new IllegalArgumentException("Empty source edit");
        }
    }

    enum OutcomeKind { APPLIED, HEAD_CONFLICT, INVALID_EDIT }

    record Outcome(OutcomeKind kind, Revision observed, Optional<Revision> committed) {}

    sealed interface Attempt permits Confirmed, Uncertain {}
    record Confirmed(Outcome outcome, Optional<Exception> cleanupFailure) implements Attempt {}
    record Uncertain(UUID operationId, Exception failure) implements Attempt {}

    record ControlCursor(Revision revision, UUID corridorId, long sequence, long identityOrder) {
        public ControlCursor {
            Objects.requireNonNull(revision);
            Objects.requireNonNull(corridorId);
            if (sequence < -1 || identityOrder < -1) throw new IllegalArgumentException("Invalid control sequence cursor");
        }
        public static ControlCursor start(Revision revision, UUID corridorId) {
            return new ControlCursor(revision, corridorId, -1, -1);
        }
    }

    record ControlPage(ControlCursor cursor, List<AuthoredNavigation.Control> values, boolean exhausted) {
        public ControlPage { values = List.copyOf(values); }
    }

    interface View extends AutoCloseable {
        Revision revision();
        Optional<PathPoint> point(UUID pointId);
        Optional<Destination> destination(UUID objectId);
        Optional<Policy> policy(UUID destinationId);
        Page<PathPoint> points(long afterOrder, Allowance allowance);
        Page<PathPoint> points(Cell cell, long afterOrder, Allowance allowance);
        Page<PathLink> links(long afterOrder, Allowance allowance);
        Page<PositionedLink> links(Cell cell, long afterOrder, Allowance allowance);
        Page<Destination> destinations(long afterOrder, Allowance allowance);
        Page<Approach> approaches(long afterOrder, Allowance allowance);
        Page<Tombstone> tombstones(long afterOrder, Allowance allowance);
        Page<PathLink> incidentLinks(UUID pointId, long afterOrder, Allowance allowance);
        Page<Approach> approaches(UUID destinationId, long afterOrder, Allowance allowance);
        default Optional<AuthoredNavigation.Row> authored(Kind kind, UUID id) { return Optional.empty(); }

        default Optional<AuthoredNavigation.RoutingSettings> routingSettings() {
            return authored(Kind.ROUTING, revision().mapId()).map(AuthoredNavigation.RoutingSettings.class::cast);
        }

        default NavigationRoutingPolicy routingPolicy() {
            return routingSettings().map(AuthoredNavigation.RoutingSettings::policy).orElse(NavigationRoutingPolicy.LEGACY_PREFERRED);
        }

        default Page<AuthoredNavigation.Row> authored(Kind kind, long after, Allowance allowance) {
            return new Page<>(revision(), List.of(), after, true);
        }

        default Page<AuthoredNavigation.Row> authored(Kind kind, UUID owner, long after, Allowance allowance) {
            return new Page<>(revision(), List.of(), after, true);
        }

        default Page<AuthoredNavigation.Row> entryBindings(UUID corridor, long after, Allowance allowance) {
            return new Page<>(revision(), List.of(), after, true);
        }

        default ControlPage orderedControls(ControlCursor after, Allowance allowance) {
            if (!revision().equals(after.revision())) throw new IllegalArgumentException("Control cursor revision differs");
            return new ControlPage(after, List.of(), true);
        }

        default Page<AuthoredNavigation.Section> sections(Cell cell, long after, Allowance allowance) {
            return new Page<>(revision(), List.of(), after, true);
        }

        default Page<AuthoredNavigation.EntryRegion> entries(Cell cell, long after, Allowance allowance) {
            return new Page<>(revision(), List.of(), after, true);
        }

        @Override void close();
    }

    class RepositoryFailure extends RuntimeException {
        public RepositoryFailure(String message) { super(message); }
        public RepositoryFailure(String message, Exception cause) { super(message, cause); }
    }

    final class HeadConflict extends RepositoryFailure {
        private final Revision observed;

        public HeadConflict(Revision expected, Revision observed) {
            super("Requested source revision " + expected.ordinal() + " but draft head is " + observed.ordinal());
            this.observed = observed;
        }

        public Revision observed() { return observed; }
    }

    final class EditAllowanceExceeded extends RepositoryFailure {
        public EditAllowanceExceeded() { super("Source edit exceeds its admitted work"); }
    }

    final class OperationIdConflict extends RepositoryFailure {
        public OperationIdConflict(UUID operationId) { super("Source operation ID is already in use: " + operationId); }
    }

    Revision createMap(UUID mapId);

    default Revision createAuthoredMap(UUID mapId, UUID operationId, UUID actorId) {
        throw new UnsupportedOperationException("Authored routing requires a native source repository");
    }

    Revision draftHead(UUID mapId);
    View current(Revision expected);
    View pin(Revision revision);
    Attempt edit(Operation edit, int maxChanges);
    Optional<Outcome> outcome(Operation edit);
}
