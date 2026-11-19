package net.methanium.veiled.hosting.catalogue.archive;

public record PackageLimits(int maximumFiles, long maximumArchiveBytes, long maximumExpandedBytes,
        long maximumFileBytes, int maximumJsonBytes) {
    public static final PackageLimits DEFAULT = new PackageLimits(100_000, 4L * 1024 * 1024 * 1024,
        16L * 1024 * 1024 * 1024, 512L * 1024 * 1024, 32 * 1024 * 1024);
    public PackageLimits {
        if (maximumFiles <= 0 || maximumArchiveBytes <= 0 || maximumExpandedBytes <= 0
                || maximumFileBytes <= 0 || maximumJsonBytes <= 0) throw new IllegalArgumentException("Invalid package limits");
    }
}
