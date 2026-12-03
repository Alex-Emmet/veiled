package net.methanium.veiled.map.persistence;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.map.navigation.NavigationRoutingPolicy;
import net.methanium.veiled.map.persistence.PathSourceRepository.Kind;

public final class AuthoredNavigation {
    public static final int SEMANTIC_FORMAT = 1;

    private AuthoredNavigation() {}

    public sealed interface Row extends PathSourceRepository.Value permits RoutingSettings, Corridor, Control,
            Gate, EntryRegion, EntryBinding, OriginDomain, OriginMember, RequiredRoute {}

    public record RoutingSettings(UUID id, NavigationRoutingPolicy policy, int semanticFormat) implements Row {
        public RoutingSettings {
            Objects.requireNonNull(id);
            Objects.requireNonNull(policy);
            if (semanticFormat != SEMANTIC_FORMAT) throw new IllegalArgumentException("Unknown source routing semantics");
        }

        @Override public Kind kind() { return Kind.ROUTING; }
    }

    public enum OwnerKind { LINK, APPROACH }
    public enum Traversal { WALK, JUMP, CLIMB }
    public enum ControlRole { WAYPOINT, TERMINAL_ANCHOR }
    public enum Direction {
        FORWARD, REVERSE;

        public Direction reversed() {
            return this == FORWARD ? REVERSE : FORWARD;
        }
    }

    public record Owner(OwnerKind kind, UUID id) {
        public Owner {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(id);
        }
    }

    public record Position(double x, double y, double z) {
        public Position {
            requireFinite(x, y, z);
            x = canonical(x);
            y = canonical(y);
            z = canonical(z);
        }
    }

    public record Envelope(double halfWidth, double belowFeet, double aboveFeet) {
        public Envelope {
            requireFinite(halfWidth, belowFeet, aboveFeet);
            if (halfWidth <= 0 || belowFeet < 0 || aboveFeet <= 0) throw new IllegalArgumentException("Invalid corridor envelope");
            belowFeet = canonical(belowFeet);
        }
    }

    public record Corridor(UUID id, Owner owner, Envelope envelope, Set<Traversal> traversals) implements Row {
        public Corridor {
            Objects.requireNonNull(id);
            Objects.requireNonNull(owner);
            Objects.requireNonNull(envelope);
            if (traversals.isEmpty()) throw new IllegalArgumentException("Corridor permits no traversal");
            traversals = java.util.Collections.unmodifiableSet(java.util.EnumSet.copyOf(traversals));
        }

        @Override public Kind kind() { return Kind.CORRIDOR; }
    }

    public record Control(UUID id, UUID corridorId, long sequence, Position position, ControlRole role) implements Row {
        public Control {
            Objects.requireNonNull(id);
            Objects.requireNonNull(corridorId);
            Objects.requireNonNull(position);
            Objects.requireNonNull(role);
            if (sequence < 0) throw new IllegalArgumentException("Invalid corridor sequence");
        }

        @Override public Kind kind() { return Kind.CONTROL; }
    }

    public record Gate(UUID id, UUID pointId, double horizontal, double vertical) implements Row {
        public Gate {
            Objects.requireNonNull(id);
            Objects.requireNonNull(pointId);
            requireFinite(horizontal, vertical, 0);
            if (horizontal < 0 || vertical < 0) throw new IllegalArgumentException("Invalid arrival gate");
            horizontal = canonical(horizontal);
            vertical = canonical(vertical);
        }

        @Override public Kind kind() { return Kind.GATE; }
    }

    public record EntryRegion(UUID id, Position min, Position max) implements Row {
        public EntryRegion {
            Objects.requireNonNull(id);
            Objects.requireNonNull(min);
            Objects.requireNonNull(max);
            if (min.x() >= max.x() || min.y() >= max.y() || min.z() >= max.z()) {
                throw new IllegalArgumentException("Invalid entry region");
            }
        }

        @Override public Kind kind() { return Kind.ENTRY_REGION; }
    }

