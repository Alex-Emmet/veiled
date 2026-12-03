package net.methanium.veiled.spatial.portal;

import java.util.Objects;
import java.util.Set;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;

public record PortalProjectionHeader(int format, PortalProjectionKey key, Identifier dimension, Bounds coverage,
        String geometryRoot, String policyRoot, String overlayRoot, MatchPhase phase, boolean nightLocked,
        boolean administratorEligible) {
    public static final int WINDOW_FORMAT = 2;
    public static final int MAX_WINDOW_PAGES = 128;

    public PortalProjectionHeader {
        if (format != 1 && format != WINDOW_FORMAT) throw new IllegalArgumentException("Unsupported portal page format");
        Objects.requireNonNull(key);
        Objects.requireNonNull(dimension);
        Objects.requireNonNull(coverage);
        if (format == WINDOW_FORMAT && coverage.pages() > MAX_WINDOW_PAGES)
            throw new IllegalArgumentException("Portal window exceeds the page allowance");
        Objects.requireNonNull(phase);
        PackagePaths.requireHash(geometryRoot);
        PackagePaths.requireHash(policyRoot);
        PackagePaths.requireHash(overlayRoot);
    }

    public record Address(int x, int y, int z) {
        public static Address containing(BlockPos position) {
            return new Address(position.getX() >> 3, position.getY() >> 3, position.getZ() >> 3);
        }

        private Address offset(int amount) { return new Address(x + amount, y + amount, z + amount); }
    }

    public record Bounds(Address minimum, Address maximum) {
        public Bounds {
            Objects.requireNonNull(minimum);
            Objects.requireNonNull(maximum);
            if (minimum.x() > maximum.x() || minimum.y() > maximum.y() || minimum.z() > maximum.z())
                throw new IllegalArgumentException("Invalid portal page coverage");
            count(minimum, maximum);
        }

        private static long count(Address minimum, Address maximum) {
            return Math.multiplyExact(Math.multiplyExact((long) maximum.x() - minimum.x() + 1,
                (long) maximum.y() - minimum.y() + 1), (long) maximum.z() - minimum.z() + 1);
        }

        public long pages() { return count(minimum, maximum); }

        public boolean contains(Address address) {
            return address.x() >= minimum.x() && address.x() <= maximum.x()
                && address.y() >= minimum.y() && address.y() <= maximum.y()
                && address.z() >= minimum.z() && address.z() <= maximum.z();
        }

        public boolean contains(Bounds other) { return contains(other.minimum) && contains(other.maximum); }

        public static Bounds reachableBounds(Player player) {
            var reach = player.getBoundingBox().inflate(player.blockInteractionRange());
            var near = Address.containing(BlockPos.containing(reach.minX, reach.minY - 1, reach.minZ));
            var far = Address.containing(BlockPos.containing(reach.maxX, reach.maxY, reach.maxZ));
            var required = new Bounds(near, far);
            if (required.pages() <= MAX_WINDOW_PAGES) return required;
            var center = Address.containing(player.blockPosition());
            int radius = ((int) Math.cbrt(MAX_WINDOW_PAGES) - 1) / 2;
            return required.intersection(new Bounds(center.offset(-radius), center.offset(radius)));
        }

        public Bounds withMovementMargin() {
            var padded = new Bounds(minimum.offset(-1), maximum.offset(1));
            return padded.pages() <= MAX_WINDOW_PAGES ? padded : this;
        }

        public Set<Address> reachable(Player player) {
            var required = reachableBounds(player);
            if (required.minimum.x() > maximum.x() || required.maximum.x() < minimum.x()
                    || required.minimum.y() > maximum.y() || required.maximum.y() < minimum.y()
                    || required.minimum.z() > maximum.z() || required.maximum.z() < minimum.z()) return Set.of();
            return intersection(required).addresses();
        }

        private Bounds intersection(Bounds other) {
            return new Bounds(new Address(Math.max(minimum.x(), other.minimum.x()), Math.max(minimum.y(), other.minimum.y()),
                Math.max(minimum.z(), other.minimum.z())), new Address(Math.min(maximum.x(), other.maximum.x()),
                Math.min(maximum.y(), other.maximum.y()), Math.min(maximum.z(), other.maximum.z())));
        }

        public Set<Address> addresses() {
            if (pages() > MAX_WINDOW_PAGES) throw new IllegalStateException("Portal coverage is not a bounded window");
            var addresses = new java.util.HashSet<Address>();
            for (int x = minimum.x(); x <= maximum.x(); x++)
                for (int y = minimum.y(); y <= maximum.y(); y++)
                    for (int z = minimum.z(); z <= maximum.z(); z++)
                        addresses.add(new Address(x, y, z));
            return Set.copyOf(addresses);
        }

        public long index(Address address) {
            if (!contains(address)) throw new IllegalArgumentException("Portal page is outside its declared coverage");
            long height = (long) maximum.y() - minimum.y() + 1;
            long depth = (long) maximum.z() - minimum.z() + 1;
            return Math.addExact(Math.multiplyExact(Math.addExact(Math.multiplyExact((long) address.x() - minimum.x(), height),
                (long) address.y() - minimum.y()), depth), (long) address.z() - minimum.z());
        }
    }
}
