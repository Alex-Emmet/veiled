package net.methanium.veiled.hosting.catalogue.archive;

public record PackageLimits(long maximumFiles, long maximumArchiveBytes, long maximumExpandedBytes,
        long maximumFileBytes, int maximumJsonBytes) {
    public static final PackageLimits DEFAULT = new PackageLimits(100_000, 4L * 1024 * 1024 * 1024,
        16L * 1024 * 1024 * 1024, 512L * 1024 * 1024, 32 * 1024 * 1024);

    public static PackageLimits deployment() {
        return new PackageLimits(
            setting("maximumFiles", DEFAULT.maximumFiles),
            setting("maximumArchiveBytes", DEFAULT.maximumArchiveBytes),
            setting("maximumExpandedBytes", DEFAULT.maximumExpandedBytes),
            setting("maximumFileBytes", DEFAULT.maximumFileBytes),
            Math.toIntExact(setting("maximumJsonBytes", DEFAULT.maximumJsonBytes)));
    }

    private static long setting(String name, long fallback) {
        String configured = System.getProperty("veiled.package." + name);
        return configured == null ? fallback : Long.parseLong(configured);
    }

    public PackageLimits {
        if (maximumFiles <= 0 || maximumArchiveBytes <= 0 || maximumExpandedBytes <= 0
                || maximumFileBytes <= 0 || maximumJsonBytes <= 0) throw new IllegalArgumentException("Invalid package limits");
    }
}
