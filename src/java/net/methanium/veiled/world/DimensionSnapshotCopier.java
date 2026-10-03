package net.methanium.veiled.world;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Copies the dimension-local data Veiled treats as a map snapshot.
 *
 * <p>Included are region data, persistent entities, and POI storage. Root
 * {@code level.dat}, player data, advancements, statistics, and other
 * save-root data are excluded. A map template is a dimension snapshot, not a
 * complete Minecraft save clone.</p>
 */
public final class DimensionSnapshotCopier {
    private static final List<String> DIMENSION_DIRECTORIES = List.of("region", "entities", "poi");

    public void copyDimension(Path sourceDimension, Path targetDimension) throws IOException {
        copyDimension(sourceDimension, targetDimension, () -> false);
    }

    public void copyDimension(Path sourceDimension, Path targetDimension, java.util.function.BooleanSupplier cancelled) throws IOException {
        Path sourceRegion = sourceDimension.resolve("region");
        if (!Files.isDirectory(sourceRegion)) {
            throw new IllegalArgumentException("Dimension has no region directory: " + sourceDimension);
        }
        Files.createDirectories(targetDimension);
        for (String name : DIMENSION_DIRECTORIES) {
            Path source = sourceDimension.resolve(name);
            if (!Files.exists(source)) continue;
            copyTree(source, targetDimension.resolve(name), cancelled);
        }
    }

    private static void copyTree(Path source, Path target, java.util.function.BooleanSupplier cancelled) throws IOException {
        try (var paths = Files.walk(source)) {
            for (Path path : paths.toList()) {
                if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException("Runtime creation cancelled");
                Path destination = target.resolve(source.relativize(path));
                if (Files.isDirectory(path)) {
                    Files.createDirectories(destination);
                } else {
                    Files.createDirectories(destination.getParent());
                    Files.copy(path, destination);
                }
            }
        }
    }
}
