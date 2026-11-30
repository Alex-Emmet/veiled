package net.methanium.veiled.infrastructure.navigation.search;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageCache;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage.Key;
import net.methanium.veiled.map.model.position.PositionRegion;

final class PagedNavigationRequests {
    private static final int PAGE_BATCH_SIZE = 4;
    private static final int PAGE_LOOKAHEAD = 12;

    private PagedNavigationRequests() {}

    static NavigationSearchResult goal(NavigationGraphAccess graph, PositionRegion target, Key required, NavigationDeadline deadline) {
        var missing = new LinkedHashSet<Key>();
        missing.add(required);
        var lookahead = graph.goalsIn(target);
        lookahead.skipTo(required.coordinate());
        if (lookahead.page() != null) lookahead.advance();
        for (int inspected = 0; inspected < PAGE_LOOKAHEAD && missing.size() < PAGE_BATCH_SIZE
                && lookahead.page() != null && deadline.canStartStep(); inspected++) {
            var page = lookahead.page();
            var key = Key.nodes(page, 0);
            switch (graph.acquire(key, deadline.checkpoint())) {
                case NavigationPageLookup.Absent(var successor) -> {
                    if (successor == null || successor.compareTo(page) > 0) {
                        lookahead.skipTo(successor);
                        continue;
                    }
                }
                case NavigationPageLookup.Available(var lease) -> lease.close();
                case NavigationPageLookup.Missing ignored -> missing.add(key);
                case NavigationPageLookup.Failed ignored -> {}
            }
            lookahead.advance();
        }
        return new NavigationSearchResult.AwaitingPages(missing);
    }

    static NavigationSearchResult expansion(NavigationGraphAccess graph, PagedNavigationFrontier frontier,
            Key required, NavigationDeadline deadline) {
        var missing = new LinkedHashSet<Key>();
        missing.add(required);
        // The server can bundle first adjacency pages from the same shard in one transfer.
        var adjacencyShards = new HashSet<Key>();
        if (required.kind() != ShardedNavigationPage.Kind.NODES && required.firstOrdinal() == 0)
            adjacencyShards.add(Key.nodes(required.coordinate(), required.shard()));

        for (var ref : frontier.leadingDirty(PAGE_LOOKAHEAD)) {
            if (missing.size() == PAGE_BATCH_SIZE || !deadline.canStartStep()) break;
            var key = Key.nodes(ref.page(), ref.shard());
            if (missing.contains(key) || adjacencyShards.contains(key)) continue;

            switch (graph.acquire(key, deadline.checkpoint())) {
                case NavigationPageLookup.Missing ignored -> missing.add(key);
                case NavigationPageLookup.Available(var lease) -> {
                    try (lease) {
                        if (ref.localId() < lease.nodeCount() && lease.node(ref.localId()).outgoing() > 0
                                && addMissing(graph, missing, Key.adjacency(ref, ShardedNavigationPage.Kind.OUTGOING, 0), deadline)) {
                            adjacencyShards.add(key);
                        }
                    }
                }
                default -> {}
            }
        }
        return new NavigationSearchResult.AwaitingPages(missing);
    }

    private static boolean addMissing(NavigationGraphAccess graph, Set<Key> missing, Key key, NavigationDeadline deadline) {
        var lookup = graph.acquire(key, deadline.checkpoint());
        NavigationPageCache.close(lookup);
        return lookup instanceof NavigationPageLookup.Missing && missing.add(key);
    }
}
