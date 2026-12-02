package net.methanium.veiled.spatial.portal;

import java.util.Objects;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;

public record PortalProjectionHeader(int format, PortalProjectionKey key, Identifier dimension, Bounds coverage,
        String geometryRoot, String policyRoot, String overlayRoot, MatchPhase phase, boolean nightLocked,
        boolean administratorEligible) {
    public PortalProjectionHeader {
        if (format != 1) throw new IllegalArgumentException("Unsupported portal page format");
        Objects.requireNonNull(key);
        Objects.requireNonNull(dimension);
        Objects.requireNonNull(coverage);
        Objects.requireNonNull(phase);
        PackagePaths.requireHash(geometryRoot);
        PackagePaths.requireHash(policyRoot);
        PackagePaths.requireHash(overlayRoot);
    }

    public record Address(int x, int y, int z) {
        public static Address containing(BlockPos position) {
            return new Address(position.getX() >> 3, position.getY() >> 3, position.getZ() >> 3);
        }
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

        public long index(Address address) {
            if (!contains(address)) throw new IllegalArgumentException("Portal page is outside its declared coverage");
            long height = (long) maximum.y() - minimum.y() + 1;
            long depth = (long) maximum.z() - minimum.z() + 1;
            return Math.addExact(Math.multiplyExact(Math.addExact(Math.multiplyExact((long) address.x() - minimum.x(), height),
                (long) address.y() - minimum.y()), depth), (long) address.z() - minimum.z());
        }
    }
}
