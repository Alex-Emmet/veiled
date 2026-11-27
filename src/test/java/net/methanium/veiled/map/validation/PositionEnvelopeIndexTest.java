package net.methanium.veiled.map.validation;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.HashSet;
import net.methanium.veiled.map.model.position.PositionRegion;
import org.junit.jupiter.api.Test;

class PositionEnvelopeIndexTest {
    @Test void sparseQueriesStayLocalBesideAnExtremelyLargeRegion() {
        var regions = new ArrayList<PositionRegion>();
        regions.add(new PositionRegion(0, 0, 0, 0, 0, 1_000_000_000));
        for (int index = 1; index <= 10_000; index++) {
            regions.add(new PositionRegion(index * 10.0, 0, 0, 0, 0, 1));
        }
        var index = new PositionEnvelopeIndex(regions);
        var candidates = new HashSet<Integer>();
        index.visit(regions.get(5000), candidates::add);
        assertEquals(java.util.Set.of(0, 5000), candidates);
    }

    @Test void broadPhaseNeverDropsAnExactOverlap() {
        var random = new java.util.Random(47);
        var regions = new ArrayList<PositionRegion>();
        for (int index = 0; index < 300; index++) {
            regions.add(new PositionRegion(random.nextDouble() * 100, random.nextDouble() * 10,
                random.nextDouble() * 100, 0, 0, random.nextDouble() * 20));
        }
        var index = new PositionEnvelopeIndex(regions);
        for (var first : regions) {
            var candidates = new HashSet<Integer>();
            index.visit(first, candidates::add);
            for (int second = 0; second < regions.size(); second++) {
                var other = regions.get(second);
                double dx = first.x() - other.x(), dz = first.z() - other.z();
                double radius = first.radius() + other.radius();
                if (Math.abs(first.y() - other.y()) < first.target().verticalTolerance() + other.target().verticalTolerance()
                        && dx * dx + dz * dz < radius * radius) assertTrue(candidates.contains(second));
            }
        }
    }
}
