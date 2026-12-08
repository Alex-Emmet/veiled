package net.methanium.veiled.map.authoring.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import net.methanium.veiled.map.cartography.raster.PixelSpan;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import org.junit.jupiter.api.Test;

class SparseTerrainCoverageTest {
    @Test void mergesOverlapsAndAdjacencyInRowOrder() {
        var mask = List.of(span(0, 3, 1), span(8, 1, 1), span(4, 1, 2), span(0, 1, 3), span(2, 1, 2));

        var coverage = SparseTerrainCoverage.normalize(10, 4, mask);

        assertEquals(List.of(new SparseTerrainCoverage.Run(1, 0, 6), new SparseTerrainCoverage.Run(1, 8, 9),
            new SparseTerrainCoverage.Run(3, 0, 1)), coverage.runs());
        assertEquals(8, coverage.distinctCells());
    }

    @Test void matchesTheCellUnionForRandomMasks() {
        var random = new Random(0x5EED);
        for (int attempt = 0; attempt < 1000; attempt++) {
            var mask = new ArrayList<PixelSpan>();
            var expected = new HashSet<Integer>();
            for (int i = 0, count = random.nextInt(30); i < count; i++) {
                int x = random.nextInt(8);
                int y = random.nextInt(8);
                int length = random.nextInt(8 - x) + 1;
                mask.add(span(x, y, length));
                for (int cell = x; cell < x + length; cell++) expected.add(y * 8 + cell);
            }

            var coverage = SparseTerrainCoverage.normalize(8, 8, mask);
            var selected = new HashSet<Integer>();
            for (var run : coverage.runs()) {
                for (int x = run.fromX(); x < run.toXExclusive(); x++) assertTrue(selected.add(run.y() * 8 + x));
            }
            assertEquals(expected, selected);
            assertEquals(expected.size(), coverage.distinctCells());
        }
    }

    @Test void admitsDistantCellsOnManyRowsWithoutDenseStorage() {
        int dimension = CartographyLimits.PAGE_DIMENSION;
        int cells = CartographyLimits.TERRAIN_CELLS_PER_ACTION;
        var mask = IntStream.range(dimension - cells, dimension).mapToObj(y -> span(dimension - 1, y, 1)).toList();

        var coverage = SparseTerrainCoverage.normalize(dimension, dimension, mask);

        assertEquals(cells, coverage.distinctCells());
        assertEquals(cells, coverage.runs().size());
        assertEquals(new SparseTerrainCoverage.Run(dimension - 1, dimension - 1, dimension), coverage.runs().getLast());
    }

    @Test void rejectsExcessiveRequestsEvenWhenTheirUnionFits() {
        int limit = CartographyLimits.TERRAIN_CELLS_PER_ACTION;
        var exactBudget = span(0, 0, limit);
        assertThrows(SparseTerrainCoverage.BudgetExceeded.class,
            () -> SparseTerrainCoverage.normalize(limit, 1, List.of(exactBudget, span(0, 0, 1))));
        assertThrows(SparseTerrainCoverage.BudgetExceeded.class,
            () -> SparseTerrainCoverage.normalize(1, 1, Collections.nCopies(CartographyLimits.PIXEL_SPANS + 1, span(0, 0, 1))));
    }

    @Test void rejectsInvalidDimensionsCoordinatesAndMaskColors() {
        assertThrows(IllegalArgumentException.class, () -> SparseTerrainCoverage.normalize(0, 8, List.of()));
        assertThrows(IllegalArgumentException.class, () -> SparseTerrainCoverage.normalize(8, 8, List.of(span(7, 0, 2))));
        assertThrows(IllegalArgumentException.class, () -> SparseTerrainCoverage.normalize(8, 8, List.of(span(0, 8, 1))));
        assertThrows(IllegalArgumentException.class,
            () -> SparseTerrainCoverage.normalize(8, 8, List.of(new PixelSpan(0, 0, 1, 0))));
    }

    private static PixelSpan span(int x, int y, int length) {
        return new PixelSpan(x, y, length, 0xFFFFFFFF);
    }
}
