package net.methanium.veiled.infrastructure.world.runtime;

import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

import net.methanium.veiled.infrastructure.world.storage.IoProgress;

import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;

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
        copyDimension(sourceDimension, targetDimension,
            new IoCancellation(cancelled));
    }

    public void copyDimension(Path sourceDimension, Path targetDimension,
            IoCancellation cancellation) throws IOException {
        Path sourceRegion = sourceDimension.resolve("region");
        if (!Files.isDirectory(sourceRegion)) {
            throw new IllegalArgumentException("Dimension has no region directory: " + sourceDimension);
        }
        Files.createDirectories(targetDimension);
        long required = 0;
        for (String name : DIMENSION_DIRECTORIES) {
            Path directory = sourceDimension.resolve(name);
            if (!Files.exists(directory)) continue;
            try (var paths = Files.walk(directory)) {
                for (var file : (Iterable<Path>) paths::iterator) {
                    cancellation.check();
                    if (Files.isSymbolicLink(file)) throw new IOException("Symlink in dimension snapshot");
                    if (Files.isRegularFile(file)) required = Math.addExact(required, Files.size(file));
                    cancellation.advance("inventory", IoProgress.Unit.ENTRIES, 1);
                }
            } catch (ArithmeticException overflow) {
                throw new IOException("Runtime world storage budget overflow", overflow);
            }
        }
        net.methanium.veiled.hosting.catalogue.archive.StorageBudget.require(Files.getFileStore(targetDimension).getUsableSpace(),
            Math.addExact(required, net.methanium.veiled.hosting.catalogue.archive.StorageBudget.RESERVE_BYTES));
        for (String name : DIMENSION_DIRECTORIES) {
            Path source = sourceDimension.resolve(name);
            if (!Files.exists(source)) continue;
            FileTreeOps.copyTree(source, targetDimension.resolve(name), cancellation);
        }
    }

}