    public record ShapeLocation(UUID before, UUID after, double fraction) {
        public ShapeLocation {
            Objects.requireNonNull(before);
            Objects.requireNonNull(after);
            if (before.equals(after) || !Double.isFinite(fraction) || fraction < 0 || fraction > 1) {
                throw new IllegalArgumentException("Invalid corridor shape location");
            }
            // Quantize to a binary grid closed under orientation reversal.
            fraction = Math.scalb(Math.rint(Math.scalb(fraction, 52)), -52);
        }

        public ShapeLocation reversed() {
            return new ShapeLocation(after, before, 1 - fraction);
        }
    }

    public record EntryBinding(UUID id, UUID entryRegionId, UUID corridorId, Direction direction,
            ShapeLocation first, ShapeLocation last) implements Row {
        public EntryBinding {
            Objects.requireNonNull(id);
            Objects.requireNonNull(entryRegionId);
            Objects.requireNonNull(corridorId);
            Objects.requireNonNull(direction);
            Objects.requireNonNull(first);
            Objects.requireNonNull(last);
        }

        @Override public Kind kind() { return Kind.ENTRY_BINDING; }

        public EntryBinding reversed() {
            return new EntryBinding(id, entryRegionId, corridorId, direction.reversed(), first.reversed(), last.reversed());
        }
    }

    public record OriginDomain(UUID id) implements Row {
        public OriginDomain { Objects.requireNonNull(id); }
        @Override public Kind kind() { return Kind.ORIGIN_DOMAIN; }
    }

    public enum OriginKind { POINT, ENTRY_REGION }

    public record OriginMember(UUID id, UUID domainId, OriginKind originKind, UUID originId) implements Row {
        public OriginMember {
            Objects.requireNonNull(id);
            Objects.requireNonNull(domainId);
            Objects.requireNonNull(originKind);
            Objects.requireNonNull(originId);
        }

        @Override public Kind kind() { return Kind.ORIGIN_MEMBER; }
    }

    public record RequiredRoute(UUID id, UUID domainId, UUID destinationId, String baselineAccessDigest) implements Row {
        public RequiredRoute {
            Objects.requireNonNull(id);
            Objects.requireNonNull(domainId);
            Objects.requireNonNull(destinationId);
            if (baselineAccessDigest == null || !baselineAccessDigest.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("Invalid baseline access digest");
            }
        }

        @Override public Kind kind() { return Kind.REQUIRED_ROUTE; }
    }

    public enum BaselineAccess {
        /** A compiled passage is eligible only when none of its witness arcs depends on a portal. */
        PORTAL_FREE_V1("1e93acf355aec5ede5bda461be61b6b3bd2791c0853ec2ca1e96b62dd887e695");

        private final String digest;

        // The digest is SHA-256 of the UTF-8 identifier veiled:navigation:baseline:portal-free:v1.
        BaselineAccess(String digest) { this.digest = digest; }

        public String digest() { return digest; }
    }

    public record Anchor(UUID id, Position position) {
        public Anchor {
            Objects.requireNonNull(id);
            Objects.requireNonNull(position);
        }
    }

    public record Section(Corridor corridor, Anchor from, Anchor to) {
        public record Bounds(Position min, Position max) {}

        public Section {
            Objects.requireNonNull(corridor);
            Objects.requireNonNull(from);
            Objects.requireNonNull(to);
            if (from.id().equals(to.id())) throw new IllegalArgumentException("Invalid section anchors");
        }

        public Bounds bounds() {
            var start = from.position();
            var end = to.position();
            var envelope = corridor.envelope();
            return new Bounds(
                new Position(Math.min(start.x(), end.x()) - envelope.halfWidth(), Math.min(start.y(), end.y()) - envelope.belowFeet(),
                    Math.min(start.z(), end.z()) - envelope.halfWidth()),
                new Position(Math.max(start.x(), end.x()) + envelope.halfWidth(), Math.max(start.y(), end.y()) + envelope.aboveFeet(),
                    Math.max(start.z(), end.z()) + envelope.halfWidth()));
        }
    }

    private static double canonical(double value) {
        return value == 0 ? 0 : value;
    }

    private static void requireFinite(double x, double y, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("Nonfinite navigation geometry");
        }
    }
}
