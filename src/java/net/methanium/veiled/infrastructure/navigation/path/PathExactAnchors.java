package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage.Key;
import net.methanium.veiled.infrastructure.navigation.path.PathJourneyPlanner.Result;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.minecraft.core.BlockPos;

final class PathExactAnchors {
    record Found(List<LocalConnectorSearch.Attachment> entries, LocalConnectorSearch.Step.Found connector) {}

    private final NavigationGraphAccess graph;
    private final PathSearchContext context;
    private final int limit;
    private List<LocalConnectorSearch.Attachment> anchors;
    private Set<BlockPos> portals;
    private Found found;

    PathExactAnchors(NavigationGraphAccess graph, PathSearchContext context, int limit) {
        this.graph = graph;
        this.context = context;
        this.limit = limit;
    }

    Result advance(PathCatalogue catalogue, PathWork work) throws IOException {
        var origin = context.origin();
        var points = catalogue.exact(origin);
        if (anchors == null) {
            if (points.isEmpty() || context.climbing()) return null;
            var seed = new NavigationSeedValidator(origin, false, context.seedGeometry(), context.boundary(), context.blocked()).to(origin);
            if (seed == null) return null;
            if (points.size() > limit) return new Result.ResourceUnavailable();
            anchors = new ArrayList<>(points.size());
            portals = Set.copyOf(seed.portals());
        }

        while (anchors.size() < points.size()) {
            if (!work.available()) return new Result.Incomplete();
            var result = load(points.get(anchors.size()), anchors, work.checkpoint());
            if (result != null) return result;
            work.spend(1);
        }
        found = new Found(anchors, new LocalConnectorSearch.Step.Found(new NavigationRoute(List.of(origin), List.of()), portals));
        anchors = null;
        portals = null;
        return null;
    }

    Result load(CompiledPathNetwork.Point point, List<LocalConnectorSearch.Attachment> anchored, Runnable checkpoint)
            throws IOException {
        var binding = point.binding();
        var key = Key.nodes(binding.page(), binding.shard());
        switch (graph.acquire(key, checkpoint)) {
            case NavigationPageLookup.Missing ignored -> { return new Result.AwaitingPhysical(Set.of(key)); }
            case NavigationPageLookup.Absent ignored -> throw new IOException("Missing exact path marker page");
            case NavigationPageLookup.Failed(var id, var failure) -> throw new IOException("Exact path marker page failed: " + id, failure);
            case NavigationPageLookup.Available(var lease) -> {
                try (lease) {
                    int id = binding.localId();
                    if (id >= lease.nodeCount() || lease.node(id).geometry().kind() != NavigationNodeKind.GROUND
                            || !lease.node(id).geometry().position().equals(context.origin()))
                        throw new IOException("Exact path marker binding mismatch");
                    anchored.add(new LocalConnectorSearch.Attachment(point, 0));
                }
            }
        }
        return null;
    }

    Found take() {
        var result = found;
        found = null;
        return result;
    }

    long retainedUnits() { return anchors == null ? 0 : anchors.size() + portals.size(); }
}
