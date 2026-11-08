package net.methanium.veiled.map.packageio;

import java.io.IOException;
import java.nio.file.*;
import java.util.Properties;

public record PackageExportConfiguration(Path outputDirectory, String veiledBuildFingerprint, String registryProfileFingerprint) {
    public PackageExportConfiguration {
        outputDirectory = outputDirectory.toAbsolutePath().normalize();
        if (veiledBuildFingerprint == null || veiledBuildFingerprint.isBlank() || registryProfileFingerprint == null
                || registryProfileFingerprint.isBlank()) throw new IllegalArgumentException("Publisher compatibility fingerprints are required");
    }
    public static PackageExportConfiguration load(Path path) throws IOException {
        Properties values = new Properties();
        try (var reader = Files.newBufferedReader(path)) { values.load(reader); }
        try {
            var profile = net.methanium.veiled.hosting.HostCompatibility.current(java.util.List.of("minecraft:overworld"));
            return new PackageExportConfiguration(Path.of(java.util.Objects.requireNonNull(values.getProperty("outputDirectory"))),
                profile.veiledBuildFingerprint(), profile.registryProfileFingerprint());
        } catch (RuntimeException invalid) { throw new IOException("Invalid package export configuration", invalid); }
    }
}
