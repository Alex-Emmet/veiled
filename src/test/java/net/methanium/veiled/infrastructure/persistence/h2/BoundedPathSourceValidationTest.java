package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.PathSourceScan;
import net.methanium.veiled.map.persistence.PathSourceV1;
import net.methanium.veiled.map.validation.PathSourceValidation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class BoundedPathSourceValidationTest {
    private static final Allowance SMALL_PAGE = new Allowance(4, 1_024, 2);
    private static final UUID MAP = id(0);
    private static final UUID ACTOR = id(-1);

    @TempDir Path directory;

    @Test
    void validatesPinnedSourceBeyondLegacyLimitAcrossEmptyAndSmallPages() throws Exception {
        int pointCount = 2_049;
        var legacyPoint = new PathSourceV1.Point(id(1), 0, 0, 0);
        assertThrows(IllegalArgumentException.class,
            () -> new PathSourceV1(java.util.Collections.nCopies(pointCount, legacyPoint), List.of()));

        try (var database = H2SourceDatabase.create(directory, 1)) {
            var repository = database.repository();
            var head = repository.createMap(MAP);
            for (int start = 0; start <= pointCount; start += 128) {
                var changes = new ArrayList<Change>();
                for (int i = start; i < Math.min(start + 128, pointCount + 1); i++) {
                    changes.add(new Put(new Point(new PathPoint(id(i + 1), i, 0, 0))));
                }
                head = apply(repository, head, changes);
            }
            var road = new PathLink(id(-2), id(2), id(3), PathLink.Direction.BOTH);
            head = apply(repository, head, List.of(new Delete(Kind.POINT, id(1)), new Put(new Link(road))));

            try (var pinned = repository.pin(head); var current = repository.current(head)) {
                var firstPage = pinned.points(-1, SMALL_PAGE);
                assertTrue(firstPage.values().isEmpty());
                assertFalse(firstPage.exhausted());
                var updated = apply(repository, head, List.of(new Delete(Kind.POINT, id(2))));

                assertEquals(updated, assertThrows(HeadConflict.class,
                    () -> PathSourceValidation.validate(current, SMALL_PAGE, () -> {})).observed());
                assertEquals(new PathSourceValidation.Summary(pointCount, 1, 0, 0, 0),
                    PathSourceValidation.validate(pinned, SMALL_PAGE, () -> {}));
            }
        }
    }

    @Test
    void rejectsStaleRevisionAndNonAdvancingContinuation() {
        var expected = new Revision(MAP, 2);
        var stale = new Revision(MAP, 1);
        var revisionMismatch = new PathSourceScan<>(expected, (after, limit) -> new Page<>(stale, List.of(), after, true), SMALL_PAGE);
        assertThrows(PathSourceScan.InvalidPage.class, revisionMismatch::nextPage);

        var gap = new PathSourceScan<>(expected, (after, limit) -> new Page<>(expected, List.of(), after, false), SMALL_PAGE);
        assertThrows(PathSourceScan.InvalidPage.class, gap::nextPage);
    }

    private static Revision apply(H2PathSourceRepository repository, Revision head, List<Change> changes) {
        var confirmed = assertInstanceOf(Confirmed.class, repository.edit(new Edit(head, UUID.randomUUID(), ACTOR, changes), 128));
        assertTrue(confirmed.cleanupFailure().isEmpty());
        return confirmed.outcome().committed().orElseThrow();
    }

    private static UUID id(int value) {
        return new UUID(0, value);
    }
}
