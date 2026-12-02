package net.methanium.veiled.map.validation;

import java.io.IOException;
import net.methanium.veiled.map.persistence.PathSourceRepository.Allowance;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.methanium.veiled.map.persistence.PathSourceScan;

public final class PathSourceValidation {
    public record Summary(long points, long links, long destinations, long approaches, long unresolvedApproaches) {}

    private PathSourceValidation() {}

    public static Summary validate(View source, Allowance allowance, Runnable checkpoint) throws IOException {
        var revision = source.revision();
        long points = count(new PathSourceScan<>(revision, source::points, allowance), checkpoint);
        long destinations = count(new PathSourceScan<>(revision, source::destinations, allowance), checkpoint);

        var roads = new PathSourceScan<>(revision, source::links, allowance);
        long links = 0;
        while (!roads.exhausted()) {
            checkpoint.run();
            for (var link : roads.nextPage()) {
                checkpoint.run();
                var from = source.point(link.fromId()).orElse(null);
                var to = source.point(link.toId()).orElse(null);
                if (from == null || to == null) {
                    throw new IOException("Road link " + link.id() + " has a missing point at " + revision);
                }
                if (from.x() == to.x() && from.y() == to.y() && from.z() == to.z()) {
                    throw new IOException("Road link " + link.id() + " has coincident endpoints at " + revision);
                }
                links = Math.incrementExact(links);
            }
        }

        var approvals = new PathSourceScan<>(revision, source::approaches, allowance);
        long approaches = 0;
        long unresolved = 0;
        while (!approvals.exhausted()) {
            checkpoint.run();
            for (var approach : approvals.nextPage()) {
                checkpoint.run();
                if (source.destination(approach.destinationId()).isEmpty() || source.point(approach.pointId()).isEmpty()) {
                    unresolved = Math.incrementExact(unresolved);
                }
                approaches = Math.incrementExact(approaches);
            }
        }
        return new Summary(points, links, destinations, approaches, unresolved);
    }

    private static long count(PathSourceScan<?> scan, Runnable checkpoint) throws IOException {
        long count = 0;
        while (!scan.exhausted()) {
            checkpoint.run();
            count = Math.addExact(count, scan.nextPage().size());
        }
        return count;
    }
}
