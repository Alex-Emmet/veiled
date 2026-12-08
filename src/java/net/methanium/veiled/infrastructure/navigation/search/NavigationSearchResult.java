package net.methanium.veiled.infrastructure.navigation.search;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage.Key;

public sealed interface NavigationSearchResult {
    record Found(NavigationRoutePlan plan) implements NavigationSearchResult {
        public Found(NavigationRoute route) {
            this(new NavigationRoutePlan(List.of(), List.of(), route, route));
        }
        public NavigationRoute route() { return plan.displayRoute(); }
    }
    record Unreachable() implements NavigationSearchResult {}
    record NoStartingNode() implements NavigationSearchResult {}
    record Incomplete(Set<Key> prefetch) implements NavigationSearchResult {
        public Incomplete() { this(Set.of()); }
        public Incomplete { prefetch = Collections.unmodifiableSet(new LinkedHashSet<>(prefetch)); }
    }
    record AwaitingPages(Set<Key> pages) implements NavigationSearchResult {
        public AwaitingPages {
            pages = Collections.unmodifiableSet(new LinkedHashSet<>(pages));
            if (pages.isEmpty()) throw new IllegalArgumentException("Navigation search has no missing pages");
        }
    }
}
