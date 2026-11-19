package net.methanium.veiled.hosting.catalogue.archive;

public record PackageFile(String path, long bytes, String sha256) {
    public PackageFile {
        PackagePaths.requireCanonical(path);
        PackagePaths.requireHash(sha256);
        if (bytes < 0) throw new IllegalArgumentException("Invalid file size");
    }
}
