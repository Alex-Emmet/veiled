package net.methanium.veiled.infrastructure.navigation.search;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


public sealed interface NavigationSearchResult {
    record Found(NavigationRoutePlan plan) implements NavigationSearchResult {
        public Found(NavigationRoute route) {
            this(new NavigationRoutePlan(java.util.List.of(), java.util.List.of(), route, route));
        }
        public NavigationRoute route() { return plan.displayRoute(); }
    }
    record Unreachable() implements NavigationSearchResult {}
    record NoStartingNode() implements NavigationSearchResult {}
    record Incomplete() implements NavigationSearchResult {}
    record AwaitingPages(java.util.Set<net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage.Key> pages)
            implements NavigationSearchResult {
        public AwaitingPages {
            pages = java.util.Set.copyOf(pages);
            if (pages.isEmpty()) throw new IllegalArgumentException("Navigation search has no missing pages");
        }
    }
}
