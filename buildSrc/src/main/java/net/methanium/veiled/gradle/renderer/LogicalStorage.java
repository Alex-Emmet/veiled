package net.methanium.veiled.gradle.renderer;

import java.util.Objects;

public record LogicalStorage(String name, StorageFormat format, StorageExtent extent, long knownCopies, String owner) {
    public LogicalStorage {
        Objects.requireNonNull(name);
        Objects.requireNonNull(format);
        Objects.requireNonNull(extent);
        Objects.requireNonNull(owner);
        if (knownCopies <= 0) throw new IllegalArgumentException("Nonpositive copy count");
    }

    public long bytes() {
        return Math.multiplyExact(Math.multiplyExact(extent.texels(), format.bytesPerTexel()), knownCopies);
    }

    public static long totalBytes(Iterable<LogicalStorage> resources) {
        long total = 0;
        for (var resource : resources) {
            total = Math.addExact(total, resource.bytes());
        }
        return total;
    }
}
