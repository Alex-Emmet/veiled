package net.methanium.veiled.infrastructure.navigation.page;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraphValidator;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.map.model.position.PositionRegion;

final class PagedNavigationValidation {
    private static final int MAX_CACHED_PAGES = 8;
    private static final int MAX_DIRECTORY_DEPTH = 63;
    private final PagedNavigationFile artifact;
    private final Runnable checkpoint;
    private final LinkedHashMap<NavigationPageId, NavigationPage> cache = new LinkedHashMap<>(8, .75f, true);
    private long nextDataOffset = PagedNavigationFile.HEADER_BYTES;
    private long pages, nodes, edges;
    private PositionRegion originTarget;
    private NavigationNodeRef origin;

    private record Extent(long start, NavigationPageId maximum) {}

    PagedNavigationValidation(PagedNavigationFile artifact, Runnable checkpoint) {
        this.artifact = artifact;
        this.checkpoint = checkpoint;
    }

    void verify(List<PositionRegion> destinations, Path scratchDirectory) throws IOException {
        var required = destinations.stream().filter(Objects::nonNull).toList();
        originTarget = required.isEmpty() ? null : required.getFirst();
        var directory = artifact.directoryRoot();
        if (directory != null) {
            var extent = verifyDirectory(directory, artifact.fileLength(), -1, Long.MAX_VALUE, 0);
            if (extent.start() != artifact.dataEnd()) throw new InvalidNavigationArtifactException("Unreferenced navigation directory bytes");
        }
        if (nextDataOffset != artifact.dataEnd() || !new PagedNavigationFile.Totals(pages, nodes, edges).equals(artifact.totals()))
            throw new InvalidNavigationArtifactException("Navigation root counts or lengths differ from its pages");

        if (originTarget == null) return;
        if (origin == null) throw NavigationGraphValidator.destinationFailure("origin_invalid", originTarget);
        new PagedNavigationReachability(artifact, checkpoint).validate(scratchDirectory, origin, required);
    }

    private Extent verifyDirectory(NavigationPageDirectory.Reference reference, long ceiling, long lowerExclusive,
            long upperInclusive, int depth) throws IOException {
        checkpoint.run();
        if (depth >= MAX_DIRECTORY_DEPTH || reference.offset() > ceiling || reference.length() > ceiling - reference.offset())
            throw new InvalidNavigationArtifactException("Invalid navigation directory depth or range");

        return switch (artifact.directoryEntry(reference, ceiling, checkpoint)) {
            case NavigationPageDirectory.Leaf(var descriptor) -> {
                long id = descriptor.id().value();
                if (id <= lowerExclusive || id > upperInclusive || descriptor.offset() != nextDataOffset)
                    throw new InvalidNavigationArtifactException("Navigation page directory is out of order");

                var page = artifact.decode(descriptor, checkpoint);
                remember(page);
                validateRelationships(page);
                pages = Math.incrementExact(pages);
                nodes = Math.addExact(nodes, descriptor.nodes());
                edges = Math.addExact(edges, descriptor.edges());
                nextDataOffset = Math.addExact(nextDataOffset, descriptor.encodedBytes());
                yield new Extent(reference.offset(), descriptor.id());
            }
            case NavigationPageDirectory.Branch(var split, var lower, var upper) -> {
                if (split.value() <= lowerExclusive || split.value() >= upperInclusive)
                    throw new InvalidNavigationArtifactException("Invalid navigation directory split");

                var left = verifyDirectory(lower, reference.offset(), lowerExclusive, split.value(), depth + 1);
                var right = verifyDirectory(upper, reference.offset(), split.value(), upperInclusive, depth + 1);
                if (!left.maximum().equals(split) || right.start() - lower.offset() != lower.length()
                        || reference.offset() - upper.offset() != upper.length())
                    throw new InvalidNavigationArtifactException("Unreferenced or overlapping navigation directory data");
                yield new Extent(left.start(), right.maximum());
            }
        };
    }

    private void validateRelationships(NavigationPage page) throws IOException {
        for (var node : page.nodes()) {
            checkpoint.run();
            var reference = new NavigationNodeRef(page.id(), node.geometry().id());
            var point = node.geometry().position();
            if (origin == null && originTarget != null && originTarget.target().contains(point.x, point.y, point.z)) origin = reference;
            for (var arc : node.outgoing()) {
                var destination = require(arc.target());
                try {
                    arc.validateEndpoints(node.geometry(), destination.geometry());
                } catch (IllegalArgumentException invalid) {
                    throw new InvalidNavigationArtifactException("Invalid navigation edge endpoints", invalid);
                }
                if (!destination.incoming().contains(reference))
                    throw new InvalidNavigationArtifactException("Missing incoming navigation relationship");
            }
            for (var incoming : node.incoming()) {
                if (require(incoming).outgoing().stream().noneMatch(arc -> arc.target().equals(reference)))
                    throw new InvalidNavigationArtifactException("Incoming navigation relationship has no corresponding edge");
            }
        }
    }

    private NavigationPage.Node require(NavigationNodeRef ref) throws IOException {
        var page = cache.get(ref.page());
        if (page == null) {
            page = artifact.page(ref.page(), checkpoint);
            if (page == null) throw new InvalidNavigationArtifactException("Navigation edge refers to a missing page");
            remember(page);
        }
        if (ref.localId() >= page.nodes().size())
            throw new InvalidNavigationArtifactException("Navigation edge refers to a missing local node");
        return page.nodes().get(ref.localId());
    }

    private void remember(NavigationPage page) {
        cache.put(page.id(), page);
        if (cache.size() > MAX_CACHED_PAGES) cache.pollFirstEntry();
    }
}
