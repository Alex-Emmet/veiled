package net.methanium.veiled.infrastructure.world.runtime;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class DimensionSnapshotCopierTest {
    @TempDir
    Path temp;

    @Test
    void preservesDimensionDirectoryNames() throws Exception {
        Path source = temp.resolve("source");
        for (String directory : java.util.List.of("region", "entities", "poi")) {
            Files.createDirectories(source.resolve(directory));
            Files.writeString(source.resolve(directory).resolve("r.0.0.mca"), directory);
        }

        Path target = temp.resolve("target");
        new DimensionSnapshotCopier().copyDimension(source, target);

        for (String directory : java.util.List.of("region", "entities", "poi")) {
            assertTrue(Files.exists(target.resolve(directory).resolve("r.0.0.mca")));
        }
        assertFalse(Files.exists(target.resolve("r.0.0.mca")));
    }

    @Test
    void doesNotCopyWorldRootMetadata() throws Exception {
        Path source = temp.resolve("source");
        Files.createDirectories(source.resolve("region"));
        Files.writeString(source.resolve("level.dat"), "global world metadata");

        Path target = temp.resolve("target");
        new DimensionSnapshotCopier().copyDimension(source, target);

        assertFalse(Files.exists(target.resolve("level.dat")));
    }

    @Test
    void cancellationStopsCopyDuringTreeWalk() throws Exception {
        Path source = temp.resolve("cancel-source");
        Path target = temp.resolve("cancel-target");
        Files.createDirectories(source.resolve("region"));
        Files.writeString(source.resolve("region/a.mca"), "a");
        Files.writeString(source.resolve("region/b.mca"), "b");
        var checks = new java.util.concurrent.atomic.AtomicInteger();

        org.junit.jupiter.api.Assertions.assertThrows(java.util.concurrent.CancellationException.class,
            () -> new DimensionSnapshotCopier().copyDimension(source, target,
                () -> checks.incrementAndGet() > 2));
    }
}
