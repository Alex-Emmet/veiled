package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.infrastructure.persistence.h2.StagedPathSourceImport.PAGE;
import static net.methanium.veiled.map.persistence.PathSourceRepository.*;

import java.io.IOException;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import net.methanium.veiled.map.persistence.PathSourceRepository;
import net.methanium.veiled.map.persistence.PathSourceScan;
import net.methanium.veiled.map.validation.PathSourceValidation;

final class PathSourceImportVerification {
    @FunctionalInterface
    interface Visit<T> {
        void accept(List<T> values) throws IOException;
    }

    static <T> void visit(Revision revision, PathSourceScan.Read<T> read, Visit<T> visit) throws IOException {
        var scan = new PathSourceScan<>(revision, read, PAGE);
        while (!scan.exhausted()) visit.accept(scan.nextPage());
    }

    static void verify(PathSourceRepository repository, Revision head, View legacy) throws IOException {
        require(head.equals(repository.draftHead(head.mapId())), head, "draft head");
        try (var current = repository.current(head); var pinned = repository.pin(head)) {
            PathSourceValidation.validate(pinned, PAGE, () -> {});
            compareSource(head, legacy, current);
            compareSource(head, legacy, pinned);
        }
    }

    static void verifyPinned(PathSourceRepository repository, Revision revision, View legacy) throws IOException {
        try (var pinned = repository.pin(revision)) {
            PathSourceValidation.validate(pinned, PAGE, () -> {});
            compareSource(revision, legacy, pinned);
        }
    }

    private static void compareSource(Revision head, View legacy, View staged) throws IOException {
        var legacyRevision = legacy.revision();
        compare(head, legacyRevision, "points", legacy::points, staged::points);
        compare(head, legacyRevision, "links", legacy::links, staged::links);
        compare(head, legacyRevision, "destinations", legacy::destinations, staged::destinations);
        compare(head, legacyRevision, "approaches", legacy::approaches, staged::approaches);
        compare(head, legacyRevision, "tombstones", legacy::tombstones, staged::tombstones);
        visit(legacyRevision, legacy::destinations, destinations -> {
            for (var destination : destinations) {
                require(legacy.policy(destination.id()).equals(staged.policy(destination.id())), head, "destination policy");
            }
        });

        var points = new PathSourceScan<>(legacyRevision, legacy::points, PAGE).nextPage();
        if (!points.isEmpty()) {
            var id = points.getFirst().id();
            var cell = Cell.containing(points.getFirst());
            require(legacy.point(id).equals(staged.point(id)), head, "point lookup");
            compare(head, legacyRevision, "point cell", (after, allowance) -> legacy.points(cell, after, allowance),
                (after, allowance) -> staged.points(cell, after, allowance));
            compare(head, legacyRevision, "incident links", (after, allowance) -> legacy.incidentLinks(id, after, allowance),
                (after, allowance) -> staged.incidentLinks(id, after, allowance));
        }
        var destinations = new PathSourceScan<>(legacyRevision, legacy::destinations, PAGE).nextPage();
        if (!destinations.isEmpty()) {
            var id = destinations.getFirst().id();
            require(legacy.destination(id).equals(staged.destination(id)), head, "destination lookup");
            compare(head, legacyRevision, "destination approaches", (after, allowance) -> legacy.approaches(id, after, allowance),
                (after, allowance) -> staged.approaches(id, after, allowance));
        }
    }

    private static <T> void compare(Revision head, Revision legacyRevision, String field,
            PathSourceScan.Read<T> legacy, PathSourceScan.Read<T> staged) throws IOException {
        var left = new Rows<>(new PathSourceScan<>(legacyRevision, legacy, PAGE));
        var right = new Rows<>(new PathSourceScan<>(head, staged, PAGE));
        while (true) {
            T expected = left.next();
            T actual = right.next();
            require(Objects.equals(expected, actual), head, field);
            if (expected == null) return;
        }
    }

    private static void require(boolean condition, Revision head, String field) throws IOException {
        if (!condition) throw new IOException("Staged source differs for " + head + ": " + field);
    }

    private static final class Rows<T> {
        private final PathSourceScan<T> scan;
        private Iterator<T> values = List.<T>of().iterator();

        private Rows(PathSourceScan<T> scan) { this.scan = scan; }

        private T next() throws IOException {
            while (!values.hasNext() && !scan.exhausted()) {
                values = scan.nextPage().iterator();
            }
            return values.hasNext() ? values.next() : null;
        }
    }

    private PathSourceImportVerification() {}
}
