package net.methanium.veiled.gradle.renderer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LogicalStorageTest {
    @Test
    void rejectsUnknownFormatsAndInvalidStorage() {
        assertThrows(IllegalArgumentException.class, () -> StorageFormat.parse("driver-selected"));
        assertThrows(IllegalArgumentException.class, () -> new StorageExtent(0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new StorageExtent(1, -1, 1));
        assertThrows(IllegalArgumentException.class,
            () -> new LogicalStorage("empty", StorageFormat.RGBA8, new StorageExtent(1, 1, 1), 0, "fixture"));
    }

    @Test
    void checksForOverflowInExtentsCopiesAndTotals() {
        assertThrows(ArithmeticException.class, () -> new StorageExtent(Long.MAX_VALUE, 2, 1).texels());
        assertThrows(ArithmeticException.class, () -> storage("format", "R16F", Long.MAX_VALUE, 1, 1).bytes());
        assertThrows(ArithmeticException.class,
            () -> new LogicalStorage("copies", StorageFormat.RGBA8, new StorageExtent(1, 1, 1), Long.MAX_VALUE, "fixture").bytes());

        var large = storage("large", "R16F", Long.MAX_VALUE / 2, 1, 1);
        assertThrows(ArithmeticException.class, () -> LogicalStorage.totalBytes(List.of(large, large)));
    }

    @Test
    void handlesAbsoluteAndRelativeFramebufferDimensions() {
        var viewport = new StorageExtent(1921, 1081, 1);
        assertEquals(new StorageExtent(960, 270, 1), StorageExtent.framebuffer(viewport, "0.5", "0.25"));
        assertEquals(new StorageExtent(3, 1, 1), StorageExtent.framebuffer(viewport, "3", "1"));
        assertEquals(96 * viewport.texels(), LogicalStorage.totalBytes(List.of(
            new LogicalStorage("reflectionHalf", StorageFormat.RGBA16F, viewport, 2, "fixture"),
            new LogicalStorage("reflectionFull", StorageFormat.RGBA32F, viewport, 5, "fixture"))));
    }

    @Test
    void countsOriginalTraceImageDeclarations() {
        Map<Integer, Long> totals = Map.of(32, 6_461_200L, 48, 18_166_804L, 64, 40_398_528L);
        totals.forEach((size, expected) -> {
            int bins = size / 8 + 1;
            int regions = size / 4;
            int bricks = regions + 1;
            int scene = size + 16;
            int rows = bins * bins * bins + (regions * regions * regions * 75 + 34) / 35;
            var images = new ArrayList<LogicalStorage>();
            for (String parity : List.of("A", "B")) {
                images.add(storage("material" + parity, "r32ui", size, size, size));
                images.add(storage("light" + parity, "rgba16f", size, size, size));
                images.add(storage("state" + parity, "rgba32ui", 2, 1, 1));
            }
            images.add(storage("sources", "r32ui", 35, rows, 1));
            images.add(storage("cutouts", "rgba32ui", size, size, size));
            images.add(storage("baseline", "rg32ui", scene, scene, scene));
            images.add(storage("validity", "r32ui", scene, scene, scene));
            images.add(storage("terrain", "rgba32ui", 233, 256, 1));
            images.add(storage("status", "r32ui", 13 * bricks, 1 + 2 * bricks * bricks, 1));
            images.add(storage("seed", "rgba32f", 3 * size, size, size));
            images.add(storage("secondaryA", "rgba32f", size, size, size));
            images.add(storage("secondaryB", "rgba32f", size, size, size));
            assertEquals(expected, LogicalStorage.totalBytes(images), "LPV size " + size);
        });
    }

    @Test
    void countsOriginalActorAndCelestialStorage() {
        assertEquals(16_777_216L, storage("actor atlas", "rgba8", 2048, 2048, 1).bytes());
        assertEquals(1_622_400L, storage("actor mesh", "rgba32ui", 24, 4225, 1).bytes());
        assertEquals(67_108_864L, storage("celestial layers", "r32ui", 2048, 2048, 4).bytes());
    }

    private static LogicalStorage storage(String name, String format, long width, long height, long depth) {
        return new LogicalStorage(name, StorageFormat.parse(format), new StorageExtent(width, height, depth), 1, "fixture");
    }
}
